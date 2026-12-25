package com.personal.readpdf.aloud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.personal.readpdf.R
import com.personal.readpdf.library.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.Locale

val SPEEDS = 0.5f..2.5f

/** What is remembered about reading aloud. [language] is only for this PDF. */
interface AloudMemory {
    val settings: Settings
    fun change(change: (Settings) -> Settings)
    var language: String?
}

/** The voice that reads one PDF. Only to be used on the main thread. */
class Aloud(
    private val passages: Passages,
    private val speaker: Speaker,
    private val memory: AloudMemory,
    private val scope: CoroutineScope,
    private val inUse: Locale,
    private val onStart: (Aloud) -> Unit,
) {
    enum class Start { STARTED, NO_TEXT, NO_VOICE, WRONG_VOICE }

    /** Also while it is paused. */
    var isOn by mutableStateOf(false)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    /** The one being read. */
    var sentence by mutableStateOf<Sentence?>(null)
        private set
    private var pieceNumber by mutableIntStateOf(0)
    /** Where on the pages the voice is now. */
    val piece: Piece? get() = sentence?.run { pieces.getOrNull(pieceNumber) }
    /** What is marked on the pages. It comes a moment later than the [sentence]. */
    var lines by mutableStateOf<Lines?>(null)
        private set
    /** The page of the [piece] and its lines, or null until they are known. */
    val place: Pair<Int, FloatArray>? get() = lines?.takeIf { it.sentence === sentence }?.run { all.getOrNull(pieceNumber) }

    /** The lines of each piece with its page. */
    class Lines(val sentence: Sentence, val all: List<Pair<Int, FloatArray>>)

    var voices by mutableStateOf(emptyList<SpeakerVoice>())
        private set
    var language by mutableStateOf("")
        private set
    val voice: SpeakerVoice? get() = voices.pick(language, memory.settings.voices[language], speaker.usual, inUse)
    private var sample by mutableStateOf("")
    /** False if the voice can't say the letters of this PDF. It would be silent and at the end in a moment. */
    val fits: Boolean get() = voice?.canRead(sample) ?: true

    /** Texts for the user. */
    val messages = Channel<Int>(Channel.UNLIMITED)

    private var isConnected = false
    private var waiting: Sentence? = null // for a voice
    private var speaking: Job? = null
    private var moving: Job? = null
    private var finding: Job? = null

    /** Begins with the sentence that [find] gives. If there is none, everything stays as it is. */
    suspend fun start(find: suspend Passages.() -> Sentence?): Start {
        val first = coroutineScope {
            launch { connect() }
            passages.find()
        } ?: return Start.NO_TEXT
        findVoices(first.page)
        if (voice == null || !fits) {
            waiting = first
            return if (voice == null) Start.NO_VOICE else Start.WRONG_VOICE
        }
        begin(first)
        return Start.STARTED
    }

    /** For choosing a language and a voice without reading. The text on [page] tells the language. */
    suspend fun prepare(page: Int) {
        waiting = null
        connect()
        findVoices(page)
    }

    private suspend fun connect() {
        if (!isConnected) isConnected = speaker.connect()
    }

    private suspend fun findVoices(page: Int) {
        voices = if (isConnected) speaker.voices() else emptyList() // there may be new ones
        sample = passages.sample(page)
        if (!isOn) language = memory.language ?: speaker.languageOf(sample) ?: languageCode(inUse)
    }

    private fun begin(first: Sentence) {
        waiting = null
        moving?.cancel()
        isOn = true
        show(first)
        play()
        onStart(this)
        scope.launch { if (passages.hasHardlyAnyText(first.page)) messages.trySend(R.string.aloud_hardly_any) }
    }

    /** Also begins if only the right voice was missing. */
    fun useLanguage(code: String) {
        language = code
        memory.language = code
        val first = waiting
        when {
            first == null -> if (fits) sayAgain() else pause()
            voice != null && fits -> begin(first)
        }
    }

    fun setSpeed(speed: Float) {
        memory.change { it.copy(voiceSpeed = speed) }
        sayAgain()
    }

    fun setVoice(voice: SpeakerVoice) {
        memory.change { it.copy(voices = it.voices + (language to voice.name)) }
        sayAgain()
    }

    private fun sayAgain() {
        if (isPlaying) speak()
    }

    fun play() {
        if (!isOn) return
        if (!fits) {
            messages.trySend(R.string.aloud_wrong_voice_now)
            return
        }
        isPlaying = true
        speak()
    }

    fun pause() {
        isPlaying = false
        speaking?.cancel()
    }

    fun stop() {
        pause()
        moving?.cancel()
        finding?.cancel()
        isOn = false
        sentence = null
        lines = null
        waiting = null
    }

    fun next() = move { passages.after(it) }

    fun back() = move { passages.before(it) }

    private fun move(step: suspend (Sentence) -> Sentence?) {
        if (!isOn) return
        speaking?.cancel()
        val before = moving
        moving = scope.launch {
            before?.join()
            val from = sentence ?: return@launch
            show(step(from) ?: from)
            if (isPlaying) speak()
        }
    }

    private fun show(now: Sentence) {
        sentence = now
        pieceNumber = 0
        finding?.cancel()
        finding = scope.launch {
            lines = Lines(now, now.pieces.map { it.page to passages.lines(it) })
        }
    }

    private fun speak() {
        speaking?.cancel()
        speaking = scope.launch {
            var hasFailed = false
            while (true) {
                val now = sentence ?: return@launch
                pieceNumber = 0
                try {
                    val next = coroutineScope {
                        val next = async { passages.after(now) } // meanwhile, or there would be a silence
                        speaker.say(now.spoken, voice ?: throw SpeakerFailed("No voice"), memory.settings.voiceSpeed) { at ->
                            if (now.pieces.size > 1) this@Aloud.scope.launch { if (sentence === now) pieceNumber = now.pieces.indexOfLast { it.start <= at }.coerceAtLeast(0) }
                        }
                        next.await()
                    }
                    hasFailed = false
                    if (next == null) return@launch stop()
                    show(next)
                } catch (_: SpeakerFailed) {
                    ensureActive()
                    isConnected = !hasFailed && speaker.connect()
                    if (!isConnected) {
                        isPlaying = false
                        messages.trySend(R.string.aloud_failed)
                        return@launch
                    }
                    hasFailed = true
                }
            }
        }
    }
}

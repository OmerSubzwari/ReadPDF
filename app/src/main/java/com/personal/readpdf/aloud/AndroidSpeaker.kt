package com.personal.readpdf.aloud

import android.content.Context
import android.icu.util.ULocale
import android.media.AudioAttributes
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

val SPEECH: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

/** Android's text-to-speech. It runs in an app of its own, for example the one from Google, which can end at any time. */
class AndroidSpeaker(private val context: Context) : Speaker {
    private class Saying(val id: String, val onWord: (Int) -> Unit) {
        val end = CompletableDeferred<Unit>()
    }

    private val numbers = AtomicInteger()
    private var tts: TextToSpeech? = null
    private var all = emptyMap<String, Voice>()
    @Volatile private var saying: Saying? = null
    override var usual: String? = null
        private set

    private val listener = object : UtteranceProgressListener() {
        private fun of(id: String?) = saying?.takeIf { it.id == id }
        override fun onStart(id: String?) = Unit
        override fun onDone(id: String?) { of(id)?.end?.complete(Unit) }
        @Deprecated("Deprecated in Java") override fun onError(id: String?) = onError(id, TextToSpeech.ERROR)
        override fun onError(id: String?, code: Int) { of(id)?.end?.completeExceptionally(SpeakerFailed("Error $code")) }
        override fun onStop(id: String?, interrupted: Boolean) { of(id)?.end?.completeExceptionally(SpeakerFailed("Stopped")) }
        override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) { of(id)?.onWord?.invoke(start) }
    }

    override suspend fun connect(): Boolean {
        close()
        val ready = CompletableDeferred<Boolean>()
        val new = TextToSpeech(context) { ready.complete(it == TextToSpeech.SUCCESS) }
        if (withTimeoutOrNull(10_000) { ready.await() } != true) {
            new.shutdown()
            return false
        }
        new.setAudioAttributes(SPEECH)
        new.setOnUtteranceProgressListener(listener)
        tts = new
        return true
    }

    override suspend fun voices(): List<SpeakerVoice> = withContext(Dispatchers.IO) {
        val found = try {
            usual = tts?.defaultVoice?.name
            tts?.voices.orEmpty().filterNotNull()
        } catch (e: RuntimeException) { // some engines can't list their voices
            Log.w("Speaker", "No list of voices", e)
            emptyList()
        }
        val here = found.filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
        all = here.associateBy { it.name }
        here.map { SpeakerVoice(it.name, it.locale, ULocale.addLikelySubtags(ULocale.forLocale(it.locale)).script) }
    }

    override suspend fun languageOf(text: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || text.isBlank()) return null
        val classifier = context.getSystemService(TextClassificationManager::class.java).textClassifier
        return try {
            val found = withTimeoutOrNull(5_000) { runInterruptible(Dispatchers.IO) { classifier.detectLanguage(TextLanguage.Request.Builder(text).build()) } }
            val best = found?.takeIf { it.localeHypothesisCount > 0 }?.getLocale(0) ?: return null
            languageCode(Locale.forLanguageTag(best.toLanguageTag())).takeIf { it.isNotEmpty() && it != "und" && found.getConfidenceScore(best) >= 0.5f }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) { // the service that does it is a part of the system that can be missing
            Log.w("Speaker", "The language can't be found out", e)
            null
        }
    }

    override suspend fun say(text: String, voice: SpeakerVoice, speed: Float, onWord: (Int) -> Unit) {
        val tts = tts ?: throw SpeakerFailed("Not connected")
        val now = Saying("${numbers.incrementAndGet()}", onWord)
        saying = now
        try {
            withContext(Dispatchers.IO) { // each of these waits for the other app
                val wanted = all[voice.name] ?: throw SpeakerFailed("The voice is gone")
                if (tts.voice?.name != voice.name && tts.setVoice(wanted) != TextToSpeech.SUCCESS) throw SpeakerFailed("The voice can't be used")
                tts.setSpeechRate(speed)
                if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, now.id) != TextToSpeech.SUCCESS) throw SpeakerFailed("Can't speak")
            }
            // If the other app ends in the middle of a sentence, nobody says so
            var silent = 0
            while (withTimeoutOrNull(2_000) { now.end.await() } == null) {
                silent = if (withContext(Dispatchers.IO) { tts.isSpeaking }) 0 else silent + 1
                if (silent == 2) throw SpeakerFailed("Silent")
            }
        } finally {
            if (saying === now) {
                saying = null
                if (!now.end.isCompleted) tts.stop()
            }
        }
    }

    override fun close() {
        tts?.shutdown()
        tts = null
    }
}

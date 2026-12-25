package com.personal.readpdf.aloud

import com.personal.readpdf.R
import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.Look
import com.personal.readpdf.engine.PageContent
import com.personal.readpdf.engine.Span
import com.personal.readpdf.engine.TextLine
import com.personal.readpdf.library.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Says nothing until the test lets it finish. */
class FakeSpeaker(var all: List<SpeakerVoice> = listOf(voice("en-US-a", "en-US"), voice("en-GB-a", "en-GB"), voice("de-DE-a", "de-DE"))) : Speaker {
    class Said(val text: String, val voice: String, val speed: Float, val onWord: (Int) -> Unit, val end: CompletableDeferred<Unit> = CompletableDeferred())

    val said = mutableListOf<Said>()
    var now: Said? = null
    var works = true
    var connections = 0
    var language: String? = "en"
    override val usual: String? get() = "en-US-a"
    override suspend fun connect() = works.also { connections++ }
    override suspend fun voices() = all
    override suspend fun languageOf(text: String) = language
    override suspend fun say(text: String, voice: SpeakerVoice, speed: Float, onWord: (Int) -> Unit) {
        val saying = Said(text, voice.name, speed, onWord)
        said += saying
        now = saying
        try {
            saying.end.await()
        } finally {
            if (now === saying) now = null
        }
    }
    override fun close() = Unit

    companion object {
        fun voice(name: String, tag: String, script: String = "Latn") = SpeakerVoice(name, Locale.forLanguageTag(tag), script)
    }
}

class AloudTest {
    private val look = Look("Arial", 10f, 0, 0)
    private fun line(y: Float, text: String) = TextLine(Area(50f, y - 9, 50f + text.length * 5, y + 3), y, true, listOf(Span(text, look)))
    private fun page(number: Int) = PageContent(400f, 600f, listOf(line(100f, "First of page $number."), line(200f, "Second of page $number.")), emptyList(), emptyList())

    private val speaker = FakeSpeaker()
    private var settings = Settings()
    private var language: String? = null
    private var started = 0

    private fun test(pages: Int = 3, content: (Int) -> PageContent = ::page, block: suspend (Aloud) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val passages = Passages(pages, { content(it) }) { piece -> piece.area.run { floatArrayOf(left, top, right, top, left, bottom, right, bottom) } }
        val memory = object : AloudMemory {
            override val settings get() = this@AloudTest.settings
            override fun change(change: (Settings) -> Settings) { this@AloudTest.settings = change(this@AloudTest.settings) }
            override var language by this@AloudTest::language
        }
        try {
            block(Aloud(passages, speaker, memory, scope, Locale.forLanguageTag("en-GB")) { started++ })
        } finally {
            scope.cancel()
        }
    }

    private suspend fun until(what: String, condition: () -> Boolean) = try {
        withTimeout(5000) { while (!condition()) delay(2) }
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("never: $what, said ${speaker.said.map { it.text }}")
    }

    private suspend fun untilSaying(text: String) = until("saying $text") { speaker.now?.text == text }

    @Test fun readsOneSentenceAfterTheOther() = test { aloud ->
        assertFalse(aloud.isOn)
        assertEquals(Aloud.Start.STARTED, aloud.start { from(1, 0f) })
        assertEquals(1, started)
        for (text in listOf("First of page 1.", "Second of page 1.", "First of page 2.", "Second of page 2.")) {
            untilSaying(text)
            assertTrue(aloud.isOn && aloud.isPlaying)
            assertEquals(text, aloud.sentence?.spoken)
            speaker.now!!.end.complete(Unit)
        }
        until("the end") { !aloud.isOn }
        assertNull(aloud.sentence)
        assertFalse(aloud.isPlaying)
    }

    /** The letters of some PDFs are stored as shapes, and only a few numbers are left that can be read. */
    @Test fun saysIfThereIsHardlyAnyText() {
        test(content = { page -> PageContent(400f, 600f, listOf(line(100f, "0.6")), emptyList(), emptyList()) }) { aloud ->
            assertEquals(Aloud.Start.STARTED, aloud.start { from(0, 0f) })
            untilSaying("0.6")
            assertEquals(R.string.aloud_hardly_any, withTimeout(5000) { aloud.messages.receive() })
        }
        test { aloud ->
            aloud.start { from(2, 150f) } // only one sentence is left, but the pages are full
            untilSaying("Second of page 2.")
            speaker.now!!.end.complete(Unit)
            until("the end") { !aloud.isOn }
            assertTrue(aloud.messages.tryReceive().isFailure)
        }
    }

    @Test fun pausesAndGoesOnWithTheSameSentence() = test { aloud ->
        aloud.start { from(0, 0f) }
        untilSaying("First of page 0.")
        aloud.pause()
        until("silence") { speaker.now == null }
        assertTrue("the bar stays", aloud.isOn)
        assertFalse(aloud.isPlaying)
        aloud.next()
        until("moved while silent") { aloud.sentence?.spoken == "Second of page 0." }
        delay(20)
        assertNull(speaker.now)
        aloud.play()
        untilSaying("Second of page 0.")
        aloud.stop()
        until("silence") { speaker.now == null }
        assertFalse(aloud.isOn)
    }

    @Test fun backAndOn() = test { aloud ->
        aloud.start { from(1, 0f) }
        untilSaying("First of page 1.")
        aloud.next(); aloud.next()
        untilSaying("First of page 2.")
        aloud.back()
        untilSaying("Second of page 1.")
        repeat(9) { aloud.back() }
        untilSaying("First of page 0.")
        assertTrue(aloud.isPlaying)
        repeat(5) { aloud.next() }
        untilSaying("Second of page 2.")
        aloud.next()
        delay(20)
        assertEquals("there is nothing after the last one", "Second of page 2.", aloud.sentence?.spoken)
        assertTrue(aloud.isOn)
    }

    @Test fun beginsAgainSomewhereElse() = test { aloud ->
        aloud.start { from(0, 0f) }
        untilSaying("First of page 0.")
        assertEquals(Aloud.Start.STARTED, aloud.start { from(2, 0f) })
        untilSaying("First of page 2.")
        assertEquals("nothing there, so it goes on", Aloud.Start.NO_TEXT, aloud.start { null })
        assertEquals("First of page 2.", speaker.now?.text)
    }

    @Test fun speedAndVoiceAreHeardAtOnceAndRemembered() = test { aloud ->
        aloud.start { from(0, 0f) }
        untilSaying("First of page 0.")
        assertEquals("en-US-a" to 1f, speaker.now!!.run { voice to speed })
        aloud.setSpeed(1.5f)
        until("faster") { speaker.now?.speed == 1.5f }
        aloud.setVoice(aloud.voices.first { it.name == "en-GB-a" })
        until("another voice") { speaker.now?.voice == "en-GB-a" }
        assertEquals("First of page 0.", speaker.now!!.text)
        assertEquals(1.5f, settings.voiceSpeed)
        assertEquals(mapOf("en" to "en-GB-a"), settings.voices)
    }

    @Test fun aLanguageWithoutAVoice() = test { aloud ->
        speaker.language = "nl"
        assertEquals(Aloud.Start.NO_VOICE, aloud.start { from(1, 0f) })
        assertEquals("nl", aloud.language)
        assertFalse(aloud.isOn)
        aloud.useLanguage("de")
        untilSaying("First of page 1.")
        assertEquals("de-DE-a", speaker.now!!.voice)
        assertEquals("remembered for this PDF", "de", language)
        aloud.stop()
        assertEquals(Aloud.Start.STARTED, aloud.start { from(0, 0f) })
        untilSaying("First of page 0.")
        assertEquals("de-DE-a", speaker.now!!.voice)
    }

    @Test fun voiceAndLanguageCanBeChosenBeforehand() = test { aloud ->
        aloud.prepare(0)
        assertEquals("en", aloud.language)
        assertEquals(3, aloud.voices.size)
        aloud.useLanguage("de")
        aloud.setSpeed(2f)
        delay(50)
        assertEquals("nothing is read yet", 0, speaker.said.size)
        assertFalse(aloud.isOn)
        aloud.prepare(0)
        assertEquals("de", aloud.language)
        aloud.start { from(0, 0f) }
        untilSaying("First of page 0.")
        assertEquals("de-DE-a" to 2f, speaker.now!!.run { voice to speed })
    }

    @Test fun choosingBeforehandDoesntBeginWhatHadNoVoice() = test { aloud ->
        speaker.language = "nl"
        assertEquals(Aloud.Start.NO_VOICE, aloud.start { from(1, 0f) })
        aloud.prepare(0)
        aloud.useLanguage("de")
        delay(50)
        assertFalse(aloud.isOn)
        assertEquals(0, speaker.said.size)
    }

    @Test fun preparingLeavesTheReadingAlone() = test { aloud ->
        aloud.start { from(0, 0f) }
        untilSaying("First of page 0.")
        speaker.language = "de"
        aloud.prepare(2)
        assertEquals("en", aloud.language)
        assertEquals(1, speaker.said.size)
    }

    private fun urdu(number: Int) = PageContent(400f, 600f, listOf(line(100f, "پاکستان ایک ملک ہے۔"), line(200f, "کراچی ایک شہر ہے۔")), emptyList(), emptyList())

    @Test fun aVoiceForOtherLettersDoesntBegin() = test(content = ::urdu) { aloud ->
        speaker.all += FakeSpeaker.voice("ur-PK-a", "ur-PK", "Arab")
        assertEquals(Aloud.Start.WRONG_VOICE, aloud.start { from(0, 0f) })
        assertFalse(aloud.fits)
        assertFalse(aloud.isOn)
        aloud.useLanguage("de")
        delay(50)
        assertEquals("German can't either", 0, speaker.said.size)
        aloud.useLanguage("ur")
        until("reading") { speaker.now != null }
        assertEquals("ur-PK-a", speaker.now!!.voice)
        assertTrue(aloud.fits)
    }

    @Test fun choosingAWrongLanguageWhileReadingPauses() = test(content = ::urdu) { aloud ->
        speaker.all += FakeSpeaker.voice("ur-PK-a", "ur-PK", "Arab")
        speaker.language = "ur"
        aloud.start { from(0, 0f) }
        until("reading") { speaker.now != null }
        aloud.useLanguage("en")
        until("silence") { speaker.now == null }
        assertTrue("the bar stays", aloud.isOn)
        assertFalse(aloud.isPlaying)
        aloud.play()
        delay(50)
        assertFalse(aloud.isPlaying)
        assertEquals(1, speaker.said.size)
        assertEquals(R.string.aloud_wrong_voice_now, aloud.messages.tryReceive().getOrNull())
        aloud.useLanguage("ur")
        aloud.play()
        until("reading again") { speaker.now?.voice == "ur-PK-a" }
    }

    @Test fun choosingBeforehandTellsIfTheVoiceFits() = test(content = ::urdu) { aloud ->
        language = "en" // chosen before
        aloud.prepare(0)
        assertFalse(aloud.fits)
    }

    @Test fun anUnclearLanguageIsThatOfThePhone() = test { aloud ->
        speaker.language = null
        aloud.start { from(0, 0f) }
        assertEquals("en", aloud.language)
    }

    @Test fun nothingThatCanSpeak() = test { aloud ->
        speaker.works = false
        assertEquals(Aloud.Start.NO_VOICE, aloud.start { from(0, 0f) })
        assertEquals(emptyList<SpeakerVoice>(), aloud.voices)
        assertEquals(0, started)
    }

    @Test fun nothingToRead() = test(content = { PageContent(400f, 600f, emptyList(), emptyList(), emptyList()) }) { aloud ->
        assertEquals(Aloud.Start.NO_TEXT, aloud.start { from(0, 0f) })
        assertFalse(aloud.isOn)
    }

    @Test fun aFailureGetsOneMoreTry() = test { aloud ->
        aloud.start { from(0, 0f) }
        untilSaying("First of page 0.")
        speaker.now!!.end.completeExceptionally(SpeakerFailed("gone"))
        until("connected again") { speaker.connections == 2 }
        until("again") { speaker.said.size == 2 && speaker.now != null }
        assertEquals("First of page 0.", speaker.now!!.text)
        speaker.now!!.end.completeExceptionally(SpeakerFailed("gone"))
        until("paused") { !aloud.isPlaying }
        assertTrue(aloud.isOn)
        assertEquals(R.string.aloud_failed, aloud.messages.receive())
        aloud.play()
        until("another try") { speaker.said.size == 3 }
    }

    @Test fun knowsWhichPieceItIsAt() = test(content = { number ->
        val text = "and these are so many words that the line is nearly full"
        if (number == 0) PageContent(400f, 600f, (0..37).map { line(72f + it * 12, if (it == 37) "The end. Here a new one begins which is quite long and so" else text) }, emptyList(), emptyList())
        else PageContent(400f, 600f, listOf(line(72f, "it ends over here.")), emptyList(), emptyList())
    }, pages = 2) { aloud ->
        aloud.start { at(1, 60f, 72f) }
        until("start") { speaker.now != null }
        val whole = "Here a new one begins which is quite long and so it ends over here."
        assertEquals(whole, speaker.now!!.text)
        assertEquals(0, aloud.piece!!.page)
        speaker.now!!.onWord(whole.indexOf("quite"))
        delay(20)
        assertEquals(0, aloud.piece!!.page)
        speaker.now!!.onWord(whole.indexOf("it ends"))
        until("the next page") { aloud.piece!!.page == 1 }
    }
}

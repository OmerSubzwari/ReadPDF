package com.personal.readpdf.aloud

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** With the voices of the emulator, which come from Google. */
@RunWith(AndroidJUnit4::class)
class AndroidSpeakerTest {
    private val speaker = AndroidSpeaker(InstrumentationRegistry.getInstrumentation().targetContext)

    @After fun close() = speaker.close()

    private fun connected(block: suspend CoroutineScope.(List<SpeakerVoice>) -> Unit) = runBlocking(Dispatchers.Main) {
        assertTrue("the emulator needs a voice", speaker.connect())
        block(speaker.voices())
    }

    @Test fun saysASentenceToItsEnd() = connected { voices ->
        Log.i("SpeakerTest", voices.joinToString { it.name } + ", usual ${speaker.usual}")
        val voice = voices.pick("en", null, speaker.usual, Locale.US)!!
        assertEquals("its letters", "Latn", voice.script)
        val at = CopyOnWriteArrayList<Int>()
        withTimeout(30_000) { speaker.say("One two three four.", voice, 2f) { at += it } }
        assertTrue("$at", at.contains(8) && at.last() == 14)
        val start = System.nanoTime()
        withTimeout(30_000) { speaker.say("One two three four.", voice, 1f) {} }
        assertTrue("slower", System.nanoTime() - start > 1_000_000_000)
    }

    @Test fun isSilentAtOnceWhenCancelled() = connected { voices ->
        val voice = voices.pick("en", null, speaker.usual, Locale.US)!!
        var ended = false
        val job = launch { speaker.say("This is a very long sentence that nobody wants to hear to its end. ".repeat(4), voice, 1f) {}; ended = true }
        delay(1500)
        job.cancel()
        job.join()
        assertEquals(false, ended)
        withTimeout(10_000) { speaker.say("Yes.", voice, 2f) {} } // doesn't wait for the long one
    }

    @Test fun knowsLanguages() = connected {
        assertEquals("en", speaker.languageOf("The tenant pays the rent before the first day of the month."))
        assertEquals("nl", speaker.languageOf("De huurder betaalt de huur voor de eerste dag van de maand."))
        assertEquals("de", speaker.languageOf("Der Mieter zahlt die Miete vor dem ersten Tag des Monats."))
        assertEquals(null, speaker.languageOf("12 34 56"))
    }
}

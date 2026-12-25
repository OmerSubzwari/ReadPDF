package com.personal.readpdf.aloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class VoicesTest {
    private fun voice(name: String, tag: String) = SpeakerVoice(name, Locale.forLanguageTag(tag))
    private val all = listOf(
        voice("en-us-x-b-local", "en-US"), voice("en-gb-x-a-local", "en-GB"), voice("en-US-language", "en-US"), voice("en-us-x-a-local", "en-US"),
        voice("nl-NL-language", "nl-NL"), voice("de-de-x-a-local", "de-DE"), voice("eo-x-a", "eo"),
    )
    private val inUse = Locale.forLanguageTag("en-GB")

    @Test fun voicesOfALanguageAreNumberedByCountry() {
        assertEquals(
            listOf("United Kingdom" to 1, "United States" to 1, "United States" to 2, "United States" to 3),
            all.of("en").named(inUse).map { it.country to it.number },
        )
        assertEquals("sorted by name, so that a number stays with its voice", listOf("en-US-language", "en-us-x-a-local", "en-us-x-b-local"), all.of("en").named(inUse).filter { it.country == "United States" }.map { it.voice.name })
        assertEquals(listOf("nl-NL-language"), all.of("nl").map { it.name })
        assertEquals("without a country", listOf("Esperanto" to 1), all.of("eo").named(inUse).map { it.country to it.number })
        assertEquals(emptyList<SpeakerVoice>(), all.of("fr"))
    }

    @Test fun knowsWhichLettersAVoiceCanSay() {
        fun can(script: String, text: String) = SpeakerVoice("a", Locale.ENGLISH, script).canRead(text)
        assertEquals(false, can("Latn", "پاکستان ایک ملک ہے۔"))
        assertEquals("joined forms, as in some PDFs", false, can("Latn", "\uFB58\uFE8E\uFB90\uFEB4\uFE98\uFE8E\uFEE5"))
        assertEquals(true, can("Arab", "پاکستان ایک ملک ہے۔"))
        assertEquals("English words are read by all", true, can("Arab", "Pakistan is a country."))
        assertEquals("a few foreign words", true, can("Latn", "The word سلام means peace, and it is used as a greeting."))
        assertEquals("a few English words", false, can("Latn", "پاکستان ایک ملک ہے۔ کراچی ایک بڑا شہر ہے۔ PDF"))
        assertEquals(true, can("Jpan", "日本語のテキスト"))
        assertEquals(true, can("Hans", "中文文本"))
        assertEquals(false, can("Hans", "Русский текст"))
        assertEquals("nothing but numbers", true, can("Latn", "1234 – 56"))
        assertEquals("not known", true, can("", "پاکستان"))
    }

    @Test fun picksTheVoiceThatFitsBest() {
        assertEquals("chosen by the user", "en-us-x-b-local", all.pick("en", chosen = "en-us-x-b-local", usual = "en-us-x-a-local", inUse)?.name)
        assertEquals("not there any more", "en-us-x-a-local", all.pick("en", chosen = "gone", usual = "en-us-x-a-local", inUse)?.name)
        assertEquals("the one Android uses is for another language", "en-gb-x-a-local", all.pick("en", chosen = null, usual = "de-de-x-a-local", inUse)?.name)
        assertEquals("the phone's country", "en-gb-x-a-local", all.pick("en", chosen = null, usual = null, inUse)?.name)
        assertEquals("de-de-x-a-local", all.pick("de", null, null, inUse)?.name)
        assertNull(all.pick("fr", null, null, inUse))
    }

    @Test fun languagesByName() {
        assertEquals(listOf("nl" to "Dutch", "en" to "English", "eo" to "Esperanto", "de" to "German"), all.languages(inUse))
    }

    @Test fun oldAndLongCodesAreTheSameLanguage() {
        val voices = listOf(voice("a", "iw-IL"), SpeakerVoice("b", Locale("eng", "GBR")))
        assertEquals(1, voices.of("he").size)
        assertEquals(1, voices.of("en").size)
        assertEquals("en", languageCode(Locale.forLanguageTag("eng")))
    }
}

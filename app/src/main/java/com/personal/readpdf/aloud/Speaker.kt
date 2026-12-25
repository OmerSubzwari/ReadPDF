package com.personal.readpdf.aloud

import java.lang.Character.UnicodeScript
import java.util.Locale

/** What Android has for speaking. Tests use another one. */
interface Speaker {
    /** False if the phone has nothing that can speak. Can be called again after [SpeakerFailed]. */
    suspend fun connect(): Boolean

    /** The ones that work offline. */
    suspend fun voices(): List<SpeakerVoice>

    /** The name of the voice that is set in Android's settings. */
    val usual: String?

    /** The language of a text, or null if that isn't clear. */
    suspend fun languageOf(text: String): String?

    /** Comes back when [text] was said. Cancelling makes it silent. [onWord] gives the letter it is at, from any thread. Throws [SpeakerFailed]. */
    suspend fun say(text: String, voice: SpeakerVoice, speed: Float, onWord: (Int) -> Unit)

    fun close()
}

class SpeakerFailed(message: String) : Exception(message)

/** [script] is the four-letter code of the letters its language is written with, such as Arab. Empty if that isn't known. */
data class SpeakerVoice(val name: String, val locale: Locale, val script: String = "") {
    val language get() = languageCode(locale)
}

/** False if a voice would be silent for most of [text]. Latin letters count as readable: voices for other languages say English words too. */
fun SpeakerVoice.canRead(text: String): Boolean {
    val known = when (script) {
        "" -> return true
        "Jpan" -> listOf("Hani", "Hira", "Kana")
        "Kore" -> listOf("Hang", "Hani")
        "Hans", "Hant" -> listOf("Hani")
        else -> listOf(script)
    }.map { runCatching { UnicodeScript.forName(it) }.getOrNull() ?: return true } + UnicodeScript.LATIN
    val letters = text.codePoints().filter(Character::isLetter).toArray().map { UnicodeScript.of(it) }.filter { it != UnicodeScript.COMMON && it != UnicodeScript.INHERITED }
    return letters.isEmpty() || letters.count { it in known } >= letters.size / 4f
}

/** Voices have no names that say something, so they are told apart by country and [number]. */
class NamedVoice(val voice: SpeakerVoice, val country: String, val number: Int)

private val LONG_CODES by lazy { Locale.getISOLanguages().associateBy { runCatching { Locale.forLanguageTag(it).isO3Language }.getOrNull() } }
private val OLD_CODES = mapOf("iw" to "he", "in" to "id", "ji" to "yi")

/** Two letters if the language has such a code. Voices and Android's own detection don't always use the same one. */
fun languageCode(locale: Locale): String = locale.language.let { code -> (if (code.length == 3) LONG_CODES[code] ?: code else code).let { OLD_CODES[it] ?: it } }

fun languageName(code: String, inUse: Locale): String = Locale.forLanguageTag(code).getDisplayLanguage(inUse).replaceFirstChar { it.titlecase(inUse) }

/** The voices of a language. Google's list has one of them twice, the second time as the one chosen in Android's settings. */
fun List<SpeakerVoice>.of(language: String): List<SpeakerVoice> = filter { it.language == language }

fun List<SpeakerVoice>.named(inUse: Locale): List<NamedVoice> = groupBy { it.locale.getDisplayCountry(inUse).ifEmpty { languageName(it.language, inUse) } }.toSortedMap()
    .flatMap { (country, voices) -> voices.sortedBy { it.name }.mapIndexed { index, voice -> NamedVoice(voice, country, index + 1) } }

/** The one that was [chosen], else the one from Android's settings, else one from the phone's country. */
fun List<SpeakerVoice>.pick(language: String, chosen: String?, usual: String?, inUse: Locale): SpeakerVoice? {
    val fitting = of(language).sortedBy { it.name }
    return fitting.find { it.name == chosen } ?: fitting.find { it.name == usual } ?: fitting.find { it.locale.country == inUse.country } ?: fitting.firstOrNull()
}

/** Codes and names of all languages there are voices for. */
fun List<SpeakerVoice>.languages(inUse: Locale): List<Pair<String, String>> = map { it.language }.distinct().map { it to languageName(it, inUse) }.sortedBy { it.second }

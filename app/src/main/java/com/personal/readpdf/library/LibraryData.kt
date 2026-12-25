package com.personal.readpdf.library

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MAX_PDFS = 1000
private const val MAX_HIGHLIGHTS = 500 // of one PDF

/** A place in a PDF that means the same on any screen: [offset] and [x] are the share of the page above and left of the screen. */
data class Position(val page: Int = 0, val offset: Float = 0f, val zoom: Float = 1f, val x: Float = 0f)

data class Bookmark(val page: Int, val label: String)

/** Marked text, as it was when the PDF was last saved. */
data class Highlight(val page: Int, val text: String, val colour: Int)

data class SavedPdf(
    val fingerprint: String,
    val uri: String,
    val name: String,
    val lastOpened: Long,
    val pageCount: Int,
    val position: Position = Position(),
    val crop: Boolean = false,
    val zoomLock: Boolean = false,
    val bookmarks: List<Bookmark> = emptyList(),
    val locked: Boolean = false, // needs a password
    val inRecents: Boolean = true,
    val highlights: List<Highlight> = emptyList(), // never of locked ones, because their text is secret
    val textMode: Boolean = false,
    val language: String? = null, // for reading aloud, if the user chose one
)

/** What is known of a PDF after its pages were moved. [places] says where each page is now; deleted ones are missing. */
fun SavedPdf.rearranged(places: Map<Int, Int>, count: Int): SavedPdf {
    val near = places.keys.filter { it > position.page }.minOrNull() ?: places.keys.filter { it < position.page }.maxOrNull()
    val here = places[position.page]
    return copy(
        pageCount = count,
        position = if (here != null) position.copy(page = here) else position.copy(page = places[near] ?: 0, offset = 0f),
        bookmarks = bookmarks.mapNotNull { mark -> places[mark.page]?.let { mark.copy(page = it) } }.sortedBy { it.page },
        highlights = highlights.mapNotNull { mark -> places[mark.page]?.let { mark.copy(page = it) } }.sortedBy { it.page },
    )
}

enum class PageColours { LIGHT, SEPIA, DARK }

enum class LineSpace { CLOSE, NORMAL, WIDE }

data class Settings(
    val colours: PageColours = PageColours.LIGHT,
    val keepScreenOn: Boolean = false,
    val rotationLock: Boolean = false,
    val volumeKeys: Boolean = true,
    val edgeBrightness: Boolean = true,
    val recentsAsList: Boolean = false,
    val toolColours: Map<String, Int> = emptyMap(), // 0xRRGGBB by the name of the tool
    val toolSizes: Map<String, Int> = emptyMap(), // 0 to 2 by the name of the tool
    val textSize: Int = 18, // of text mode, in sp, like the next two
    val textSerif: Boolean = false,
    val textSpace: LineSpace = LineSpace.NORMAL,
    val voiceSpeed: Float = 1f,
    val voices: Map<String, String> = emptyMap(), // names of voices by language
)

/** Everything the app remembers. [pdfs] are newest first, [open] has the fingerprints of the ones that aren't closed. */
data class LibraryData(
    val pdfs: List<SavedPdf> = emptyList(),
    val folders: List<String> = emptyList(),
    val settings: Settings = Settings(),
    val open: List<String> = emptyList(),
) {
    val openPdfs: List<SavedPdf> get() = open.mapNotNull(::find)

    fun withClosed(fingerprints: Collection<String>) = copy(open = open - fingerprints.toSet())

    /** Another PDF, or another version of it, takes the place of one that is open. */
    fun withOpenReplaced(old: String, new: String) = copy(open = open.map { if (it == old) new else it }.distinct())

    fun find(fingerprint: String) = pdfs.find { it.fingerprint == fingerprint }

    fun change(fingerprint: String, change: (SavedPdf) -> SavedPdf) =
        copy(pdfs = pdfs.map { if (it.fingerprint == fingerprint) change(it) else it })

    /** The same PDF with other contents, after changes to it were saved. */
    fun withContentsChanged(old: String, new: String): LibraryData =
        if (old == new) this else copy(pdfs = pdfs.filter { it.fingerprint != new || find(old) == null }.map { if (it.fingerprint == old) it.copy(fingerprint = new) else it }).withOpenReplaced(old, new)

    /** [pages] has the marked text of the pages that were looked at; the others keep what is known of them. */
    fun withHighlights(fingerprint: String, pages: Map<Int, List<Highlight>>): LibraryData = change(fingerprint) { pdf ->
        if (pdf.locked) pdf.copy(highlights = emptyList())
        else pdf.copy(highlights = (pdf.highlights.filter { it.page !in pages } + pages.values.flatten()).sortedBy { it.page }.take(MAX_HIGHLIGHTS))
    }

    /** A changed copy of a PDF has the same page and bookmarks. */
    fun withCopy(of: String, new: String, uri: String, name: String): LibraryData {
        val original = find(of) ?: return this
        return copy(pdfs = listOf(original.copy(fingerprint = new, uri = uri, name = name)) + pdfs.filter { it.fingerprint != new })
    }

    /**
     * Puts a PDF first. One that was opened before keeps its position and bookmarks, wherever it is now. If [instead] is
     * open, that was an earlier version of this file.
     */
    fun withOpened(fingerprint: String, uri: String, name: String, pageCount: Int, locked: Boolean, now: Long, instead: String? = null): LibraryData {
        val known = find(fingerprint) ?: SavedPdf(fingerprint, uri, name, now, pageCount)
        val opened = known.copy(uri = uri, name = name, lastOpened = now, pageCount = pageCount, locked = locked, inRecents = true)
        val all = listOf(opened) + pdfs.filter { it.fingerprint != fingerprint }
        val open = (if (instead == null) open else withOpenReplaced(instead, fingerprint).open).let { if (fingerprint in it) it else it + fingerprint }
        if (all.size <= MAX_PDFS) return copy(pdfs = all, open = open)
        val dropped = all.indexOfLast { it.bookmarks.isEmpty() && it.fingerprint !in open }.takeIf { it >= 0 } ?: all.lastIndex
        return copy(pdfs = all.filterIndexed { index, _ -> index != dropped }, open = open)
    }
}

fun SavedPdf.toJson(): JSONObject = JSONObject()
    .put("fingerprint", fingerprint).put("uri", uri).put("name", name)
    .put("lastOpened", lastOpened).put("pageCount", pageCount)
    .put("page", position.page).put("offset", position.offset.toDouble())
    .put("zoom", position.zoom.toDouble()).put("x", position.x.toDouble())
    .put("crop", crop).put("zoomLock", zoomLock).put("locked", locked).put("inRecents", inRecents).put("textMode", textMode).put("language", language)
    .put("bookmarks", JSONArray(bookmarks.map { JSONObject().put("page", it.page).put("label", it.label) }))
    .put("highlights", JSONArray(highlights.map { JSONObject().put("page", it.page).put("text", it.text).put("colour", it.colour) }))

/** Null if it is damaged. */
fun savedPdfFromJson(text: String): SavedPdf? = try {
    savedPdf(JSONObject(text))
} catch (_: JSONException) {
    null
}

private fun savedPdf(pdf: JSONObject) = SavedPdf(
    pdf.getString("fingerprint"), pdf.getString("uri"), pdf.optString("name"),
    pdf.optLong("lastOpened"), pdf.optInt("pageCount"),
    Position(pdf.optInt("page"), pdf.optDouble("offset", 0.0).toFloat(), pdf.optDouble("zoom", 1.0).toFloat(), pdf.optDouble("x", 0.0).toFloat()),
    pdf.optBoolean("crop"), pdf.optBoolean("zoomLock"),
    pdf.optJSONArray("bookmarks").objects().map { Bookmark(it.optInt("page"), it.optString("label")) },
    pdf.optBoolean("locked"), pdf.optBoolean("inRecents", true),
    pdf.optJSONArray("highlights").objects().map { Highlight(it.optInt("page"), it.optString("text"), it.optInt("colour")) },
    pdf.optBoolean("textMode"),
    pdf.optString("language").ifEmpty { null },
)

fun LibraryData.toJson(): String = JSONObject()
    .put("pdfs", JSONArray(pdfs.map { it.toJson() }))
    .put("folders", JSONArray(folders)).put("open", JSONArray(open))
    .put("settings", JSONObject()
        .put("colours", settings.colours.name).put("keepScreenOn", settings.keepScreenOn)
        .put("rotationLock", settings.rotationLock).put("volumeKeys", settings.volumeKeys)
        .put("edgeBrightness", settings.edgeBrightness).put("recentsAsList", settings.recentsAsList)
        .put("toolColours", JSONObject(settings.toolColours)).put("toolSizes", JSONObject(settings.toolSizes))
        .put("textSize", settings.textSize).put("textSerif", settings.textSerif).put("textSpace", settings.textSpace.name)
        .put("voiceSpeed", settings.voiceSpeed.toDouble()).put("voices", JSONObject(settings.voices)))
    .toString()

/** Missing or unknown values get their defaults, so files from other versions of the app load too. */
fun libraryFromJson(text: String): LibraryData {
    val json = JSONObject(text)
    val settings = json.optJSONObject("settings") ?: JSONObject()
    val normal = Settings()
    return LibraryData(
        pdfs = json.optJSONArray("pdfs").objects().filter { it.has("fingerprint") && it.has("uri") }.map(::savedPdf),
        folders = json.optJSONArray("folders").texts(),
        settings = Settings(
            PageColours.entries.find { it.name == settings.optString("colours") } ?: normal.colours,
            settings.optBoolean("keepScreenOn", normal.keepScreenOn),
            settings.optBoolean("rotationLock", normal.rotationLock),
            settings.optBoolean("volumeKeys", normal.volumeKeys),
            settings.optBoolean("edgeBrightness", normal.edgeBrightness),
            settings.optBoolean("recentsAsList", normal.recentsAsList),
            settings.optJSONObject("toolColours").numbers(),
            settings.optJSONObject("toolSizes").numbers(),
            settings.optInt("textSize", normal.textSize),
            settings.optBoolean("textSerif", normal.textSerif),
            LineSpace.entries.find { it.name == settings.optString("textSpace") } ?: normal.textSpace,
            settings.optDouble("voiceSpeed", normal.voiceSpeed.toDouble()).toFloat(),
            settings.optJSONObject("voices")?.let { all -> all.keys().asSequence().associateWith { all.optString(it) } }.orEmpty(),
        ),
        open = json.optJSONArray("open").texts(),
    )
}

private fun JSONObject?.numbers(): Map<String, Int> = this?.let { all -> all.keys().asSequence().associateWith { all.optInt(it) } }.orEmpty()

private fun JSONArray?.texts(): List<String> = if (this == null) emptyList() else List(length()) { optString(it) }

private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else List(length()) { optJSONObject(it) }.filterNotNull()

package com.personal.readpdf.home

import android.net.Uri
import com.personal.readpdf.library.SavedPdf
import java.text.Normalizer

/** A PDF whose name matches. [pdf] is what is remembered about it if it was opened before. */
class FoundPdf(val uri: Uri, val name: String, val pdf: SavedPdf?)

private val ACCENTS = Regex("\\p{Mn}+")

private fun String.plain() = Normalizer.normalize(this, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

/** True if every word of [query] is somewhere in [name]. */
fun nameMatches(name: String, query: String): Boolean {
    val words = query.plain().split(' ').filter { it.isNotEmpty() }
    val plain = name.plain()
    return words.isNotEmpty() && words.all { it in plain }
}

/** PDFs that were opened before, newest first, and then the others from the folders. */
fun findPdfs(query: String, pdfs: List<SavedPdf>, inFolders: List<FolderItem>): List<FoundPdf> {
    val known = pdfs.filter { nameMatches(it.name, query) }.map { FoundPdf(Uri.parse(it.uri), it.name, it) }
    val others = inFolders.filter { nameMatches(it.name, query) }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    return (known + others.map { FoundPdf(it.uri, it.name, null) }).distinctBy { it.uri.documentKey() }
}

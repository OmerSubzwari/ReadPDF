package com.personal.readpdf.engine

import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.OutlineIterator
import com.artifex.mupdf.fitz.PDFObject

private const val MAX_ENTRIES = 20_000
private const val MAX_DEPTH = 30

/**
 * Reads the contents list entry by entry. MuPDF's own loadOutline gives up on the whole list if a single
 * entry points to a page that doesn't exist.
 */
internal fun readOutline(document: Document): List<OutlineEntry> {
    val at = document.outlineIterator() ?: return emptyList()
    val entries = mutableListOf<OutlineEntry>()
    try {
        // The same place in the raw PDF, for the titles of entries MuPDF can't read
        var raw: PDFObject? = if (document.isPDF) document.asPDF().trailer.get("Root").get("Outlines").get("First") else null
        var depth = 0
        var here = true
        while (here && entries.size < MAX_ENTRIES) {
            entries += read(document, at, raw, depth) ?: break
            if (depth < MAX_DEPTH) when (at.down()) {
                OutlineIterator.ITERATOR_AT_ITEM -> {
                    raw = raw?.get("First")
                    depth++
                    continue
                }
                OutlineIterator.ITERATOR_AT_EMPTY -> at.up()
            }
            while (at.next() != OutlineIterator.ITERATOR_AT_ITEM) {
                if (at.up() != OutlineIterator.ITERATOR_AT_ITEM) {
                    here = false
                    break
                }
                raw = raw?.get("Parent")
                depth--
            }
            raw = raw?.get("Next")
        }
    } finally {
        at.destroy()
    }
    return entries
}

/** Null if there is no entry here at all. */
private fun read(document: Document, at: OutlineIterator, raw: PDFObject?, depth: Int): OutlineEntry? {
    val entry = OutlineEntry()
    entry.depth = depth
    entry.page = -1
    try {
        val item = at.item() ?: return null
        entry.title = item.title.orEmpty()
        item.uri?.let { uri ->
            val target = document.resolveLinkDestination(uri)
            entry.page = document.pageNumberFromLocation(target)
            if (target.hasY()) entry.y = target.y
        }
    } catch (_: RuntimeException) { // the target doesn't exist
        entry.title = entry.title ?: raw?.get("Title")?.takeIf { it.isString }?.asString().orEmpty()
    }
    entry.title = entry.title.trim().take(200)
    return entry
}

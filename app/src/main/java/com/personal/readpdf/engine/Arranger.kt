package com.personal.readpdf.engine

import android.os.ParcelFileDescriptor
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Link
import com.artifex.mupdf.fitz.LinkDestination
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFObject
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.Rect

/** Parts of a PDF that MuPDF drops when pages are moved. The first ones are needed to show the pages, the others belong to the whole PDF. */
private val FOR_PAGES = listOf("AcroForm", "Version", "Extensions", "Lang", "OutputIntents")
private val FOR_ALL = listOf("Metadata", "ViewerPreferences", "PageLayout", "PageMode", "AF")

/** Would lead from a note to its old page, and so bring along everything of the other PDF. */
private val TIES = listOf("P", "Popup", "Parent", "IRT", "RT", "A", "AA", "Dest", "StructParent")

/** Puts pages in a new order, takes some away, turns some and adds ones of other PDFs. [document] is of no other use after that. */
internal class Arranger(private val document: PDFDocument) {
    /** A link on an added page. It is made anew, once it is known where all pages are. */
    private class LinkToMake(val on: Int, val place: Rect, val address: String?, val source: Int, val target: LinkDestination?)

    private val count = document.countPages()
    private val links = mutableListOf<LinkToMake>()

    /** Page [allPages] of PDF [allSources], where 0 is [document] and 1 the first of [others], turned by [allTurns]. If not [whole], things that belong to no page are left out. */
    fun arrange(allSources: IntArray, allPages: IntArray, allTurns: IntArray, others: List<ParcelFileDescriptor>, whole: Boolean): Int {
        require(allSources.size == allPages.size && allTurns.size == allPages.size) { "Not a list of pages" }
        // A damaged PDF can say it has more pages than there are; MuPDF only notices when it looks for them
        val exist = allPages.indices.filter { allSources[it] > 0 || allPages[it] < count }
        val (sources, pages, turns) = listOf(allSources, allPages, allTurns).map { all -> IntArray(exist.size) { all[exist[it]] } }
        require(pages.isNotEmpty()) { "No pages" }
        val places = pages.indices.associateBy { sources[it] to pages[it] } // where each page will be
        require(places.size == pages.size) { "A page is there twice" }
        require(pages.indices.all { sources[it] in 0..others.size && turns[it] % 90 == 0 && pages[it] >= 0 }) { "No such page" }

        val order = pages.copyOf()
        others.forEachIndexed { index, file ->
            val wanted = pages.indices.filter { sources[it] == index + 1 }
            if (wanted.isEmpty()) file.close() else FdStream(file).use { stream -> addPages(stream, index + 1, wanted, pages, order) }
        }
        if (!whole || !order.contentEquals(IntArray(document.countPages()) { it })) rearrange(order, whole)
        for (link in links) make(link, places)
        for (at in turns.indices) if (turns[at] != 0) {
            val page = document.findPage(at)
            page.put("Rotate", (page.getInheritable("Rotate").asInteger() + turns[at]).mod(360))
        }
        return pages.size
    }

    private fun addPages(stream: FdStream, source: Int, wanted: List<Int>, pages: IntArray, order: IntArray) {
        val opened = Document.openDocument(stream, "application/pdf")
        try {
            check(!opened.needsPassword()) { "It needs a password" }
            val from = opened.asPDF()
            require(wanted.all { pages[it] in 0 until from.countPages() }) { "No such page" }
            // A form belongs to a whole PDF, so only what was filled in comes along
            if (from.trailer.get("Root").get("AcroForm").isDictionary) from.bake(false, true)
            for (at in wanted) readLinks(from, source, pages[at], at)
            val map = document.newPDFGraftMap() // things that several pages use are only copied once
            for (at in wanted) {
                order[at] = document.countPages()
                map.graftPage(order[at], from, pages[at])
                addNotes(from.findPage(pages[at]).get("Annots"), document.findPage(order[at]), map::graftObject)
            }
            map.destroy()
        } finally {
            opened.destroy()
        }
    }

    private fun addNotes(notes: PDFObject, page: PDFObject, copy: (PDFObject) -> PDFObject) {
        if (!notes.isArray) return
        val copies = document.newArray()
        for (index in 0 until notes.size()) {
            val note = notes.get(index)
            if (!note.isDictionary || note.get("Subtype").toString() in setOf("/Link", "/Popup", "/Widget")) continue
            TIES.forEach { note.delete(it) }
            val new = copy(note).let { if (it.isIndirect) it else document.addObject(it) }
            new.put("P", page)
            copies.put(copies.size(), new) // not push, see Notes.putBack
        }
        if (copies.size() > 0) page.put("Annots", copies)
    }

    private fun readLinks(from: PDFDocument, source: Int, number: Int, at: Int) {
        val page = from.loadPage(number)
        try {
            for (link in page.links.orEmpty()) {
                val uri = link.uri.orEmpty()
                if (Link.isExternal(uri)) links += LinkToMake(at, link.bounds, uri, source, null)
                else runCatching { from.resolveLinkDestination(uri) }.getOrNull()?.let { links += LinkToMake(at, link.bounds, null, source, it) }
                link.destroy()
            }
        } finally {
            page.destroy()
        }
    }

    private fun make(link: LinkToMake, places: Map<Pair<Int, Int>, Int>) {
        val target = link.target?.let { it to (places[link.source to it.page] ?: return) } // that page wasn't added
        val page = document.loadPage(link.on)
        try {
            if (target == null) page.createLink(link.place, link.address)
            else target.let { (old, now) -> page.createLink(link.place, LinkDestination(0, now, old.type, old.x, old.y, old.width, old.height, old.zoom)) }
        } finally {
            page.destroy()
        }
    }

    private fun rearrange(order: IntArray, whole: Boolean) {
        val root = document.trailer.get("Root")
        val keep = (if (whole) FOR_PAGES + FOR_ALL else FOR_PAGES).associateWith { root.get(it) }.filterValues { !it.isNull }
        val files = root.get("Names").get("EmbeddedFiles")
        val leftOver = leftOver(order.toSet())

        document.rearrangePages(order)
        keep.forEach { (name, value) -> root.put(name, value) }
        if (whole && !files.isNull) {
            if (!root.get("Names").isDictionary) root.put("Names", document.newDictionary())
            root.get("Names").put("EmbeddedFiles", files)
        }
        // Something could still lead to them, and then they would stay hidden in the file
        for (number in leftOver) document.deleteObject(number)
    }

    /** The numbers of deleted pages, of what is on them, and of fields that aren't on any page now. Those are also taken out of the form. */
    private fun leftOver(kept: Set<Int>): Set<Int> {
        val all = (0 until document.countPages()).groupBy({ it in kept }) { document.findPage(it) }
        val stays = all[true].orEmpty().flatMapTo(mutableSetOf()) { listOf(it.asIndirect()) + it.notes() }
        val goes = all[false].orEmpty().flatMapTo(mutableSetOf()) { listOf(it.asIndirect()) + it.notes() }
        goes -= stays // a page can be in a PDF twice
        goes -= 0
        val form = document.trailer.get("Root").get("AcroForm")
        removeFields(form.get("Fields"), goes, depth = 0)
        val calculated = form.get("CO")
        if (calculated.isArray) for (index in calculated.size() - 1 downTo 0) if (calculated.get(index).asIndirect() in goes) calculated.delete(index)
        return goes
    }

    private fun PDFObject.notes(): List<Int> = get("Annots").let { all -> if (all.isArray) List(all.size()) { all.get(it).asIndirect() } else emptyList() }

    /** Fields that lose all their parts here are added to [gone], because they still know what was filled in. */
    private fun removeFields(fields: PDFObject, gone: MutableSet<Int>, depth: Int) {
        if (!fields.isArray || depth > 50) return
        for (index in fields.size() - 1 downTo 0) {
            val field = fields.get(index)
            val parts = field.get("Kids")
            if (parts.isArray && parts.size() > 0) {
                removeFields(parts, gone, depth + 1)
                if (parts.size() == 0) gone += field.asIndirect()
            }
            if (field.asIndirect() in gone) fields.delete(index)
        }
    }
}

/** What the author allows: moving, adding and taking out pages. */
internal fun canArrange(document: Document) = document.hasPermission(Document.PERMISSION_ASSEMBLE) || document.hasPermission(Document.PERMISSION_EDIT)

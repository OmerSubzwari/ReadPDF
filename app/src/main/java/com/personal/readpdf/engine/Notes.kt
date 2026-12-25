package com.personal.readpdf.engine

import android.graphics.Bitmap
import android.graphics.Matrix
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFObject
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.Rect
import java.io.ByteArrayOutputStream
import java.util.Date

const val NOTE_HIGHLIGHT = 0
const val NOTE_UNDERLINE = 1
const val NOTE_STRIKEOUT = 2
const val NOTE_STICKY = 3
const val NOTE_INK = 4
const val NOTE_TEXT = 5
const val NOTE_PICTURE = 6
/** A type this app can't make or change, only delete. */
const val NOTE_OTHER = 9

private val MARKS = setOf(NOTE_HIGHLIGHT, NOTE_UNDERLINE, NOTE_STRIKEOUT)
private val BOXES = setOf(NOTE_STICKY, NOTE_TEXT, NOTE_PICTURE)
private const val MAX_NOTES_PER_PAGE = 500 // one answer can't be larger than 1 MB
private const val MAX_DRAWINGS_PER_PAGE = 3000 // these are small, and handwriting has many
private const val MAX_POINTS = 50_000
/** Marks the stamps with a picture of this app. Changing one from another app would change how it looks. */
private const val OWN_STAMP = "ReadPDF"
private const val MAX_LINES = 200

private val KINDS = mapOf(
    NOTE_HIGHLIGHT to PDFAnnotation.TYPE_HIGHLIGHT,
    NOTE_UNDERLINE to PDFAnnotation.TYPE_UNDERLINE,
    NOTE_STRIKEOUT to PDFAnnotation.TYPE_STRIKE_OUT,
    NOTE_STICKY to PDFAnnotation.TYPE_TEXT,
    NOTE_INK to PDFAnnotation.TYPE_INK,
    NOTE_TEXT to PDFAnnotation.TYPE_FREE_TEXT,
    NOTE_PICTURE to PDFAnnotation.TYPE_STAMP,
)

/**
 * The notes in a PDF. MuPDF has an undo of its own, but after a save it leaves undone notes in the file. So
 * a removed note is kept here, and putting it back brings back the very same one, with the same number.
 *
 * MuPDF's objects for notes must not be used after their page is closed, so they never leave this class.
 */
internal class Notes(private val document: PDFDocument) {
    private val removed = mutableMapOf<Int, PDFObject>()

    fun list(page: PDFPage, number: Int): List<Note> =
        page.annotations.orEmpty().filter { it.type != PDFAnnotation.TYPE_POPUP && it.type != PDFAnnotation.TYPE_WIDGET }
            .partition { it.type == PDFAnnotation.TYPE_INK }
            .let { (drawings, others) -> others.take(MAX_NOTES_PER_PAGE) + drawings.take(MAX_DRAWINGS_PER_PAGE) }
            .map { read(it, number) }

    /** With the strokes of a drawing. */
    fun get(page: PDFPage, number: Int, id: Int): Note = find(page, id).let { annotation ->
        read(annotation, number).apply {
            if (kind != NOTE_INK) return@apply
            val all = annotation.inkList.orEmpty()
            check(all.sumOf { it.size } <= MAX_POINTS) { "The drawing is too large" }
            strokeSizes = IntArray(all.size) { all[it].size }
            strokes = all.flatMap { stroke -> stroke.flatMap { listOf(it.x, it.y) } }.toFloatArray()
        }
    }

    fun add(page: PDFPage, note: Note, picture: Bitmap? = null): Note {
        val annotation = page.createAnnotation(KINDS.getValue(note.kind))
        try {
            if (note.kind in MARKS) {
                require(note.quads.size >= 8) { "Nothing is marked" } // MuPDF would write a box of endless size
                annotation.quadPoints = note.quads.toQuads()
            }
            if (note.kind == NOTE_PICTURE) {
                annotation.setStampImage(requireNotNull(picture).turnedBack(page))
                annotation.`object`.put("Name", document.newName(OWN_STAMP))
            }
            annotation.creationDate = Date()
            annotation.write(note)
        } catch (e: RuntimeException) {
            page.deleteAnnotation(annotation)
            throw e
        }
        return read(annotation, note.page)
    }

    fun change(page: PDFPage, note: Note) = find(page, note.id).write(note)

    fun remove(page: PDFPage, id: Int) {
        val annotation = find(page, id)
        removed[id] = annotation.`object`
        page.deleteAnnotation(annotation)
        page.update()
    }

    fun putBack(page: PDFPage, id: Int) {
        val note = checkNotNull(removed.remove(id)) { "Note $id wasn't removed" }
        val dictionary = page.`object`
        val all = dictionary.get("Annots")
        // Not push: MuPDF 1.28.5 then frees the note while the page still has it, and a later save ends the process or loses the note
        if (all.isArray) all.put(all.size(), note) else dictionary.put("Annots", document.newArray().apply { put(0, note) })
    }

    private fun find(page: PDFPage, id: Int): PDFAnnotation =
        checkNotNull(page.annotations.orEmpty().find { it.id == id && id > 0 }) { "Note $id isn't on the page" }

    private val PDFAnnotation.id get() = `object`.asIndirect()

    /** MuPDF turns pictures along with the page, but not text boxes. */
    private fun Bitmap.turnedBack(page: PDFPage): Image {
        val turn = page.`object`.getInheritable("Rotate").asInteger()
        val turned = if (turn % 360 == 0) this else Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(-turn.toFloat()) }, true)
        return Image(ByteArrayOutputStream().also { turned.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
    }

    private fun PDFAnnotation.write(note: Note) {
        if (note.kind in BOXES) rect = Rect(note.left, note.top, note.right, note.bottom)
        if (note.kind == NOTE_INK) {
            require(note.strokes.size >= 2 && note.strokeSizes.sum() * 2 == note.strokes.size) { "Nothing is drawn" }
            var at = 0
            setInkList(Array(note.strokeSizes.size) { stroke -> Array(note.strokeSizes[stroke]) { Point(note.strokes[at++], note.strokes[at++]) } })
            borderWidth = note.width
        }
        if (note.kind == NOTE_TEXT) {
            setDefaultAppearance("Helv", note.width, note.colour.parts()) // other scripts get a font of their own
            borderWidth = 0f
        }
        else if (note.kind != NOTE_PICTURE) color = note.colour.parts()
        opacity = note.opacity
        contents = note.text
        modificationDate = Date()
        update() // makes the picture that other apps show; has to happen before the page is closed
    }

    private fun read(annotation: PDFAnnotation, number: Int) = Note().apply {
        id = annotation.id
        page = number
        kind = KINDS.entries.find { it.value == annotation.type }?.key ?: NOTE_OTHER
        if (kind == NOTE_PICTURE && annotation.`object`.get("Name").asName() != OWN_STAMP) kind = NOTE_OTHER
        quads = if (annotation.hasQuadPoints()) annotation.quadPoints.orEmpty().take(MAX_LINES).toNumbers() else FloatArray(0)
        val box = annotation.bounds
        left = box.x0
        top = box.y0
        right = box.x1
        bottom = box.y1
        colour = annotation.color.toRgb()
        if (annotation.hasDefaultAppearance()) annotation.defaultAppearance.let { width = it.size; colour = it.color.toRgb() }
        else if (kind == NOTE_INK) width = annotation.borderWidth
        if (kind == NOTE_TEXT) annotation.rect.let { left = it.x0; top = it.y0; right = it.x1; bottom = it.y1 }
        strokes = FloatArray(0)
        strokeSizes = IntArray(0)
        opacity = annotation.opacity
        text = annotation.contents.orEmpty()
        marked = ""
        changed = annotation.modificationDate?.time ?: 0
    }

    private fun List<Quad>.toNumbers() = toTypedArray().toNumbers()

    private fun FloatArray.toQuads() = Array(size / 8) { at ->
        val n = at * 8
        Quad(this[n], this[n + 1], this[n + 2], this[n + 3], this[n + 4], this[n + 5], this[n + 6], this[n + 7])
    }

    private fun Int.parts() = floatArrayOf((this shr 16 and 255) / 255f, (this shr 8 and 255) / 255f, (this and 255) / 255f)

    /** PDF colours have one number for grey, three for red, green and blue, or four for printing inks. */
    private fun FloatArray?.toRgb(): Int {
        val (red, green, blue) = when (this?.size) {
            1 -> listOf(this[0], this[0], this[0])
            3 -> toList()
            4 -> (0..2).map { (1 - this[it]) * (1 - this[3]) }
            else -> listOf(0f, 0f, 0f)
        }.map { (it * 255).toInt().coerceIn(0, 255) }
        return red shl 16 or (green shl 8) or blue
    }
}

/** True if a signature field of the PDF has been signed. */
internal fun isSigned(document: PDFDocument): Boolean {
    val waiting = ArrayDeque(listOf(document.trailer.get("Root").get("AcroForm").get("Fields")))
    var looked = 0
    while (waiting.isNotEmpty() && looked++ < 20_000) {
        val fields = waiting.removeFirst()
        if (!fields.isArray) continue
        for (index in 0 until fields.size()) {
            val field = fields.get(index)
            if (field.get("FT").toString() == "/Sig" && field.get("V").isDictionary) return true
            waiting.add(field.get("Kids"))
        }
    }
    return false
}

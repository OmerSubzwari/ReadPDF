package com.personal.readpdf.pages

import java.io.OutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val SHORT = 595f // A4 in points
private const val LONG = 842f
private const val MOST_PIXELS = 3508 // along the long side: 300 dots per inch on A4

class PhotoPlace(val left: Float, val bottom: Float, val width: Float, val height: Float)

/** As large as fits on the page, in the middle. */
fun photoPlace(width: Int, height: Int, pageWidth: Float, pageHeight: Float): PhotoPlace {
    val scale = min(pageWidth / width, pageHeight / height)
    return PhotoPlace((pageWidth - width * scale) / 2, (pageHeight - height * scale) / 2, width * scale, height * scale)
}

/** More than this can't be seen on paper and only makes the PDF big. */
fun photoSize(width: Int, height: Int): Pair<Int, Int> {
    val scale = min(1f, MOST_PIXELS.toFloat() / max(width, height))
    return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}

/** Writes a PDF with a photo on each A4 page. The JPEGs go in as they are, so only one has to be in memory at a time. */
class PhotoPdf(private val out: OutputStream) {
    private var written = 0L
    private val starts = sortedMapOf<Int, Long>() // where each object begins
    private val pages = mutableListOf<Int>()
    private var next = 3 // 1 is the catalog and 2 the list of pages; both are written last

    init {
        write("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n") // four odd characters tell other programs that this isn't text
    }

    fun add(jpeg: ByteArray, width: Int, height: Int) {
        val (pageWidth, pageHeight) = if (width > height) LONG to SHORT else SHORT to LONG
        val place = photoPlace(width, height, pageWidth, pageHeight)
        val (page, contents, photo) = List(3) { next++ }
        pages += page
        obj(page, "<</Type/Page/Parent 2 0 R/MediaBox [0 0 ${pageWidth.toInt()} ${pageHeight.toInt()}]/Contents $contents 0 R/Resources<</XObject<</Photo $photo 0 R>>>>>>")
        val draw = String.format(Locale.ROOT, "q %.3f 0 0 %.3f %.3f %.3f cm /Photo Do Q", place.width, place.height, place.left, place.bottom).toByteArray()
        stream(contents, "", draw)
        stream(photo, "/Type/XObject/Subtype/Image/Width $width/Height $height/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode", jpeg)
    }

    fun finish() {
        obj(1, "<</Type/Catalog/Pages 2 0 R>>")
        obj(2, "<</Type/Pages/Count ${pages.size}/Kids[${pages.joinToString(" ") { "$it 0 R" }}]>>")
        val table = written
        write("xref\n0 $next\n0000000000 65535 f \n")
        for (start in starts.values) write(String.format(Locale.ROOT, "%010d 00000 n \n", start))
        write("trailer\n<</Size $next/Root 1 0 R>>\nstartxref\n$table\n%%EOF\n")
        out.flush()
    }

    private fun obj(number: Int, content: String) {
        starts[number] = written
        write("$number 0 obj\n$content\nendobj\n")
    }

    private fun stream(number: Int, entries: String, data: ByteArray) {
        starts[number] = written
        write("$number 0 obj\n<<$entries/Length ${data.size}>>\nstream\n")
        write(data)
        write("\nendstream\nendobj\n")
    }

    private fun write(text: String) = write(text.toByteArray(Charsets.ISO_8859_1))

    private fun write(bytes: ByteArray) {
        out.write(bytes)
        written += bytes.size
    }
}

package com.personal.readpdf.export

import com.personal.readpdf.engine.BOLD
import com.personal.readpdf.engine.ITALIC
import com.personal.readpdf.engine.LOWERED
import com.personal.readpdf.engine.Look
import com.personal.readpdf.engine.RAISED
import com.personal.readpdf.engine.STRIKEOUT
import com.personal.readpdf.engine.Span
import com.personal.readpdf.engine.UNDERLINE
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

class EncodedPicture(val bytes: ByteArray, val isPhoto: Boolean)

/**
 * Writes a .docx, which is a zip file with XML in it. [picture] gives what to show for a picture or drawing on a page;
 * null leaves it out. Only one picture at a time is in memory.
 */
suspend fun writeWord(laid: Laid, out: OutputStream, picture: suspend (page: Int, block: PictureBlock) -> EncodedPicture?) =
    ZipOutputStream(out.buffered()).use { WordFile(it, laid, picture).write() }

private const val NAMES = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
private const val RELATIONS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val TYPES = "application/vnd.openxmlformats-officedocument.wordprocessingml"
private const val START = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"

private class WordFile(private val zip: ZipOutputStream, private val laid: Laid, private val picture: suspend (Int, PictureBlock) -> EncodedPicture?) {
    private val pictures = mutableListOf<String>()

    suspend fun write() {
        // Pictures go into the zip while the text is written, so the text is collected first
        val text = StringBuilder(START).append("<w:document $NAMES xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\"><w:body>")
        laid.sections.forEachIndexed { at, section -> section(text, section, at) }
        text.append("</w:body></w:document>")
        add("word/document.xml", text)

        laid.header?.let { add("word/header1.xml", running("hdr", it)) }
        laid.footer?.let { add("word/footer1.xml", running("ftr", it)) }
        add("word/styles.xml", STYLES)
        add("word/numbering.xml", NUMBERING)
        add("word/settings.xml", SETTINGS)
        val parts = listOfNotNull("styles" to "styles.xml", "numbering" to "numbering.xml", "settings" to "settings.xml", laid.header?.let { "header" to "header1.xml" }, laid.footer?.let { "footer" to "footer1.xml" })
        add("word/_rels/document.xml.rels", relations(parts.map { (kind, file) -> Triple(kind, kind, file) } + pictures.mapIndexed { at, file -> Triple("picture${at + 1}", "image", "media/$file") }))
        add("_rels/.rels", relations(listOf(Triple("document", "officeDocument", "word/document.xml"))))
        add("[Content_Types].xml", START + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/><Default Extension=\"png\" ContentType=\"image/png\"/>" +
            "<Override PartName=\"/word/document.xml\" ContentType=\"$TYPES.document.main+xml\"/>" +
            parts.joinToString("") { (kind, file) -> "<Override PartName=\"/word/$file\" ContentType=\"$TYPES.$kind+xml\"/>" } + "</Types>")
    }

    private fun add(name: String, text: CharSequence) {
        zip.putNextEntry(ZipEntry(name))
        zip.writer().run { append(text); flush() } // the text of a long PDF is large, so there is only one of it in memory
        zip.closeEntry()
    }

    private fun relations(all: List<Triple<String, String, String>>) = START + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        all.joinToString("") { (id, kind, target) -> "<Relationship Id=\"$id\" Type=\"$RELATIONS/$kind\" Target=\"$target\"/>" } + "</Relationships>"

    private suspend fun section(out: StringBuilder, section: Section, number: Int) {
        val isLast = number == laid.sections.lastIndex
        val width = section.pages[0].width - section.margins.left - section.margins.right
        section.pages.forEachIndexed { at, page ->
            var newPage = at > 0 && page.startsPage // a new section starts a page by itself
            // A table can't start a page and has no space above it, so an empty line does that
            if (page.blocks.isEmpty() && (newPage || !isLast)) { out.append(space(1f, newPage)); newPage = false }
            page.blocks.forEachIndexed { place, block ->
                when (block) {
                    is Paragraph -> {
                        val isLastHeading = block.heading > 0 && page.blocks.drop(place).all { it is Paragraph && it.heading > 0 }
                        out.append(paragraph(block, newPage, staysWithNext = !isLastHeading))
                    }
                    is PictureBlock -> picture(page.page, block)?.let { out.append(picture(block, it, width, newPage)) } ?: if (newPage) out.append(space(1f, true)) else Unit
                    is TableBlock -> {
                        if (newPage || block.before > 1) out.append(space(block.before, newPage))
                        out.append(table(block))
                        val next = page.blocks.getOrNull(place + 1)
                        if (next !is Paragraph && next !is PictureBlock && !(next is TableBlock && next.before > 1)) out.append(space(1f, false))
                    }
                }
                newPage = false
            }
        }
        // The settings of a section are in its last paragraph, those of the last section stand on their own
        val settings = settings(section, number == 0)
        out.append(if (isLast) settings else "<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\" w:line=\"20\" w:lineRule=\"exact\"/><w:rPr><w:sz w:val=\"2\"/></w:rPr>$settings</w:pPr></w:p>")
    }

    private fun space(height: Float, newPage: Boolean) = "<w:p><w:pPr>${if (newPage) "<w:pageBreakBefore/>" else ""}<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"${twips(height.coerceIn(1f, 1000f))}\" w:lineRule=\"exact\"/><w:rPr><w:sz w:val=\"2\"/></w:rPr></w:pPr></w:p>"

    private fun settings(section: Section, isFirst: Boolean): String {
        val (width, height) = section.pages[0].run { width.coerceIn(72f, 1584f) to height.coerceIn(72f, 1584f) } // what Word can do
        val margins = section.margins
        // Room for one more line than on the page, because other fonts can be a bit wider or higher
        val bottom = (margins.bottom - 20).coerceAtLeast(18f)
        return "<w:sectPr>" +
            (if (laid.header != null) "<w:headerReference w:type=\"default\" r:id=\"header\"/>" else "") + (if (laid.footer != null) "<w:footerReference w:type=\"default\" r:id=\"footer\"/>" else "") +
            "<w:pgSz w:w=\"${twips(width)}\" w:h=\"${twips(height)}\"${if (width > height) " w:orient=\"landscape\"" else ""}/>" +
            "<w:pgMar w:top=\"${twips(margins.top)}\" w:right=\"${twips(margins.right)}\" w:bottom=\"${twips(bottom)}\" w:left=\"${twips(margins.left)}\" w:header=\"${twips(laid.header?.distance ?: 36f)}\" w:footer=\"${twips(laid.footer?.distance ?: 36f)}\" w:gutter=\"0\"/>" +
            (if (isFirst) "<w:pgNumType w:start=\"${laid.firstNumber}\"/>" else "") + (if (isFirst && laid.firstPageIsPlain) "<w:titlePg/>" else "") + "</w:sectPr>"
    }

    private fun paragraph(paragraph: Paragraph, newPage: Boolean, isRunning: Boolean = false, staysWithNext: Boolean = true) = buildString {
        append("<w:p><w:pPr>")
        if (paragraph.heading > 0) append("<w:pStyle w:val=\"Heading${paragraph.heading}\"/>")
        if (!staysWithNext) append("<w:keepNext w:val=\"0\"/>") // the style of a heading says otherwise
        if (newPage) append("<w:pageBreakBefore/>")
        if (paragraph.bullet > 0) append("<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"${paragraph.bullet}\"/></w:numPr>")
        val tabs = paragraph.tabs.filter { it > 0 }
        if (tabs.isNotEmpty()) append("<w:tabs>").append(tabs.joinToString("") { "<w:tab w:val=\"left\" w:pos=\"${twips(it)}\"/>" }).append("</w:tabs>")
        if (paragraph.rightToLeft) append("<w:bidi/>")
        append("<w:spacing w:before=\"${twips(paragraph.before)}\" w:after=\"0\" w:line=\"${twips(paragraph.lineHeight)}\" w:lineRule=\"atLeast\"/>")
        if (paragraph.indent != 0f || paragraph.firstLine != 0f || paragraph.bullet > 0) {
            append("<w:ind w:left=\"${twips(paragraph.indent)}\" w:right=\"0\" ")
            append(if (paragraph.firstLine < 0) "w:hanging=\"${twips(-paragraph.firstLine)}\"/>" else "w:firstLine=\"${twips(paragraph.firstLine)}\"/>")
        }
        when (paragraph.align) {
            Align.START -> Unit
            Align.CENTRE -> append("<w:jc w:val=\"center\"/>")
            Align.END -> append("<w:jc w:val=\"right\"/>") // Word turns this around in Arabic paragraphs
            Align.BOTH -> append("<w:jc w:val=\"both\"/>")
        }
        paragraph.spans.firstOrNull()?.let { append("<w:rPr>").append(look(it.look, paragraph.rightToLeft)).append("</w:rPr>") }
        append("</w:pPr>")
        for (span in paragraph.spans) append(run(span, paragraph.rightToLeft, isRunning))
        append("</w:p>")
    }

    private fun run(span: Span, rightToLeft: Boolean, isRunning: Boolean): String {
        val look = "<w:rPr>${look(span.look, rightToLeft)}</w:rPr>"
        if (!isRunning) return "<w:r>$look${words(span.text)}</w:r>"
        // The long form of a field: with the short one Word forgets the look when it counts
        val number = listOf("<w:fldChar w:fldCharType=\"begin\"/>", "<w:instrText xml:space=\"preserve\"> PAGE </w:instrText>", "<w:fldChar w:fldCharType=\"separate\"/>", "<w:t>1</w:t>", "<w:fldChar w:fldCharType=\"end\"/>").joinToString("") { "<w:r>$look$it</w:r>" }
        return span.text.split(PAGE_NUMBER).joinToString(number) { if (it.isEmpty()) "" else "<w:r>$look${words(it)}</w:r>" }
    }

    private fun words(text: String) = text.split('\t').joinToString("<w:tab/>") { if (it.isEmpty()) "" else "<w:t xml:space=\"preserve\">${it.forXml()}</w:t>" }

    private fun look(look: Look, rightToLeft: Boolean) = buildString {
        val font = wordFont(look)
        append("<w:rFonts w:ascii=\"$font\" w:hAnsi=\"$font\" w:cs=\"$font\"/>")
        if (look.has(BOLD)) append("<w:b/><w:bCs/>")
        if (look.has(ITALIC)) append("<w:i/><w:iCs/>")
        if (look.has(STRIKEOUT)) append("<w:strike/>")
        if (look.colour != 0) append("<w:color w:val=\"${colour(look.colour)}\"/>")
        val size = (look.size * 2).roundToInt().coerceIn(2, 3276)
        append("<w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/>")
        if (look.has(UNDERLINE)) append("<w:u w:val=\"single\"/>")
        if (look.has(RAISED)) append("<w:vertAlign w:val=\"superscript\"/>")
        if (look.has(LOWERED)) append("<w:vertAlign w:val=\"subscript\"/>")
        if (rightToLeft) append("<w:rtl/>")
    }

    private fun table(table: TableBlock) = buildString {
        append("<w:tbl><w:tblPr>")
        if (table.rightToLeft) append("<w:bidiVisual/>")
        append("<w:tblW w:w=\"${twips(table.widths.sum())}\" w:type=\"dxa\"/><w:tblInd w:w=\"${twips(table.indent.coerceAtLeast(0f))}\" w:type=\"dxa\"/>")
        if (table.hasLines) append("<w:tblBorders>").append(listOf("top", "left", "bottom", "right", "insideH", "insideV").joinToString("") { "<w:$it w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>" }).append("</w:tblBorders>")
        val side = if (table.hasLines) 80 else 0
        append("<w:tblLayout w:type=\"fixed\"/><w:tblCellMar><w:left w:w=\"$side\" w:type=\"dxa\"/><w:right w:w=\"${side / 2}\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>")
        for (width in table.widths) append("<w:gridCol w:w=\"${twips(width)}\"/>")
        append("</w:tblGrid>")
        table.rows.forEachIndexed { number, row ->
            append("<w:tr><w:trPr><w:trHeight w:val=\"${twips(table.heights[number])}\" w:hRule=\"atLeast\"/></w:trPr>")
            var column = 0
            for (cell in row) {
                append("<w:tc><w:tcPr><w:tcW w:w=\"${twips(table.widths.subList(column, column + cell.columns).sum())}\" w:type=\"dxa\"/>")
                if (cell.columns > 1) append("<w:gridSpan w:val=\"${cell.columns}\"/>")
                if (cell.continues) append("<w:vMerge w:val=\"continue\"/>") else if (goesOnBelow(table, number, column)) append("<w:vMerge w:val=\"restart\"/>")
                if (cell.colour != null) append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"${colour(cell.colour)}\"/>")
                if (cell.isInTheMiddle) append("<w:vAlign w:val=\"center\"/>")
                append("</w:tcPr>")
                if (cell.paragraphs.isEmpty()) append("<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\"/></w:pPr></w:p>")
                for (paragraph in cell.paragraphs) append(paragraph(paragraph, false))
                append("</w:tc>")
                column += cell.columns
            }
            append("</w:tr>")
        }
        append("</w:tbl>")
    }

    private fun goesOnBelow(table: TableBlock, row: Int, column: Int): Boolean {
        var at = 0
        for (cell in table.rows.getOrNull(row + 1) ?: return false) {
            if (at == column) return cell.continues
            at += cell.columns
        }
        return false
    }

    private fun picture(block: PictureBlock, encoded: EncodedPicture, room: Float, newPage: Boolean): String {
        val file = "image${pictures.size + 1}.${if (encoded.isPhoto) "jpeg" else "png"}"
        zip.setLevel(if (encoded.isPhoto) Deflater.BEST_SPEED else Deflater.DEFAULT_COMPRESSION) // a JPEG doesn't get smaller
        zip.putNextEntry(ZipEntry("word/media/$file"))
        zip.write(encoded.bytes)
        zip.closeEntry()
        zip.setLevel(Deflater.DEFAULT_COMPRESSION)
        pictures += file
        val number = pictures.size
        val shrink = (room / block.area.width).coerceAtMost(1f)
        val size = "cx=\"${(block.area.width * shrink * 12700).toLong().coerceAtLeast(1)}\" cy=\"${(block.area.height * shrink * 12700).toLong().coerceAtLeast(1)}\""
        val align = when (block.align) { Align.CENTRE -> "<w:jc w:val=\"center\"/>"; Align.END -> "<w:jc w:val=\"right\"/>"; else -> "" }
        val indent = block.indent.coerceAtMost((room - block.area.width).coerceAtLeast(0f))
        return "<w:p><w:pPr>${if (newPage) "<w:pageBreakBefore/>" else ""}<w:spacing w:before=\"${twips(block.before)}\" w:after=\"0\"/><w:ind w:left=\"${twips(indent)}\"/>$align<w:rPr><w:sz w:val=\"2\"/></w:rPr></w:pPr><w:r><w:rPr><w:sz w:val=\"2\"/></w:rPr><w:drawing>" +
            "<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent $size/><wp:docPr id=\"$number\" name=\"Picture $number\"/>" +
            "<a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
            "<pic:nvPicPr><pic:cNvPr id=\"$number\" name=\"$file\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed=\"picture$number\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
            "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext $size/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"
    }

    private fun running(kind: String, running: Running) = START + "<w:$kind $NAMES>" + running.paragraphs.joinToString("") { paragraph(it, newPage = false, isRunning = true) } + "</w:$kind>"
}

private fun twips(points: Float) = (points * 20).roundToInt()
private fun colour(rgb: Int) = "%06X".format(rgb)

/** Leaves out what XML can't hold, such as control characters and halves of pairs. */
private fun String.forXml() = buildString(length) {
    var at = 0
    while (at < this@forXml.length) {
        val code = this@forXml.codePointAt(at)
        at += Character.charCount(code)
        when {
            code == '<'.code -> append("&lt;")
            code == '>'.code -> append("&gt;")
            code == '&'.code -> append("&amp;")
            code < 0x20 || code in 0xD800..0xDFFF || code == 0xFFFE || code == 0xFFFF -> Unit
            else -> appendCodePoint(code)
        }
    }
}

private val STYLES = START + "<w:styles $NAMES><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/></w:rPr></w:rPrDefault><w:pPrDefault/></w:docDefaults>" +
    "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>" +
    (1..3).joinToString("") { "<w:style w:type=\"paragraph\" w:styleId=\"Heading$it\"><w:name w:val=\"heading $it\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/><w:pPr><w:keepNext/><w:outlineLvl w:val=\"${it - 1}\"/></w:pPr></w:style>" } + "</w:styles>"

private val NUMBERING = START + "<w:numbering $NAMES>" + listOf("•" to "Calibri", "o" to "Courier New").mapIndexed { at, (mark, font) ->
    "<w:abstractNum w:abstractNumId=\"$at\"><w:multiLevelType w:val=\"singleLevel\"/><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"bullet\"/><w:lvlText w:val=\"$mark\"/><w:lvlJc w:val=\"left\"/><w:pPr><w:ind w:left=\"360\" w:hanging=\"360\"/></w:pPr><w:rPr><w:rFonts w:ascii=\"$font\" w:hAnsi=\"$font\" w:cs=\"$font\"/></w:rPr></w:lvl></w:abstractNum>"
}.joinToString("") + "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num><w:num w:numId=\"2\"><w:abstractNumId w:val=\"1\"/></w:num></w:numbering>"

/** Without this Word opens the file in "compatibility mode". */
private val SETTINGS = START + "<w:settings $NAMES><w:compat><w:compatSetting w:name=\"compatibilityMode\" w:uri=\"http://schemas.microsoft.com/office/word\" w:val=\"15\"/></w:compat></w:settings>"

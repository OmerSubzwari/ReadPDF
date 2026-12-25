package com.personal.readpdf.export

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.BOLD
import com.personal.readpdf.engine.ITALIC
import com.personal.readpdf.engine.Look
import com.personal.readpdf.engine.MONO
import com.personal.readpdf.engine.Picture
import com.personal.readpdf.engine.RAISED
import com.personal.readpdf.engine.SERIF
import com.personal.readpdf.engine.Span
import com.personal.readpdf.engine.UNDERLINE
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class WordFileTest {
    private val look = Look("Arial", 11f, 0, 0)
    private val margins = Margins(50f, 60f, 70f, 80f)
    private fun paragraph(text: String, look: Look = this.look) = Paragraph(listOf(Span(text, look)), 14f)
    private fun section(vararg pages: List<Block>, width: Float = 595f) = Section(margins, pages.mapIndexed { at, blocks -> PageBlocks(at, width, 842f, blocks) })
    private fun one(vararg blocks: Block) = Laid(listOf(section(blocks.toList())))

    private fun files(laid: Laid): Map<String, ByteArray> {
        val out = ByteArrayOutputStream()
        runBlocking { writeWord(laid, out) { _, block -> EncodedPicture(byteArrayOf(block.area.left.toInt().toByte()), block.picture?.isPhoto ?: false) } }
        val zip = ZipInputStream(ByteArrayInputStream(out.toByteArray()))
        return generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes() }
    }

    private fun xml(bytes: ByteArray): Element = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
    private fun document(laid: Laid) = xml(files(laid).getValue("word/document.xml"))
    private fun Element.all(name: String): List<Element> = getElementsByTagName(name).let { list -> List(list.length) { list.item(it) as Element } }
    private fun Element.value(name: String) = all(name).first().getAttribute("w:val")

    @Test fun everyPartIsReadableAndKnown() {
        val picture = PictureBlock(Area(7f, 0f, 107f, 50f), Picture(Area(0f, 0f, 1f, 1f), true) { ByteArray(0) }, Align.CENTRE, 0f)
        val files = files(Laid(listOf(section(listOf(paragraph("a").copy(bullet = 1), picture))), Running(listOf(paragraph("Top")), 20f), Running(listOf(paragraph("Page $PAGE_NUMBER")), 20f)))
        for ((name, bytes) in files) if (name.endsWith(".xml") || name.endsWith(".rels")) xml(bytes)
        val types = files.getValue("[Content_Types].xml").decodeToString()
        for (name in files.keys.filter { it.startsWith("word/") && it.endsWith(".xml") }) assertTrue(name, "PartName=\"/$name\"" in types)
        for (target in xml(files.getValue("word/_rels/document.xml.rels")).all("Relationship").map { it.getAttribute("Target") }) assertTrue(target, "word/$target" in files)
        assertArrayEquals(byteArrayOf(7), files.getValue("word/media/image1.jpeg"))
    }

    @Test fun strangeLettersDoNotBreakTheFile() {
        val text = "a<b>&\"c\u0000\u0008\uFFFE\uD800 é مرحبا \uD83D\uDE00"
        assertEquals("a<b>&\"c é مرحبا \uD83D\uDE00", document(one(paragraph(text))).all("w:t").joinToString("") { it.textContent })
    }

    @Test fun looks() {
        val run = document(one(paragraph("x", Look("TimesNewRomanPS-BoldMT", 10.5f, 0xff0000, BOLD or ITALIC or UNDERLINE or RAISED)))).all("w:r").single()
        assertEquals("Times New Roman", run.all("w:rFonts").single().getAttribute("w:ascii"))
        assertEquals("21", run.value("w:sz"))
        assertEquals("FF0000", run.value("w:color"))
        assertEquals("single", run.value("w:u"))
        assertEquals("superscript", run.value("w:vertAlign"))
        assertEquals(1 to 1, run.all("w:b").size to run.all("w:i").size)
    }

    @Test fun fontsThatWordKnows() {
        fun font(name: String, style: Int = 0) = wordFont(Look(name, 11f, 0, style))
        assertEquals("Calibri", font("Calibri-Bold"))
        assertEquals("Calibri Light", font("CalibriLight"))
        assertEquals("Aptos Display", font("Aptos Display"))
        assertEquals("Arial", font("ArialMT"))
        assertEquals("Arial", font("Helvetica-Oblique"))
        assertEquals("Courier New", font("CourierNewPS-BoldMT"))
        assertEquals("Segoe UI", font("SegoeUI,Bold"))
        assertEquals("Times New Roman", font("NimbusRomNo9L-Regu"))
        assertEquals("Times New Roman", font("CMR10"))
        assertEquals("Times New Roman", font("Unknown", SERIF))
        assertEquals("Courier New", font("Unknown", MONO))
        assertEquals("Arial", font("Unknown"))
    }

    @Test fun everyPageStartsAPage() {
        val table = TableBlock(listOf(50f), listOf(20f), listOf(listOf(Cell(1, false, null, emptyList()))), true, 0f)
        val body = document(Laid(listOf(section(listOf(paragraph("1")), listOf(paragraph("2"), paragraph("more")), listOf(table), emptyList()))))
        assertEquals(3, body.all("w:pageBreakBefore").size)
        assertEquals("2", (body.all("w:pageBreakBefore")[0].parentNode.parentNode as Element).textContent)
    }

    @Test fun pagesKeepTheirSizeAndMargins() {
        val sections = document(Laid(listOf(section(listOf(paragraph("1"))), section(listOf(paragraph("2")), width = 1000f)))).all("w:sectPr")
        assertEquals(listOf("11900", "20000"), sections.map { it.all("w:pgSz").single().getAttribute("w:w") })
        assertEquals("landscape", sections[1].all("w:pgSz").single().getAttribute("w:orient"))
        assertEquals("1000", sections[0].all("w:pgMar").single().getAttribute("w:left"))
        assertEquals("a new section already starts a page", 0, document(Laid(listOf(section(listOf(paragraph("1"))), section(listOf(paragraph("2")), width = 1000f)))).all("w:pageBreakBefore").size)
    }

    @Test fun aLineMoreFitsOnAPage() = assertEquals("${(80 - 20) * 20}", document(one(paragraph("a"))).all("w:pgMar").single().getAttribute("w:bottom"))

    @Test fun aHeadingStaysWithItsTextButNotWithTheNextPage() {
        val paragraphs = document(Laid(listOf(section(listOf(paragraph("Title").copy(heading = 1), paragraph("text"), paragraph("Last").copy(heading = 1)), listOf(paragraph("Next").copy(heading = 1), paragraph("text")))))).all("w:p")
        assertEquals(listOf(true, true, false, true, true), paragraphs.map { it.all("w:keepNext").isEmpty() })
    }

    @Test fun paragraphs() {
        val paragraphs = document(one(paragraph("a").copy(heading = 2, before = 6f), paragraph("b\tc").copy(indent = 18f, firstLine = -18f, bullet = 1, align = Align.BOTH), paragraph("مرحبا").copy(rightToLeft = true))).all("w:p")
        assertEquals("Heading2", paragraphs[0].value("w:pStyle"))
        assertEquals("120", paragraphs[0].all("w:spacing").single().getAttribute("w:before"))
        assertEquals("360" to "360", paragraphs[1].all("w:ind").single().run { getAttribute("w:left") to getAttribute("w:hanging") })
        assertEquals("both", paragraphs[1].value("w:jc"))
        assertEquals(1 to 1, paragraphs[1].all("w:tab").size to paragraphs[1].all("w:numPr").size)
        assertEquals(1 to 1, paragraphs[2].all("w:bidi").size to paragraphs[2].all("w:r").single().all("w:rtl").size)
    }

    @Test fun joinedCells() {
        fun cell(text: String, columns: Int = 1, continues: Boolean = false, colour: Int? = null) = Cell(columns, continues, colour, if (text.isEmpty()) emptyList() else listOf(paragraph(text)))
        val table = document(one(TableBlock(listOf(50f, 60f), listOf(20f, 20f, 20f), listOf(listOf(cell("wide", 2, colour = 0x204060)), listOf(cell("a"), cell("high")), listOf(cell("b"), cell("", continues = true))), true, 0f))).all("w:tbl").single()
        val cells = table.all("w:tc")
        assertEquals("2", cells[0].value("w:gridSpan"))
        assertEquals("204060", cells[0].all("w:shd").single().getAttribute("w:fill"))
        assertEquals(listOf("restart", "continue"), table.all("w:vMerge").map { it.getAttribute("w:val") })
        assertTrue("Word wants a paragraph in every cell", cells.all { it.all("w:p").isNotEmpty() })
    }

    /** Word says that the file is damaged if a table ends the text, and joins tables that touch. */
    @Test fun tablesHaveAParagraphAfterThem() {
        val table = TableBlock(listOf(50f), listOf(20f), listOf(listOf(Cell(1, false, null, emptyList()))), true, 0f)
        val body = document(one(table, table)).all("w:body").single()
        val children = List(body.childNodes.length) { body.childNodes.item(it).nodeName }
        assertTrue("$children", children.zipWithNext().none { (a, b) -> a == "w:tbl" && b != "w:p" })
    }

    @Test fun pageNumbersCount() {
        val files = files(Laid(listOf(section(listOf(paragraph("1")))), footer = Running(listOf(paragraph("Page $PAGE_NUMBER of 9")), 20f), firstNumber = 5))
        val footer = xml(files.getValue("word/footer1.xml"))
        assertTrue("PAGE" in footer.all("w:instrText").single().textContent)
        assertEquals(listOf("begin", "separate", "end"), footer.all("w:fldChar").map { it.getAttribute("w:fldCharType") })
        assertTrue("Word takes the look from here when it counts", footer.all("w:r").all { it.all("w:sz").size == 1 })
        assertEquals("Page 1 of 9", footer.all("w:t").joinToString("") { it.textContent })
        assertEquals("5", xml(files.getValue("word/document.xml")).all("w:pgNumType").single().getAttribute("w:start"))
    }

    @Test fun plainText() {
        val table = TableBlock(listOf(50f, 60f), listOf(20f), listOf(listOf(Cell(1, false, null, listOf(paragraph("a"), paragraph("b"))), Cell(1, false, null, listOf(paragraph("c"))))), true, 0f)
        val laid = Laid(listOf(section(listOf(paragraph("Title").copy(heading = 1), paragraph("One").copy(before = 10f), paragraph("point").copy(bullet = 1), table), emptyList(), listOf(paragraph("Next")))))
        assertEquals("Title\n\nOne\n• point\na b\tc\n\nNext\n", plainText(laid))
    }
}

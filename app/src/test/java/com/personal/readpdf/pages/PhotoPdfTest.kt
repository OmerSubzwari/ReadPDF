package com.personal.readpdf.pages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class PhotoPdfTest {
    private fun make(vararg sizes: Pair<Int, Int>): String {
        val out = ByteArrayOutputStream()
        PhotoPdf(out).run {
            for ((width, height) in sizes) add(byteArrayOf(-1, -40, 7, 7, 7), width, height)
            finish()
        }
        return out.toByteArray().toString(Charsets.ISO_8859_1)
    }

    @Test fun everyObjectIsWhereTheTableSays() {
        val pdf = make(100 to 200, 200 to 100)
        assertTrue(pdf.startsWith("%PDF-1."))
        val table = pdf.substringAfterLast("startxref\n").substringBefore("\n").toInt()
        val lines = pdf.substring(table).lines()
        assertEquals("xref", lines[0])
        val count = lines[1].substringAfter(" ").toInt()
        for (number in 1 until count) {
            val line = lines[2 + number]
            assertEquals("each line has 20 bytes with its end", 19, line.length)
            val at = line.take(10).toInt()
            assertTrue("object $number", pdf.startsWith("$number 0 obj", at))
        }
        assertTrue(pdf.contains("/Size $count"))
        assertTrue(pdf.contains("/Count 2"))
    }

    @Test fun pageLiesIfThePhotoLies() {
        assertTrue(make(100 to 200).contains("/MediaBox [0 0 595 842]"))
        assertTrue(make(200 to 100).contains("/MediaBox [0 0 842 595]"))
    }

    @Test fun photoFillsThePageWithoutBeingStretched() {
        val place = photoPlace(1000, 1000, 595f, 842f)
        assertEquals(595f, place.width, 0.01f)
        assertEquals(595f, place.height, 0.01f)
        assertEquals(0f, place.left, 0.01f)
        assertEquals("in the middle", 123.5f, place.bottom, 0.01f)
        val tall = photoPlace(100, 400, 595f, 842f)
        assertEquals(842f, tall.height, 0.01f)
        assertEquals(210.5f, tall.width, 0.01f)
    }

    @Test fun bigPhotosAreMadeSmaller() {
        assertEquals(3508 to 1754, photoSize(8000, 4000))
        assertEquals("small ones stay", 800 to 600, photoSize(800, 600))
        assertEquals("never nothing", 3508 to 1, photoSize(100_000, 2))
    }
}

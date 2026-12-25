package com.personal.readpdf.engine

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

class PageContentTest {
    private val file = File.createTempFile("page", null)
    private val look = Look("Arial", 11f, 0xff0000, BOLD or RAISED)
    private val page = PageContent(
        595f, 842f,
        listOf(TextLine(Area(1f, 2f, 3f, 4f), 3.5f, true, listOf(Span("mer é \uD83D\uDE00", look), Span("مرحبا", look.copy(size = 7.5f)))), TextLine(Area(5f, 6f, 7f, 8f), 9f, false, emptyList())),
        listOf(Shape(Area(0f, 0f, 10f, 1f), 0x123456, true), Shape(Area(0f, 0f, 10f, 10f), 0, false)),
        listOf(Picture(Area(0f, 0f, 5f, 5f), true) { byteArrayOf(1, 2, 3) }, Picture(Area(0f, 0f, 6f, 6f), false) { byteArrayOf(4) }),
    )

    @After fun clean() { file.delete() }

    private fun write() = DataOutputStream(file.outputStream().buffered()).use { page.writeTo(it) }

    @Test fun comesBackUnchanged() {
        write()
        val back = readPageContent(file)
        assertEquals(595f to 842f, back.width to back.height)
        assertEquals(page.lines, back.lines)
        assertEquals(page.shapes, back.shapes)
        assertEquals(page.pictures.map { it.area to it.isPhoto }, back.pictures.map { it.area to it.isPhoto })
        assertArrayEquals(byteArrayOf(1, 2, 3), back.pictures[0].read())
        assertArrayEquals(byteArrayOf(4), back.pictures[1].read())
    }

    /** The engine works on files from strangers, so the app doesn't trust what comes out of it. */
    @Test fun nonsenseIsRefused() {
        file.writeBytes(ByteArray(40) { -1 })
        assertThrows(IOException::class.java) { readPageContent(file) }
        write()
        file.writeBytes(file.readBytes().dropLast(2).toByteArray())
        assertThrows(IOException::class.java) { readPageContent(file) }
        file.writeBytes(ByteArray(0))
        assertThrows(IOException::class.java) { readPageContent(file) }
    }
}

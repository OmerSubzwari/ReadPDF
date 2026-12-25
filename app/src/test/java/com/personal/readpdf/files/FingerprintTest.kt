package com.personal.readpdf.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.random.Random

class FingerprintTest {
    private val bytes = Random(1).nextBytes(300_000)

    private fun of(bytes: ByteArray) = fingerprint(bytes.size.toLong()) { at, buffer -> bytes.copyInto(buffer, 0, at.toInt(), at.toInt() + buffer.size) }

    private fun changedAt(index: Int) = bytes.clone().also { it[index]++ }

    @Test fun sameBytesSameFingerprint() = assertEquals(of(bytes), of(bytes.clone()))

    @Test fun changeAtStartOrEndIsNoticed() {
        for (index in listOf(0, 65_535, bytes.size - 65_536, bytes.size - 1)) assertNotEquals(of(bytes), of(changedAt(index)))
    }

    @Test fun sizeIsPartOfIt() = assertNotEquals(of(ByteArray(200_000)), of(ByteArray(200_001)))

    @Test fun smallFilesWork() {
        val all = listOf(0, 10, 65_536, 100_000).map { of(bytes.copyOf(it)) }
        assertEquals(4, all.toSet().size)
        assertEquals(64, all[0].length)
    }

    @Test fun strangeNamesAreMadeSafe() {
        assertEquals("b.pdf", safeName("../a/b.pdf"))
        assertEquals("b.pdf", safeName("C:\\a\\b.pdf"))
        assertEquals("a b.PDF", safeName("a\u0000\n b.PDF"))
        assertEquals("notes.pdf", safeName("notes"))
        for (nothing in listOf(null, "", "  ", "..", "/")) assertEquals("document.pdf", safeName(nothing))
        assertEquals(120, safeName("x".repeat(500)).length)
    }
}

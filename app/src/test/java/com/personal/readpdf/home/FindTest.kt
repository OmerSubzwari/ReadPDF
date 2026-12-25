package com.personal.readpdf.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FindTest {
    @Test fun wordsMatchInAnyOrderWithoutAccentsOrCapitals() {
        assertTrue(nameMatches("Résumé_Final.pdf", "final resume"))
        assertTrue(nameMatches("Database systems.pdf", "  DATA "))
        assertFalse(nameMatches("Database systems.pdf", "data notes"))
    }

    @Test fun otherScriptsMatchToo() = assertTrue(nameMatches("مرحبا.pdf", "مرح"))

    @Test fun nothingTypedFindsNothing() = assertFalse(nameMatches("a.pdf", " "))
}

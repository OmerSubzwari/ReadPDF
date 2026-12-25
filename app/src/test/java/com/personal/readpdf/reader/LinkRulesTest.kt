package com.personal.readpdf.reader

import com.personal.readpdf.engine.PageLink
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkRulesTest {
    private fun web(address: String) = linkAction(PageLink().also { it.page = -1; it.address = address })

    @Test fun onlyWebAndMailLeaveTheApp() {
        for (address in listOf("https://example.com/a?b=c", "http://example.com", "HTTPS://EXAMPLE.COM", "mailto:someone@example.com"))
            assertEquals(LinkAction.OpenWeb(address), web(address))
        for (address in listOf("file:///sdcard/a.pdf", "intent://scan/#Intent;end", "javascript:alert(1)", "tel:123", "content://x/y", "https", " https://example.com"))
            assertEquals(address, LinkAction.Unsupported, web(address))
    }

    @Test fun pagesAreJumpedTo() = assertEquals(LinkAction.GoTo(19, 300f), linkAction(PageLink().also { it.page = 19; it.y = 300f }))

    @Test fun missingPageIsBroken() = assertEquals(LinkAction.Broken, linkAction(PageLink().also { it.page = -1 }))
}

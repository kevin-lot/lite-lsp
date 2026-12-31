package me.kevinlot.lite.core

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkPathTest {
    @Test
    fun `a path gives its last segment and what is before`() {
        assertEquals(
            "setup.md",
            LinkPath("docs/fr/setup.md").name,
        )
        assertEquals(
            "docs/fr",
            LinkPath("docs/fr/setup.md").folder,
        )
        assertEquals("setup.md", LinkPath("setup.md").name)
        assertEquals("", LinkPath("setup.md").folder)
    }
}

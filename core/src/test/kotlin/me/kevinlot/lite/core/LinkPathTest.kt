package me.kevinlot.lite.core

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkPathTest {
    @Test
    fun `a path gives its last segment and what is before`() {
        assertEquals("setup.md", LinkPath("docs/fr/setup.md").name)
        assertEquals("docs/fr", LinkPath("docs/fr/setup.md").folder)
        assertEquals("setup.md", LinkPath("setup.md").name)
        assertEquals("", LinkPath("setup.md").folder)
    }

    @Test
    fun `a renamed file keeps its extension out`() {
        assertEquals(LinkPath("ci/bar"), LinkPath("ci/foo").renamed("bar.just", ".just"))
        assertEquals(LinkPath("ci/bar.just"), LinkPath("ci/foo.just").renamed("bar.just", ".just"))
    }

    @Test
    fun `a renamed file keeps its folder`() {
        assertEquals(LinkPath("../docs/install.md"), LinkPath("../docs/setup.md").renamed("install.md"))
        assertEquals(LinkPath("install.md"), LinkPath("setup.md").renamed("install.md"))
    }
}

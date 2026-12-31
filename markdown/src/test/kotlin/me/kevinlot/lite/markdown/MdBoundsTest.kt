package me.kevinlot.lite.markdown

import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MdBoundsTest {
    @Test
    fun `a deep list keeps its first levels`() {
        val text = (0 until 300).joinToString("") { "  ".repeat(it) + "- x\n" }
        val lines = bounded(text).lines()
        assertEquals(
            MdBounds.MAX_PREFIX,
            lines.maxOf { it.length - it.trimStart().length },
        )
        assertEquals(
            (0 until 50).joinToString("") { "  ".repeat(it) + "- x\n" },
            lines.take(50).joinToString("") { "$it\n" },
        )
    }

    @Test
    fun `a long line is cut with a mark`() {
        val text = "# title\n" + "a ".repeat(MdBounds.MAX_BLOCK) + "\n"
        val line = bounded(text).lines()[1]
        assertEquals(
            MdBounds.MAX_BLOCK + MdBounds.CUT.length,
            line.length,
        )
        assertTrue(line.endsWith(MdBounds.CUT))
    }

    @Test
    fun `a long list of short items is not cut`() {
        val text = "- item\n".repeat(MdBounds.MAX_BLOCK)
        assertEquals(text, bounded(text))
    }

    @Test
    fun `a long paragraph of short lines is cut with a mark`() {
        val text = "word\n".repeat(MdBounds.MAX_BLOCK) + "\n# next\n"
        val shown = bounded(text)
        assertTrue(shown.length < MdBounds.MAX_BLOCK + 100)
        assertTrue(
            shown,
            MdBounds.CUT + "\n\n# next" in shown,
        )
    }

    @Test
    fun `a normal file is unchanged`() {
        val text = "# Title\n\n> quote\n> - item\n\n1. one\n   2. two\n\n```kotlin\n    code\n```\n"
        assertEquals(text, bounded(text))
    }

    private fun bounded(text: String): String {
        return MdBounds
            .parse(text, GFMFlavourDescriptor())
            .text
    }
}

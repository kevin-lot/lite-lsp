package me.kevinlot.lite.markdown

import me.kevinlot.lite.core.assertRestartsAtState0
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** File types and the lexer. */
@RunWith(JUnit4::class)
class MdLexerTest : MdTestCase() {
    /** The editor re-lexes from the nearest token whose state is 0: the tokens must come out the same. */
    @Test
    fun `lexing restarts at any state 0 token`() {
        val text = (
            "Title\n===\ntext [a\nb](c.md) `x.kt` <img src=\"a.png\">\n---\n\n---\n> ```kotlin\n> val a = 1\n>\n> "
            + "```\n"
            + "> # Quoted\n```\ncode\n```\n---\n[r]: x\n"
        )
        val all = assertRestartsAtState0(text) { MdLexer() }.map { it.type.toString() }
        assertEquals(2, all.count { it == "SETEXT_MARKER" })
        assertEquals(2, all.count { it == "HR" })
        assertEquals(2, all.count { it == "FENCE_END" })
    }
}

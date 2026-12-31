package me.kevinlot.lite.core

import com.intellij.openapi.util.TextRange
import org.junit.Assert.assertEquals
import org.junit.Test

class EmbeddedCodeTest {
    private val host = "echo {{a}}{{b}} done"

    @Test
    fun `a code with nothing left has no piece`() {
        val all = TextSpan(TextRange(5, 10), "x")
        assertEquals(
            "",
            read(EmbeddedCode.of(
                TextRange(5, 10),
                listOf(all),
                prefix = "(",
                suffix = ")",
            )),
        )
        assertEquals(
            "",
            read(EmbeddedCode.of(
                TextRange(5, 5),
                prefix = "(",
                suffix = ")",
            )),
        )
    }

    @Test
    fun `an inserted text`() {
        val mark = TextSpan(TextRange(4, 4), "!")
        assertEquals(
            "(echo! {{a}})",
            read(EmbeddedCode.of(
                TextRange(0, 10),
                listOf(mark),
                prefix = "(",
                suffix = ")",
            )),
        )
    }

    @Test
    fun `codes one after the other, moved in the host`() {
        val code = EmbeddedCode.of(TextRange(0, 2), suffix = "; ") + EmbeddedCode.of(TextRange(14, 18))
        assertEquals("ec; } do", read(code))
        assertEquals("ho; done", read(code.shiftRight(2)))
    }

    @Test
    fun `replaced ranges at the start, side by side and at the end`() {
        val a = TextSpan(TextRange(5, 10), "x")
        val b = TextSpan(TextRange(10, 15), "y")
        assertEquals(
            "echo xy done",
            read(EmbeddedCode.of(
                TextRange(0, 20),
                listOf(a, b),
            )),
        )
        assertEquals(
            "(xy done)",
            read(EmbeddedCode.of(
                TextRange(5, 20),
                listOf(a, b),
                prefix = "(",
                suffix = ")",
            )),
        )
        assertEquals(
            "(echo xy)",
            read(EmbeddedCode.of(
                TextRange(0, 15),
                listOf(a, b),
                prefix = "(",
                suffix = ")",
            )),
        )
    }

    /** What the language reads. */
    private fun read(code: EmbeddedCode): String {
        return code
            .pieces
            .joinToString(
                "",
            ) { it.prefix + it.range.substring(host) + it.suffix }
    }
}

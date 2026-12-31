package me.kevinlot.lite.proto

import me.kevinlot.lite.core.assertRestartsAtState0
import me.kevinlot.lite.proto.lexer.PbLexer
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class PbLexerTest : PbTestCase() {
    @Test
    fun `lexing restarts at any token`() {
        assertRestartsAtState0(
            "syntax = \"proto3\";\n/* a\n b */ message M { int32 a = 0x1F; } // end\n",
        ) { PbLexer() }
    }

    @Test
    fun `numbers and names`() {
        assertEquals(
            "NUMBER:0xFF NUMBER:017 NUMBER:1.5e-3 NUMBER:.5 NUMBER:2. ID:e NUMBER:1 ID:f ID:_a1",
            tokens("0xFF 017 1.5e-3 .5 2.e 1f _a1"),
        )
    }

    @Test
    fun `texts and comments that are not closed`() {
        assertEquals("STRING:\"a\\ ID:b", tokens("\"a\\\nb"))
        assertEquals(
            "STRING:'a\\'b' ID:c",
            tokens("'a\\'b' c"),
        )
        assertEquals(
            "ID:a BLOCK_COMMENT:/* b",
            tokens("a /* b"),
        )
    }

    private fun tokens(text: String): String {
        return assertRestartsAtState0(text) { PbLexer() }
            .filter { it.text.isNotBlank() }
            .joinToString(" ") { "${it.type}:${it.text}" }
    }
}

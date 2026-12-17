package me.kevinlot.lite.typescript

import me.kevinlot.lite.typescript.lexer.TsLexer
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** File types and the lexer. */
@RunWith(JUnit4::class)
class TsLexerTest : TsTestCase() {
    @Test
    fun `lexer backslash at end of input`() {
        val lexer = TsLexer()
        lexer.start("a\\")
        while (lexer.tokenType != null) lexer.advance()
        assertEquals(2, lexer.tokenEnd)
    }
}

package me.kevinlot.lite.typescript

import me.kevinlot.lite.typescript.lexer.TsLexer

/** File types and the lexer. */
class TsLexerTest : TsTestCase() {
    fun `test lexer backslash at end of input`() {
        val lexer = TsLexer()
        lexer.start("a\\")
        while (lexer.tokenType != null) lexer.advance()
        assertEquals(2, lexer.tokenEnd)
    }
}

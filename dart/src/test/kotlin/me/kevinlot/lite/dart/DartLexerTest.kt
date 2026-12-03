package me.kevinlot.lite.dart

/** File types and the lexer. */
class DartLexerTest : DartTestCase() {
    fun `test lexer colors`() {
        myFixture.configureByText("a.dart", "/// doc\nclass A { final x = 'a \$b'; } // end")
        val highlighter = DartSyntaxHighlighter()
        val lexer = highlighter.highlightingLexer.apply { start(myFixture.file.text) }
        val colors = generateSequence { lexer.tokenType?.also { lexer.advance() } }
            .flatMap { highlighter.getTokenHighlights(it).asSequence() }
            .toSet()
        assertTrue(
            colors.containsAll(
                listOf(DartColors.DOC_COMMENT, DartColors.KEYWORD, DartColors.STRING, DartColors.LINE_COMMENT, DartColors.BRACES),
            ),
        )
    }
}

package me.kevinlot.lite.dart

import me.kevinlot.lite.core.LexedToken
import me.kevinlot.lite.core.assertRestartsAtState0
import me.kevinlot.lite.core.lex
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** File types and the lexer. */
@RunWith(JUnit4::class)
class DartLexerTest : DartTestCase() {
    @Test
    fun `comments nest`() {
        assertEquals(
            "LINE_COMMENT<#!/usr/bin/env dart> LINE_COMMENT<// a> DOC_COMMENT</// b> BLOCK_COMMENT</* c /* d */ e "
            + "*/> "
            + "DOC_COMMENT</** f */> BLOCK_COMMENT</**/> IDENT<g> BLOCK_COMMENT</* h>",
            read("#!/usr/bin/env dart\n// a\n/// b\n/* c /* d */ e */ /** f */ /**/ g /* h"),
        )
    }

    @Test
    fun `lexer colors`() {
        myFixture.configureByText(
            "a.dart",
            "/// doc\nclass A { final x = 'a \$b'; } // end",
        )
        val highlighter = DartSyntaxHighlighter()
        val lexer = highlighter
            .highlightingLexer
            .apply { start(myFixture.file.text) }
        val colors = generateSequence { lexer.tokenType?.also { lexer.advance() } }
            .flatMap { highlighter.getTokenHighlights(it).asSequence() }
            .toSet()
        assertTrue(
            colors.containsAll(listOf(
                DartColors.DOC_COMMENT,
                DartColors.KEYWORD,
                DartColors.STRING,
                DartColors.LINE_COMMENT,
                DartColors.BRACES,
            )),
        )
    }

    /** The editor starts again from the nearest token whose state is 0: the tokens must come out the same. */
    @Test
    fun `lexing restarts at any state 0 token`() {
        val text = (
            "var a = 'x \${ {'b': \"\$c \${d}\"} } y' + r'\$e';\nvar f = \"\"\"g\n\$h \"\"\";\nvar i = "
            + "'''\${j}''';\n"
        )
        val tokens = assertRestartsAtState0(text) { DartLexer() }
        assertTrue(tokens.count { it.state == 0 } > 10)
    }

    @Test
    fun `numbers`() {
        assertEquals(
            "NUMBER<1> NUMBER<1_000> NUMBER<0xFF> NUMBER<1.5> NUMBER<.5> NUMBER<1e-3> NUMBER<3> . IDENT<abs>",
            read("1 1_000 0xFF 1.5 .5 1e-3 3.abs"),
        )
    }

    /** The parser joins the `>` tokens: the lexer does not know if they close type arguments. */
    @Test
    fun `operators`() {
        assertEquals(
            "IDENT<a> ?.. IDENT<b> ?. IDENT<c> ?? IDENT<d> ??= IDENT<e> > > = IDENT<f> => ...? IDENT<g> ~/ IDENT<h>",
            read("a?..b?.c ?? d ??= e >>= f => ...?g ~/ h"),
        )
    }

    @Test
    fun `soft keywords are names`() {
        assertEquals(
            "IDENT<get> IDENT<async> IDENT<late> class IDENT<type>",
            read("get async late class type"),
        )
    }

    @Test
    fun `strings`() {
        assertEquals(
            "STRING_BEGIN<'> STRING_TEXT<a\\' > $ IDENT<b> $ this STRING_TEXT<-e > $ { IDENT<c> } STRING_END<'> "
            + "RAW_STRING<r'\$d\\'> "
            + "STRING_BEGIN<\"\"\"> STRING_TEXT<e\n\"f> STRING_END<\"\"\">",
            read("'a\\' \$b\$this-e \${c}' r'\$d\\' \"\"\"e\n\"f\"\"\""),
        )
    }

    private fun read(text: String): String {
        return lex(DartLexer(), text)
            .filter { it.text.isNotBlank() }
            .joinToString(" ", transform = ::show)
    }

    private fun show(token: LexedToken): String {
        val name = token
            .type
            .toString()
        return if (name == token.text) name else "$name<${token.text}>"
    }
}

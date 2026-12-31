package me.kevinlot.lite.kotlin

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.LexedToken
import me.kevinlot.lite.core.assertRestartsAtState0
import me.kevinlot.lite.core.lex
import me.kevinlot.lite.kotlin.lexer.KtLexer
import me.kevinlot.lite.kotlin.lexer.KtTokens
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class KtLexerTest : BasePlatformTestCase() {
    @Test
    fun `characters`() {
        assertEquals(
            "CHARACTER<'a'> CHARACTER<'\\''> CHARACTER<'\\u0041'> CHARACTER<'> IDENT<b>",
            read("'a' '\\'' '\\u0041' '\nb"),
        )
    }

    @Test
    fun `comments nest`() {
        assertEquals(
            "SHEBANG<#!/usr/bin/env kotlin> LINE_COMMENT<// a> BLOCK_COMMENT</* a /* b */ c */> DOC_COMMENT</** d "
            + "*/> "
            + "BLOCK_COMMENT</**/> IDENT<e> BLOCK_COMMENT</* f>",
            read("#!/usr/bin/env kotlin\n// a\n/* a /* b */ c */ /** d */ /**/ e /* f"),
        )
    }

    /** The editor starts again from the nearest token whose state is 0: the tokens must come out the same. */
    @Test
    fun `lexing restarts at any state 0 token`() {
        val text = "val a = \"x \${ b { \"\$c \${d}\" } } y\" + e\nval f = \"\"\"g\n\$h \"\"\"\nval i = $$\"\$j $\$k\"\n"
        val tokens = assertRestartsAtState0(text) { KtLexer() }
        assertTrue(tokens.count { it.state == 0 } > 10)
    }

    @Test
    fun `names between backticks`() {
        assertEquals(
            "IDENT<`a b`> . IDENT<`fun`> BAD_CHARACTER<`> IDENT<c>",
            read("`a b`.`fun` `c\n"),
        )
    }

    @Test
    fun `negated words`() {
        assertEquals(
            "IDENT<a> !in IDENT<b> !is IDENT<c> ! IDENT<inner> ! IDENT<island> !== IDENT<d> != IDENT<e>",
            read("a !in b !is c !inner !island !== d != e"),
        )
    }

    @Test
    fun `numbers`() {
        assertEquals(
            "INTEGER<1> INTEGER<1_000L> INTEGER<0xFFu> INTEGER<0b11> INTEGER<7uL> FLOAT<1.5> FLOAT<.5> FLOAT<1e-3> "
            + "FLOAT<2f> "
            + "INTEGER<1> .. INTEGER<5> INTEGER<3> . IDENT<dec>",
            read("1 1_000L 0xFFu 0b11 7uL 1.5 .5 1e-3 2f 1..5 3.dec"),
        )
    }

    /** `?.`, `?:` and `!!` are two tokens: the parser joins them. */
    @Test
    fun `operators`() {
        assertEquals(
            "IDENT<a> ? . IDENT<b> ? : IDENT<c> ! ! as? IDENT<D> ..< IDENT<e> :: IDENT<f> -> as IDENT<g> && IDENT<h>",
            read("a?.b ?: c!! as? D ..< e::f -> as g && h"),
        )
    }

    /** `$$"…"` has its code after two dollars. */
    @Test
    fun `strings after dollars`() {
        assertEquals(
            "STRING_BEGIN<$$\"> STRING_TEXT<\$a > $<$$> IDENT<b> STRING_TEXT< $> $<$$> { IDENT<c> } STRING_END<\"> "
            + "BAD_CHARACTER<$$> "
            + "IDENT<d>",
            read("$$\"\$a $\$b $$\${c}\" $\$d"),
        )
    }

    @Test
    fun `strings on many lines`() {
        assertEquals(
            "STRING_BEGIN<\"\"\"> STRING_TEXT<a\\n\n\"b\" > $ IDENT<c> STRING_TEXT<\"> STRING_END<\"\"\"> IDENT<d>",
            read("\"\"\"a\\n\n\"b\" \$c\"\"\"\" d"),
        )
    }

    @Test
    fun `strings with code`() {
        assertEquals(
            "STRING_BEGIN<\"> STRING_TEXT<a > ESCAPE<\\n> ESCAPE<\\u0041> ESCAPE<\\$> STRING_TEXT<b > $ this "
            + "STRING_TEXT<.> $ IDENT<`c "
            + "d`> "
            + "$ { IDENT<e> { STRING_BEGIN<\"> $ IDENT<f> STRING_END<\"> } } STRING_TEXT< $ 5> STRING_END<\">",
            read("\"a \\n\\u0041\\\$b \$this.\$`c d`\${e { \"\$f\" }} $ 5\""),
        )
        assertEquals(
            "STRING_BEGIN<\"> STRING_TEXT<a> IDENT<b>",
            read("\"a\nb"),
        )
    }

    private fun read(code: String): String {
        return lex(KtLexer(), code)
            .filter { it.type != KtTokens.WHITE_SPACE }
            .joinToString(" ", transform = ::show)
    }

    private fun show(token: LexedToken): String {
        val type = token
            .type
            .toString()
        return if (type == token.text) type else "$type<${token.text}>"
    }
}

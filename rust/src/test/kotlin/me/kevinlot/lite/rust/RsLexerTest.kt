package me.kevinlot.lite.rust

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.LexedToken
import me.kevinlot.lite.core.assertRestartsAtState0
import me.kevinlot.lite.core.lex
import me.kevinlot.lite.rust.lexer.RsLexer
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class RsLexerTest : BasePlatformTestCase() {
    @Test
    fun `comments nest`() {
        assertEquals(
            "LINE_COMMENT<#!/bin/x> LINE_COMMENT<// a> DOC_COMMENT</// b> DOC_COMMENT<//! c> LINE_COMMENT<//// d> "
            + "BLOCK_COMMENT</* e /* f */ g */> DOC_COMMENT</** h */> BLOCK_COMMENT</**/> IDENT<i> BLOCK_COMMENT</* j>",
            read("#!/bin/x\n// a\n/// b\n//! c\n//// d\n/* e /* f */ g */ /** h */ /**/ i /* j"),
        )
    }

    /** The editor starts again from the nearest token whose state is 0: the tokens must come out the same. */
    @Test
    fun `lexing restarts at any state 0 token`() {
        val text = "fn a<'b>(c: &'b str) { c.0.1; 1.5; 'd'; r#\"e\"f\"#; /* g /* h */ */ \"i\\\"j\" }\n"
        val tokens = assertRestartsAtState0(text) { RsLexer() }
        assertTrue(tokens.count { it.state == 0 } > 10)
    }

    @Test
    fun `lifetimes and characters`() {
        assertEquals(
            "LIFETIME<'a> CHARACTER<'a'> CHARACTER<'\\''> CHARACTER<'\\u{1F600}'> LIFETIME<'static> BYTE<b'x'> "
            + "CHARACTER<' '>",
            read("'a 'a' '\\'' '\\u{1F600}' 'static b'x' ' '"),
        )
    }

    /** After a dot, `0.1` is two fields of a tuple. */
    @Test
    fun `numbers`() {
        assertEquals(
            "INTEGER<1> INTEGER<0xFFu8> FLOAT<1.5> FLOAT<1e-3> FLOAT<2.> INTEGER<1> .. INTEGER<2> INTEGER<3> . "
            + "IDENT<max> "
            + "IDENT<a> . INTEGER<0> . INTEGER<1>",
            read("1 0xFFu8 1.5 1e-3 2. 1..2 3.max a.0.1"),
        )
    }

    @Test
    fun `only the first line can be a shebang`() {
        assertEquals(
            "LINE_COMMENT<#! /bin/x>",
            read("#! /bin/x"),
        )
        assertEquals("# ! [ IDENT<a> ]", read("#! [a]"))
        assertEquals(
            "IDENT<a> # ! / IDENT<b>",
            read("a\n#!/b"),
        )
    }

    @Test
    fun `strings`() {
        assertEquals(
            "STRING<\"a\\\"b\"> STRING<r#\"c\"d\"#> BYTE_STRING<b\"e\"> BYTE_STRING<br#\"f\"#> BYTE_STRING<c\"g\"> "
            + "IDENT<r#type> "
            + "STRING<\"h>",
            read("\"a\\\"b\" r#\"c\"d\"# b\"e\" br#\"f\"# c\"g\" r#type \"h"),
        )
    }

    private fun read(text: String): String {
        return lex(RsLexer(), text)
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

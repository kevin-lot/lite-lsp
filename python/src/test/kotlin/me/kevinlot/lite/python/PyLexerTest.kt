package me.kevinlot.lite.python

import com.intellij.testFramework.UsefulTestCase
import me.kevinlot.lite.core.assertRestartsAtState0
import me.kevinlot.lite.core.lex
import me.kevinlot.lite.python.lexer.PyLexer
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The tokens: strings, f-strings, docstrings, numbers, and the restart points of the editor. */
@RunWith(JUnit4::class)
class PyLexerTest : UsefulTestCase() {
    @Test
    fun `a backslash at the end of a line joins it with the next one`() {
        assertEquals(
            "IDENTIFIER WHITE_SPACE + WHITE_SPACE LINE_JOIN WHITE_SPACE IDENTIFIER",
            types("a + \\\n  b"),
        )
        assertEquals(
            "IDENTIFIER WHITE_SPACE BAD_CHARACTER WHITE_SPACE IDENTIFIER",
            types("a \\ b"),
        )
    }

    @Test
    fun `a docstring starts a file, a class or a function`() {
        assertEquals(
            listOf("'''a'''"),
            docstrings("# c\n\n'''a'''\nx = '''b'''\n'''c'''\n"),
        )
        assertEquals(
            listOf("'a'", "\"\"\"b\"\"\""),
            docstrings("class A(B[1:2]):  # c\n  'a'\n  def f(x: int = 1) -> int:\n    \"\"\"b\"\"\"\n    'c'\n"),
        )
        assertEmpty(docstrings(
            "'a'.join(b)\nif x:\n    'b'\nclass A: 'c'\n",
        ))
    }

    @Test
    fun `a keyword of a statement ends an open f-string`() {
        assertTrue(types("x = f'{a\ndef g(): pass\n").contains("DEF_KEYWORD WHITE_SPACE IDENTIFIER ( ) :"))
        assertTrue(types("x = f'a\ny").endsWith("FSTRING_BEGIN FSTRING_TEXT WHITE_SPACE IDENTIFIER"))
    }

    @Test
    fun `f-strings nest`() {
        assertEquals(
            "FSTRING_BEGIN FSTRING_TEXT FSTRING_LBRACE IDENTIFIER FSTRING_CONVERSION FSTRING_FORMAT FSTRING_TEXT "
            + "FSTRING_LBRACE "
            + "IDENTIFIER "
            + "FSTRING_RBRACE FSTRING_RBRACE FSTRING_END",
            types("f'a{b!r:>{w}}'"),
        )
        assertEquals(
            "FSTRING_BEGIN FSTRING_LBRACE IDENTIFIER [ STRING ] FSTRING_RBRACE FSTRING_END",
            types("f'{a['b']}'"),
        )
        assertEquals(
            "FSTRING_BEGIN FSTRING_LBRACE WHITE_SPACE { IDENTIFIER : FSTRING_BEGIN FSTRING_LBRACE IDENTIFIER "
            + "FSTRING_RBRACE FSTRING_END "
            + "} "
            + "FSTRING_RBRACE FSTRING_END",
            types("t'''{ {a:f'{b}'}}'''"),
        )
    }

    @Test
    fun `numbers`() {
        listOf(
            "0",
            "1_000",
            "0xFF_ff",
            "0b101",
            "0o17",
            "1.5",
            ".5",
            "1.",
            "1e10",
            "1.5E-3",
            "3j",
            "1_0.0_1e+1_0J",
        ).forEach { assertEquals(it, "NUMBER", types(it)) }
        assertEquals("NUMBER . IDENTIFIER", types("1..real"))
        assertEquals(
            "NUMBER OR_KEYWORD WHITE_SPACE IDENTIFIER",
            types("0or a"),
        )
        assertEquals(
            "NUMBER WHITE_SPACE IF_KEYWORD",
            types("1 if"),
        )
    }

    @Test
    fun `operators, the longest first`() {
        val all = (
            "!= % %= & &= ( ) * ** **= *= + += , - -= -> . / // //= /= : := ; "
            + "< << <<= <= <> = == > >= >> >>= @ @= [ ] ^ ^= ` { | |= } ~"
        )
        assertEquals(
            all.replace(" ", " WHITE_SPACE "),
            types(all),
        )
        assertEquals(
            "IDENTIFIER **= = IDENTIFIER",
            types("a**==b"),
        )
        assertEquals("IDENTIFIER . . .", types("a..."))
        assertEquals("IDENTIFIER <<", types("a<<"))
        assertEquals(
            "IDENTIFIER BAD_CHARACTER IDENTIFIER",
            types("a?b"),
        )
    }

    @Test
    fun `text of an f-string`() {
        assertEquals(
            "FSTRING_BEGIN FSTRING_TEXT FSTRING_END",
            types("f'{{a}} \\N{BULLET} \\' b'"),
        )
        assertEquals(
            "FSTRING_BEGIN FSTRING_TEXT FSTRING_LBRACE IDENTIFIER FSTRING_RBRACE FSTRING_END",
            types("rf'\\N{a}'"),
        )
        assertEquals("DOCSTRING", types("Rb'\\''"))
        assertEquals("IDENTIFIER STRING", types("xyz'a'"))
    }

    @Test
    fun `the editor restarts at state 0`() {
        assertRestartsAtState0(
            "'''Doc.'''\nimport a\nclass A:\n  'doc'\n  x = f'a{b:>{c}}' + 'd'\n"
            + "  def f(self, *a, k={1: 2}):\n    '''doc'''\n    return a \\\n      + 1.5\n",
        ) { PyLexer() }
    }

    private fun docstrings(code: String): List<String> {
        return lex(PyLexer(), code)
            .filter { it.type.toString() == "DOCSTRING" }
            .map { it.text }
    }

    private fun types(code: String): String {
        return lex(PyLexer(), code).joinToString(" ") { it.type.toString() }
    }
}

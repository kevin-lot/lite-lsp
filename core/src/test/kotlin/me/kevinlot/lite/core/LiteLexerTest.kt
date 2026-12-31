package me.kevinlot.lite.core

import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** What the hand-written lexers share, on a small language: names, numbers, `'…'`, `/* … */` and `"…"` with code. */
@RunWith(JUnit4::class)
class LiteLexerTest : BasePlatformTestCase() {
    private companion object {
        val BEGIN = IElementType("BEGIN", PlainTextLanguage.INSTANCE)
        val COMMENT = IElementType("COMMENT", PlainTextLanguage.INSTANCE)
        val DOLLAR = IElementType("DOLLAR", PlainTextLanguage.INSTANCE)
        val END = IElementType("END", PlainTextLanguage.INSTANCE)
        val ESCAPE = IElementType("ESCAPE", PlainTextLanguage.INSTANCE)
        val NAME = IElementType("NAME", PlainTextLanguage.INSTANCE)
        val NESTED = IElementType("NESTED", PlainTextLanguage.INSTANCE)
        val NUMBER = IElementType("NUMBER", PlainTextLanguage.INSTANCE)
        val STRING = IElementType("STRING", PlainTextLanguage.INSTANCE)
        val SYMBOL = IElementType("SYMBOL", PlainTextLanguage.INSTANCE)
        val TEXT = IElementType("TEXT", PlainTextLanguage.INSTANCE)
    }

    @Test
    fun `a string restarts at its start`() {
        val tokens = assertRestartsAtState0(
            "a \"b \${c \"\$d\" { } }\" e",
        ) { ToyLexer() }
        assertEquals(
            listOf("a", "\"", "e"),
            tokens.filter { it.state == 0 && it.text.isNotBlank() }.map { it.text },
        )
    }

    @Test
    fun `comments and strings that do not close`() {
        assertEquals(
            "COMMENT</*/ a */> NAME<b>",
            read("/*/ a */ b"),
        )
        assertEquals("COMMENT</* a *>", read("/* a *"))
        assertEquals(
            "STRING<'a\\'b'> STRING<'c> NAME<d>",
            read("'a\\'b' 'c\nd"),
        )
        assertEquals("STRING<'a\\>", read("'a\\"))
    }

    @Test
    fun `escapes with their own token`() {
        val escapes = ToyLexer(ESCAPE)
        assertEquals(
            "BEGIN<\"> ESCAPE<\\n> ESCAPE<\\\"> TEXT<a> ESCAPE<\\$> TEXT<b> DOLLAR<$> NAME<c> END<\">",
            read("\"\\n\\\"a\\\$b\$c\"", escapes),
        )
        assertEquals(
            "BEGIN<\"> TEXT<a> ESCAPE<\\>",
            read("\"a\\", escapes),
        )
    }

    @Test
    fun `nested comments`() {
        assertEquals(
            "NESTED</* a /* b */ c */> NAME<d> NESTED</* /* e */>",
            read(
                "/* a /* b */ c */ d /* /* e */",
                ToyLexer(nests = true),
            ),
        )
    }

    @Test
    fun `numbers`() {
        assertEquals(
            "NUMBER<1_000> NUMBER<0xFf> NUMBER<1.5> NUMBER<.5> NUMBER<1e-3> NUMBER<7L> NUMBER<1> SYMBOL<.> NAME<a> "
            + "NUMBER<1> NAME<e>",
            read("1_000 0xFf 1.5 .5 1e-3 7L 1.a 1e"),
        )
    }

    @Test
    fun `strings with code`() {
        assertEquals(
            "BEGIN<\"> TEXT<a > DOLLAR<$> NAME<b> TEXT<.c \\$ > DOLLAR<$> SYMBOL<{> NAME<d> SYMBOL<{> SYMBOL<}> "
            + "BEGIN<\"> TEXT<e> "
            + "END<\"> "
            + "SYMBOL<}> END<\"> NAME<f>",
            read("\"a \$b.c \\$ \${d { } \"e\"}\" f"),
        )
        assertEquals(
            "BEGIN<\"> TEXT<a> NAME<b>",
            read("\"a\nb"),
        )
    }

    @Test
    fun `strings with code after two dollars`() {
        assertEquals(
            "BEGIN<%\"> TEXT<\$a > DOLLAR<$$> NAME<b> TEXT< $> DOLLAR<$$> SYMBOL<{> NAME<c> SYMBOL<}> END<\">",
            read("%\"\$a $\$b $$\${c}\""),
        )
    }

    private fun read(
        code: String,
        lexer: ToyLexer = ToyLexer(),
    ): String {
        return lex(lexer, code)
            .filter { it.type != TokenType.WHITE_SPACE }
            .joinToString(" ") { "${it.type}<${it.text}>" }
    }

    private class ToyLexer(
        escape: IElementType? = null,
        private val nests: Boolean = false,
    ) : LiteInterpolationLexer(
        InterpolationTokens(BEGIN, DOLLAR, END, TEXT, escape),
    ) {
        override fun code(): IElementType? {
            val c = ch()
            when {
                skipWhile(Char::isWhitespace) -> return TokenType.WHITE_SPACE
                skipWhile(Char::isLetter) -> return NAME
                c.isDigit() || (c == '.' && ch(1).isDigit()) -> {
                    number("x", "L")
                    return NUMBER
                }
                c == '\'' -> {
                    skipString('\'')
                    return STRING
                }
                nests && matches(pos, "/*") -> {
                    skipNestedComment()
                    return NESTED
                }
                matches(pos, "/*") -> {
                    pos += 2
                    skipPast("*/")
                    return COMMENT
                }
                c == '"' -> {
                    openString(StringDelimiter("\"", multiline = false))
                    return null
                }
                matches(pos, "%\"") -> {
                    openString(StringDelimiter(
                        "%\"",
                        close = "\"",
                        dollars = 2,
                    ))
                    return null
                }
                c == '{' -> openBrace()
                c == '}' -> closeBrace()
            }
            pos++
            return SYMBOL
        }

        override fun interpolatedName(): IElementType {
            return NAME
        }
    }
}

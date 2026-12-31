package me.kevinlot.lite.core

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilderFactory
import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * What the hand-written lexers and parsers share, on a small language: names, `( )`, `,`, `#` comments and `\` line
 * joins.
 */
@RunWith(JUnit4::class)
class LiteParserTest : BasePlatformTestCase() {
    private companion object {
        val CLOSE = IElementType("CLOSE", PlainTextLanguage.INSTANCE)
        val COMMA = IElementType("COMMA", PlainTextLanguage.INSTANCE)
        val COMMENT = IElementType("COMMENT", PlainTextLanguage.INSTANCE)
        val FILE = IFileElementType("TOY_FILE", PlainTextLanguage.INSTANCE)
        val ITEM = IElementType("ITEM", PlainTextLanguage.INSTANCE)
        val JOIN = IElementType("JOIN", PlainTextLanguage.INSTANCE)
        val NAME = IElementType("NAME", PlainTextLanguage.INSTANCE)
        val OPEN = IElementType("OPEN", PlainTextLanguage.INSTANCE)
        val ROOT = IElementType("ROOT", PlainTextLanguage.INSTANCE)
        val SOFT = IElementType("SOFT", PlainTextLanguage.INSTANCE)
    }

    /** The other links stay in the last node: the tree is not deeper, and no text is lost. */
    @Test
    fun `a chain has a limit`() {
        val parser = object : ToyParser() {
            override fun file() {
                var m = mark()
                advance()
                while (eat(COMMA)) {
                    advance()
                    m = finish(m, ITEM)
                }
                m.drop()
            }
        }
        assertEquals(
            3,
            parser.read("a, a, a, a").nodes().count { it.elementType == ITEM },
        )
        val long = "a" + ", a".repeat(3_000)
        val tree = parser.read(long)
        assertEquals(
            1_000,
            tree.nodes().count { it.elementType == ITEM },
        )
        assertEquals(long, tree.text)
    }

    /** The second read has all its links, up to the limit. */
    @Test
    fun `a chain read again after a rollback keeps its links`() {
        val parser = object : ToyParser() {
            override fun file() {
                val start = mark()
                chain()
                rollback(start)
                chain()
            }

            private fun chain() {
                var m = mark()
                advance()
                while (eat(COMMA)) {
                    advance()
                    m = finish(m, ITEM)
                }
                m.drop()
            }
        }
        assertEquals(
            800,
            parser.read("a" + ", a".repeat(800)).nodes().count { it.elementType == ITEM },
        )
    }

    @Test
    fun `a lexer restarts at state 0`() {
        val tokens = assertRestartsAtState0("a (b, c) # d\ne") { ToyLexer() }
        assertEquals(
            listOf("a", "(", "b", ",", "c", ")", "# d", "e"),
            tokens.map { it.text }.filter { it.isNotBlank() },
        )
        assertEquals(
            listOf(0, 0, 1, 1, 1, 1, 0, 0),
            tokens.filter { it.text.isNotBlank() }.map { it.state },
        )
    }

    @Test
    fun `an attempt with an error gives back the soft keywords`() {
        val parser = object : ToyParser() {
            override fun file() {
                attempt {
                    soft()
                    expect(COMMA, "','")
                }
                assertTrue(atWord("of"))
                advance()
            }
        }
        assertEquals(
            listOf(NAME),
            parser.read("of").nodes().map { it.elementType },
        )
    }

    @Test
    fun `an attempt with an error leaves no node`() {
        val read = mutableListOf<Boolean>()
        val parser = object : ToyParser() {
            override fun file() {
                repeat(2) { read.add(attempt { pair() }) }
                while (!b.eof()) advance()
            }

            private fun pair() {
                leaf(ITEM)
                expect(COMMA, "','")
            }
        }
        val tree = parser.read("a, b c")
        assertEquals(listOf(true, false), read)
        assertEquals(
            listOf("a"),
            tree.nodes().filter { it.elementType == ITEM }.map { it.text },
        )
        assertEquals(emptyList<String>(), tree.errors())
    }

    @Test
    fun `an item that reads nothing is an error, not an endless loop`() {
        val parser = object : ToyParser() {
            override fun file() {
                repeated({ false }) { eat(NAME) }
            }
        }
        assertEquals(
            listOf("Unexpected ')'", "Unexpected ','"),
            parser.read(") a ,").errors(),
        )
    }

    @Test
    fun `line breaks count in the white space and in the comments, not in a joined line`() {
        assertEquals(Breaks(false, false), breaks("a b"))
        assertEquals(Breaks(true, true), breaks("a\nb"))
        assertEquals(Breaks(true, true), breaks("a # c\n b"))
        assertEquals(Breaks(false, false), breaks("a \\\n b"))
        assertEquals(Breaks(true, false), breaks("a"))
    }

    @Test
    fun `lists stop at their end`() {
        val parser = object : ToyParser() {
            override fun file() {
                expect(OPEN, "'('")
                commaSeparated(CLOSE, COMMA) { leaf(ITEM) }
                expect(CLOSE, "')'")
            }
        }
        val tree = parser.read("(a, b")
        assertEquals(
            listOf("a", "b"),
            tree.nodes().filter { it.elementType == ITEM }.map { it.text },
        )
        assertEquals(listOf("')' expected"), tree.errors())
    }

    @Test
    fun `lookahead skips the trivia`() {
        val seen = mutableListOf<Any?>()
        val parser = object : ToyParser() {
            override fun file() {
                seen.addAll(listOf(laText(1), la(2), laText(3)))
                ahead(
                    1,
                    9,
                ) { index, type -> seen.add(index to type) }
                repeat(3) { advance() }
            }
        }
        parser.read("a # c\n b \\\n (")
        assertEquals(
            listOf("b", OPEN, null, 1 to NAME, 2 to OPEN),
            seen,
        )
    }

    @Test
    fun `nesting has a limit`() {
        val parser = object : ToyParser() {
            override fun file() {
                brackets()
                while (!b.eof()) advance()
            }

            private fun brackets() {
                nested {
                    advance()
                    if (at(OPEN)) brackets()
                }
            }
        }
        assertEquals(
            listOf("too deeply nested"),
            parser.read("(".repeat(50)).errors(),
        )
    }

    @Test
    fun `nesting past the limit can keep the token for the next statement`() {
        val parser = object : ToyParser() {
            override fun file() {
                brackets()
                leaf(ITEM)
            }

            private fun brackets() {
                nestedContent { if (eat(OPEN)) brackets() }
            }
        }
        val tree = parser.read("(".repeat(10) + "a")
        assertEquals(
            listOf("too deeply nested"),
            tree.errors(),
        )
        assertEquals(
            listOf("a"),
            tree.nodes().filter { it.elementType == ITEM }.map { it.text },
        )
    }

    @Test
    fun `raw lookahead`() {
        val seen = mutableListOf<Any?>()
        val parser = object : ToyParser() {
            override fun file() {
                val open = after(here())
                val close = closing(open)
                seen.addAll(listOf(
                    open,
                    close,
                    closing(here()),
                    breaksBefore(open),
                    close?.let { breaksBefore(after(it)) },
                ))
                seen.addAll(listOf(
                    isWord(here(), "a"),
                    isWord(open, "("),
                    isIn(open, TokenSet.create(OPEN)),
                ))
                while (!b.eof()) advance()
            }
        }
        parser.read("a # c\n ((b)) \n d")
        assertEquals(
            listOf<Any?>(
                4,
                8,
                null,
                true,
                true,
                true,
                false,
                true,
            ),
            seen,
        )
    }

    @Test
    fun `soft keywords`() {
        val parser = object : ToyParser() {
            override fun file() {
                eatWord("if")
                eatWord("of")
                advance()
            }
        }
        val types = parser
            .read("of of")
            .nodes()
            .filter { it.text == "of" }
            .map { it.elementType }
        assertEquals(listOf(SOFT, NAME), types)
    }

    private fun breaks(code: String): Breaks {
        var found = Breaks(false, false)
        val parser = object : ToyParser() {
            override fun file() {
                val before = lineEndsAfter(0)
                advance()
                found = Breaks(before, onNewLine())
                if (!b.eof()) advance()
            }
        }
        parser.read(code)
        return found
    }

    private fun ASTNode.errors(): List<String> {
        return nodes().mapNotNull { (it as? PsiErrorElement)?.errorDescription }
    }

    private fun ASTNode.nodes(): List<ASTNode> {
        return getChildren(null).flatMap { listOf(it) + it.nodes() }
    }

    private abstract class ToyParser : LiteParser(
        brackets = mapOf(CLOSE to OPEN),
        comments = TokenSet.create(COMMENT, JOIN),
        lineJoin = JOIN,
        maxDepth = 10,
        name = NAME,
        softKeyword = SOFT,
    ) {
        @IgnorableReturnValue
        fun read(code: String): ASTNode {
            val definition = LiteParserDefinition(
                comments = TokenSet.create(COMMENT),
                element = { error("no element") },
                file = { error("no file") },
                fileNode = FILE,
                lexer = ::ToyLexer,
                parser = { this },
                whitespaces = TokenSet.create(TokenType.WHITE_SPACE, JOIN),
            )
            val builder = PsiBuilderFactory
                .getInstance()
                .createBuilder(definition, ToyLexer(), code)
            return parse(ROOT, builder)
        }
    }

    /** What the parser sees around the first token and the second one. */
    private data class Breaks(
        val lineEndsAfterFirst: Boolean,
        val secondOnNewLine: Boolean,
    )

    /** State 1 in brackets. */
    private class ToyLexer : LiteLexer() {
        private var depth = 0

        override fun next(): IElementType {
            if (skipWhile(Char::isWhitespace)) return TokenType.WHITE_SPACE
            if (skipWhile(Char::isLetter)) return NAME
            if (matches(pos, "\\\n")) {
                pos += 2
                return JOIN
            }
            if (ch() == '#') {
                skipLine()
                return COMMENT
            }
            val type = when (ch()) {
                '(' -> OPEN
                ')' -> CLOSE
                else -> COMMA
            }
            if (type == OPEN) depth++
            if (type == CLOSE && depth > 0) depth--
            pos++
            return type
        }

        override fun reset(initialState: Int) {
            depth = 0
        }

        override fun stateHere(): Int {
            return minOf(depth, 1)
        }
    }
}

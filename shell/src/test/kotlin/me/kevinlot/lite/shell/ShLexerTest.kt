package me.kevinlot.lite.shell

import me.kevinlot.lite.core.assertRestartsAtState0
import me.kevinlot.lite.core.lex
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** File types and the lexer. */
@RunWith(JUnit4::class)
class ShLexerTest : ShTestCase() {
    @Test
    fun `a comment ends where its command ends`() {
        assertEquals(
            "LET_KEYWORD WORD ARITHMETIC_OPERATOR COMMENT WORD",
            types("let i++ # don't\nb").replace(" LINEFEED", ""),
        )
        assertEquals(
            "WORD ASSIGN OPEN_BACKQUOTE WORD COMMENT closing ` SEPARATOR WORD",
            types("x=`a # b\\`c`; d"),
        )
    }

    @Test
    fun `a keyword is one only where a command starts`() {
        assertEquals(
            "IF_KEYWORD WORD WORD WORD SEPARATOR THEN_KEYWORD WORD WORD SEPARATOR FI_KEYWORD",
            types("if a if then; then b done; fi"),
        )
        assertEquals(
            "FOR_KEYWORD WORD IN_KEYWORD WORD WORD SEPARATOR DO_KEYWORD WORD WORD SEPARATOR DONE_KEYWORD",
            types("for in in in do; do a in; done"),
        )
    }

    @Test
    fun `a parenthesis of a case pattern does not close the substitution`() {
        val all = types("$(case x in a) b;; (c) d;; esac) e")
        assertEquals(
            "$ ( CASE_KEYWORD WORD IN_KEYWORD WORD ) WORD CASE_END ( WORD ) WORD CASE_END ESAC_KEYWORD ) WORD",
            all,
        )
        assertEquals(
            "( CASE_KEYWORD WORD IN_KEYWORD WORD ) WORD ) WORD",
            types("(case x in a) b) c"),
        )
    }

    @Test
    fun `a quoted marker makes a literal heredoc`() {
        val all = types("a <<A <<-'B c' | d\n\$x\nA\n\ty\n\tB c\ne")
        val markers = (
            "WORD HEREDOC_MARKER_TAG HEREDOC_MARKER_START HEREDOC_MARKER_TAG HEREDOC_MARKER_START CONNECTOR WORD "
            + "LINEFEED"
        )
        assertEquals(
            "$markers HEREDOC_CONTENT HEREDOC_MARKER_END LINEFEED HEREDOC_RAW HEREDOC_MARKER_END LINEFEED WORD",
            all,
        )
    }

    @Test
    fun `arithmetic or two subshells`() {
        assertEquals(
            "(( WORD ASSIGN ( NUMBER ARITHMETIC_OPERATOR WORD ) ))",
            types("((a = (1 + b)))"),
        )
        assertEquals(
            "( ( WORD ) CONNECTOR ( WORD ) )",
            types("((a) || (b))"),
        )
        assertEquals(
            "$ (( WORD REDIRECT NUMBER ))",
            types("$((a<1))"),
        )
        assertEquals(
            "$ ( ( WORD ) SEPARATOR WORD )",
            types("$((a); b)"),
        )
    }

    @Test
    fun `brackets and quotes that are not closed end with the file`() {
        val words = listOf(
            "\"a",
            "'a",
            "`a",
            "\${a",
            "\${a[",
            "$(a",
            "$[a",
            "$",
            "a=(b",
            "a@(b",
            "a\\",
        )
        val commands = listOf(
            "((a",
            "[[ a",
            "[[ a =~ (b",
            "a <<E\nb",
            "case a in b",
            "let \"a",
            "<<",
            "<<''\na\n\nb",
        )
        (words + commands).forEach { code ->
            val tokens = lex(ShLexer(), code)
            assertEquals(
                code,
                tokens.joinToString("") { it.text },
            )
            assertTrue(code, tokens.none { it.text.isEmpty() })
        }
    }

    @Test
    fun `expansions`() {
        assertEquals(
            "$ { WORD PARAM_SEPARATOR WORD }",
            types("\${a%/*}"),
        )
        assertEquals(
            "$ { WORD PARAM_SEPARATOR WORD PARAM_SEPARATOR WORD }",
            types("\${a//b/c}"),
        )
        assertEquals(
            "$ { PARAM_SEPARATOR WORD [ WORD ] }",
            types("\${#a[@]}"),
        )
        assertEquals(
            "$ { WORD PARAM_SEPARATOR NUMBER PARAM_SEPARATOR NUMBER }",
            types("\${a:0:3}"),
        )
        assertEquals(
            "OPEN_QUOTE $ { WORD PARAM_SEPARATOR WORD } closing \"",
            types("\"\${a:-it's}\""),
        )
        assertEquals(
            "OPEN_QUOTE $ { WORD PARAM_SEPARATOR $ { WORD PARAM_SEPARATOR WORD } } closing \" RAW_STRING",
            types("\"\${a:-\${b:-it's}}\" 'x'"),
        )
        assertEquals("VAR WORD VAR $", types("\$a/b \$1 $"))
    }

    @Test
    fun `lexing restarts at any state 0 token`() {
        val text = "cat <<EOF >out\nhello \$who\nEOF\necho \"a \$b\" \$(( c + 1 )) <<-'X'\n\tbody\n\tX\n"
        val all = assertRestartsAtState0(text) { ShLexer() }
        assertTrue(all.any { it.type.toString() == "HEREDOC_CONTENT" })
        val blocks = (
            "A=1 B=(c d) e; for f in g; do case h in i) j;; esac; done\nk() { let l=1; [[ m =~ (n) ]] && o >p; }\n"
            + "time { q; }\n"
        )
        assertTrue(assertRestartsAtState0(blocks) { ShLexer() }.count { it.state == 0 } > 8)
    }

    @Test
    fun `words`() {
        assertEquals(
            "WORD WORD WORD NUMBER WORD",
            types("a[0-9]* ~/b {c,d} 42 4.2"),
        )
        assertEquals("WORD WORD", types("a*(b|c)"))
        assertEquals(
            "WORD ASSIGN WORD WORD ASSIGN NUMBER",
            types("--a=b c+=1"),
        )
        assertEquals("WORD COMMENT", types("a#b #c"))
        assertEquals(
            "WORD [ WORD ARITHMETIC_OPERATOR NUMBER ] ASSIGN WORD",
            types("a[i+1]=b"),
        )
    }

    private fun types(code: String): String {
        return lex(ShLexer(), code)
            .filter { it.text.isNotBlank() || it.text == "\n" }
            .joinToString(" ") { it.type.toString() }
    }
}

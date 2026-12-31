package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class JFlexTest : FmtTestCase() {
    private val quotes = (
        "%%\n%state STRING\nQUOTE = \\\"\n%%\n"
        + "<YYINITIAL> . { char c = yycharat(0); if (c == '\"') yybegin(STRING); if (c == '\\'' || c == '\\\\') "
        + "return T.BAD; }\n"
        + "<STRING> {QUOTE} { yybegin(YYINITIAL); }\n"
    )

    private val classes = (
        "%%\nLETTER = [a-z]\nID = [{LETTER}_] [{LETTER}\\{DIGIT}{OTHER}0-9]*\nSPACED = { LETTER }+\n"
        + "JAVA = [[:jletter:]--[_$]] {LETTER}\n%%\n"
        + "{ ID } { return T.ID; }\n"
    )

    @Test
    fun `char literals are strings`() {
        tokens("L.flex", quotes).let {
            assertToken(it, Cat.STRING, "'\"'")
            assertToken(it, Cat.STRING, "'\\''")
            assertToken(it, Cat.STRING, "'\\\\'")
            assertToken(it, Cat.KEYWORD, "return")
            assertToken(it, Cat.VARIABLE, "{QUOTE}")
        }
    }

    @Test
    fun `macro after char literals`() {
        check(TestFile(
            "L.flex",
            mark(quotes, "|QUOTE =", "{^QUOTE}"),
        ))
    }

    @Test
    fun `macro inside a character class`() {
        check(TestFile(
            "L.flex",
            mark(
                classes,
                "|LETTER =",
                "ID = [{^LETTER}_]",
            ),
        ))
    }

    @Test
    fun `macro use with spaces`() {
        check(TestFile(
            "L.flex",
            mark(
                classes,
                "|LETTER =",
                "SPACED = { ^LETTER }",
            ),
        ))
    }

    @Test
    fun `macro use with spaces in a rule`() {
        check(TestFile(
            "L.flex",
            mark(classes, "|ID =", "{ ^ID } {"),
        ))
    }

    @Test
    fun `macro use with spaces is colored`() {
        tokens("L.flex", classes).let {
            assertToken(it, Cat.VARIABLE, "{ LETTER }")
            assertToken(it, Cat.VARIABLE, "{ ID }")
            assertToken(it, Cat.KEYWORD, "return")
        }
    }

    @Test
    fun `name in a char literal is not a state`() {
        val text = "%%\n%state A\n%%\n. { if (c == 'A') yybegin(A); }\n"
        val file = myFixture.configureByText("L.flex", text)
        assertEquals(
            listOf(text.lastIndexOf("A")),
            Fmt.links(file).refs.map { it.range.startOffset },
        )
    }

    @Test
    fun `nested character class is one token`() {
        tokens("L.flex", classes).let {
            assertToken(it, Cat.STRING, "[[:jletter:]--[_$]]")
            assertToken(it, Cat.VARIABLE, "{LETTER}")
        }
    }

    @Test
    fun `only macros are names inside a character class`() {
        val file = myFixture.configureByText("L.flex", classes)
        val inClass = classes.indexOf("[{LETTER}\\{")..classes.indexOf("0-9]")
        assertEquals(
            1,
            Fmt.links(file).refs.count { it.range.startOffset in inClass },
        )
    }

    @Test
    fun `rename macro used inside a character class`() {
        myFixture.checkRename(
            "LETTER",
            "ALPHA",
            TestFile(
                "L.flex",
                "%%\n<caret>LETTER = [a-z]\nID = [{<ref>LETTER}_]+ { <ref>LETTER }\n%%\n",
            ),
        )
    }

    @Test
    fun `second macro inside a character class`() {
        check(TestFile(
            "L.flex",
            mark(classes, "|LETTER =", "[{^LETTER}\\{"),
        ))
    }

    @Test
    fun `state after a char literal holding a quote`() {
        check(TestFile(
            "L.flex",
            mark(
                quotes,
                "%state |STRING",
                "yybegin(^STRING); if",
            ),
        ))
    }
}

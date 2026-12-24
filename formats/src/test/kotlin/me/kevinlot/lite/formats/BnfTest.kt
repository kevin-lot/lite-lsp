package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class BnfTest : FmtTestCase() {
    private val grammar = """
        {
          parserClass="a.b.Parser"
          extends(".*Expr")="Expr"
          tokens = [
            LBRACE = '{'
            RBRACE = '}'
            CLASS = "class"
            ID = "regexp:\w+"
            // NOTE = 'x'
          ]
        }
        File ::= Item*
        private Item ::= Class | <<list Expr>> { recoverWhile="Item_recover" }
        Class ::= 'class' ID '{' Expr? RBRACE { pin = 1 elementType = Class }
        private Item_recover ::= !('class' | '}')
        meta list ::= <<p>> (',' <<p>>)*
        Expr ::= ID
        // Expr ::= nothing
        """
        .trimIndent()

    @Test
    fun `a closing bracket inside a token value does not end the block`() {
        val file = myFixture.configureByText("G.bnf", "{ tokens = [ RBRACK = ']' COMMA = ',' ] }\nA ::= COMMA\n")
        assertEquals(1, Fmt.links(file).declared(LinkKey("token:COMMA")).size)
    }

    @Test
    fun `attribute keys, comments and regexps name nothing`() {
        val file = myFixture.configureByText("G.bnf", grammar)
        val links = Fmt.links(file)
        val refs = links
            .refs
            .map { grammar.substring(it.range.startOffset, it.range.endOffset) }
        assertFalse(refs.toString(), "pin" in refs || "nothing" in refs || "p" in refs)
        assertEquals(1, links.declared(LinkKey("rule:Expr")).size)
        assertTrue(links.declared(LinkKey("token:NOTE")).isEmpty())
        assertTrue(links.declared(LinkKey("value:regexp:\\w+")).isEmpty())
    }

    @Test
    fun `bare rule in an attribute value`() = check(TestFile("G.bnf", mark(grammar, "|Class ::=", "elementType = ^Class")))

    @Test
    fun `colors`() {
        tokens("G.bnf", grammar).let {
            assertToken(it, Cat.KEYWORD, "private")
            assertToken(it, Cat.KEYWORD, "meta")
            assertToken(it, Cat.DECL, "Item")
            assertToken(it, Cat.OPERATOR, "::=")
            assertToken(it, Cat.KEY, "recoverWhile")
            assertToken(it, Cat.KEY, "LBRACE")
            assertToken(it, Cat.KEY, "extends")
            assertToken(it, Cat.STRING, "'{'")
            assertToken(it, Cat.META, "<<")
            assertToken(it, Cat.NUMBER, "1")
            assertToken(it, Cat.COMMENT, "// Expr ::= nothing")
        }
    }

    @Test
    fun `keyword text in double quotes`() = check(TestFile("G.bnf", mark(grammar, "CLASS = \"|class\"", "Class ::= '^class'")))

    @Test
    fun `meta rule argument`() = check(TestFile("G.bnf", mark(grammar, "|Expr ::= ID", "<<list ^Expr>>")))

    @Test
    fun `meta rule call`() = check(TestFile("G.bnf", mark(grammar, "meta |list ::=", "<<^list Expr>>")))

    @Test
    fun `private rule`() = check(TestFile("G.bnf", mark(grammar, "private |Item ::=", "File ::= ^Item*")))

    @Test
    fun `quoted rule in a pattern attribute`() = check(TestFile("G.bnf", mark(grammar, "|Expr ::= ID", "=\"^Expr\"")))

    @Test
    fun `quoted rule in an attribute`() {
        check(TestFile("G.bnf", mark(grammar, "private |Item_recover ::=", "recoverWhile=\"^Item_recover\"")))
    }

    @Test
    fun `rename a rule`() {
        myFixture.configureByText("G.bnf", "Fi<caret>le ::= Item\nItem ::= x { recoverWhile = \"File\" }\nOther ::= File\n")
        myFixture.renameElementAtCaret("Root")
        myFixture.checkResult("Root ::= Item\nItem ::= x { recoverWhile = \"Root\" }\nOther ::= Root\n")
    }

    @Test
    fun `rename a token`() {
        myFixture.configureByText("G.bnf", "{ tokens = [ SE<caret>MI = ';' ] }\nA ::= x SEMI ';'\n")
        myFixture.renameElementAtCaret("SEMICOLON")
        myFixture.checkResult("{ tokens = [ SEMICOLON = ';' ] }\nA ::= x SEMICOLON ';'\n")
    }

    @Test
    fun `rule use goes to its definition`() = check(TestFile("G.bnf", mark(grammar, "|Class ::=", "Item ::= ^Class |")))

    @Test
    fun `the imported grammars of this repository are read`() {
        val text = java
            .io
            .File("../protobuf/src/main/grammars/Proto.bnf")
            .readText()
        val file = myFixture.configureByText("Proto.bnf", text)
        val links = Fmt.links(file)
        assertTrue(links.decls.count { it.key.kind == "rule" } > 50)
        assertTrue(links.decls.count { it.key.kind == "token" } > 10)
        assertTrue(links.refs.size > 200)
    }

    @Test
    fun `token name goes to the tokens block`() = check(TestFile("G.bnf", mark(grammar, "|RBRACE = '}'", "Expr? ^RBRACE")))

    @Test
    fun `token text goes to the token that spells it`() = check(TestFile("G.bnf", mark(grammar, "LBRACE = '|{'", "ID '^{' Expr?")))
}

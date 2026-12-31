package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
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
        val file = myFixture.configureByText(
            "G.bnf",
            "{ tokens = [ RBRACK = ']' COMMA = ',' ] }\nA ::= COMMA\n",
        )
        assertEquals(
            1,
            Fmt.links(file).declared(LinkKey("token:COMMA")).size,
        )
    }

    @Test
    fun `a full grammar is read`() {
        val text = """
            {
              parserClass = "a.CalcParser"
              tokens = [ PLUS = '+' NUMBER = 'regexp:\\d+' LP = '(' RP = ')' ]
              extends(".*_expr") = expr
            }
            file ::= statement*
            private statement ::= expr ';' { pin = 1 recoverWhile = not_end }
            private not_end ::= !';'
            expr ::= add_expr | paren_expr | literal_expr
            add_expr ::= expr PLUS expr
            paren_expr ::= LP <<list expr>> RP
            meta list ::= <<item>> (',' <<item>>)*
            literal_expr ::= NUMBER
        """.trimIndent()
        val links = Fmt.links(myFixture.configureByText("Calc.bnf", text))
        assertEquals(
            8,
            links.decls.count { it.key.kind == "rule" },
        )
        assertEquals(
            4,
            links.decls.count { it.key.kind == "token" },
        )
        assertTrue(
            "${links.refs.size}",
            links.refs.size > 12,
        )
    }

    @Test
    fun `attribute keys, comments and regexps name nothing`() {
        val file = myFixture.configureByText("G.bnf", grammar)
        val links = Fmt.links(file)
        val refs = links
            .refs
            .map { grammar.substring(it.range.startOffset, it.range.endOffset) }
        assertFalse(
            refs.toString(),
            "pin" in refs || "nothing" in refs || "p" in refs,
        )
        assertEquals(
            1,
            links.declared(LinkKey("rule:Expr")).size,
        )
        assertTrue(links.declared(LinkKey("token:NOTE")).isEmpty())
        assertTrue(links.declared(LinkKey("value:regexp:\\w+")).isEmpty())
    }

    @Test
    fun `bare rule in an attribute value`() {
        check(TestFile(
            "G.bnf",
            mark(
                grammar,
                "|Class ::=",
                "elementType = ^Class",
            ),
        ))
    }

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
    fun `keyword text in double quotes`() {
        check(TestFile(
            "G.bnf",
            mark(
                grammar,
                "CLASS = \"|class\"",
                "Class ::= '^class'",
            ),
        ))
    }

    @Test
    fun `meta rule argument`() {
        check(TestFile(
            "G.bnf",
            mark(
                grammar,
                "|Expr ::= ID",
                "<<list ^Expr>>",
            ),
        ))
    }

    @Test
    fun `meta rule call`() {
        check(TestFile(
            "G.bnf",
            mark(
                grammar,
                "meta |list ::=",
                "<<^list Expr>>",
            ),
        ))
    }

    @Test
    fun `private rule`() {
        check(TestFile(
            "G.bnf",
            mark(
                grammar,
                "private |Item ::=",
                "File ::= ^Item*",
            ),
        ))
    }

    @Test
    fun `quoted rule in a pattern attribute`() {
        check(TestFile(
            "G.bnf",
            mark(grammar, "|Expr ::= ID", "=\"^Expr\""),
        ))
    }

    @Test
    fun `quoted rule in an attribute`() {
        check(TestFile(
            "G.bnf",
            mark(
                grammar,
                "private |Item_recover ::=",
                "recoverWhile=\"^Item_recover\"",
            ),
        ))
    }

    @Test
    fun `rename a rule`() {
        myFixture.checkRename(
            "File",
            "Root",
            TestFile(
                "G.bnf",
                "<caret>File ::= Item\nItem ::= x { recoverWhile = \"<ref>File\" }\nOther ::= <ref>File\n",
            ),
        )
    }

    @Test
    fun `rename a token`() {
        myFixture.checkRename(
            "SEMI",
            "SEMICOLON",
            TestFile(
                "G.bnf",
                "{ tokens = [ <caret>SEMI = ';' ] }\nA ::= x <ref>SEMI ';'\n",
            ),
        )
    }

    @Test
    fun `rule use goes to its definition`() {
        check(TestFile(
            "G.bnf",
            mark(
                grammar,
                "|Class ::=",
                "Item ::= ^Class |",
            ),
        ))
    }

    @Test
    fun `token name goes to the tokens block`() {
        check(TestFile(
            "G.bnf",
            mark(
                grammar,
                "|RBRACE = '}'",
                "Expr? ^RBRACE",
            ),
        ))
    }

    @Test
    fun `token text goes to the token that spells it`() {
        check(TestFile(
            "G.bnf",
            mark(
                grammar,
                "LBRACE = '|{'",
                "ID '^{' Expr?",
            ),
        ))
    }
}

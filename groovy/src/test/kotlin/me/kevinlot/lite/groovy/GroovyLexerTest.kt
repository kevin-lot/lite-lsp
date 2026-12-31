package me.kevinlot.lite.groovy

import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.assertRestartsAtState0
import me.kevinlot.lite.core.lex
import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** File types and the lexer. */
@RunWith(JUnit4::class)
class GroovyLexerTest : GroovyTestCase() {
    /** `/**/` is a doc comment, as in the official plugin. */
    @Test
    fun `comments and shebang`() {
        assertEquals(
            "SHEBANG<#!/usr/bin/env groovy> LINE_COMMENT<// line> BLOCK_COMMENT</* block */> DOC_COMMENT</** doc "
            + "*/> DOC_COMMENT</**/> "
            + "IDENT<x>",
            lex("#!/usr/bin/env groovy\n// line\n/* block */ /** doc */ /**/ x"),
        )
    }

    @Test
    fun `division after a value`() {
        assertEquals(
            "IDENT<a> / IDENT<b> / IDENT<c> IDENT<f> ( IDENT<x> ) / NUMBER<2> IDENT<l> [ NUMBER<0> ] / NUMBER<2> "
            + "NUMBER<4> / NUMBER<2> "
            + "/ NUMBER<1> IDENT<x> /= NUMBER<2>",
            lex("a / b / c\nf(x) / 2\nl[0] / 2\n4 / 2 / 1\nx /= 2"),
        )
    }

    @Test
    fun `file types`() {
        val types = FileTypeManager.getInstance()
        listOf(
            "A.groovy",
            "a.gvy",
            "build.gradle",
            "Jenkinsfile",
        ).forEach {
            assertEquals(
                it,
                GroovyFileType,
                types.getFileTypeByFileName(it),
            )
        }
        listOf("build.gradle.kts", "Jenkinsfile.yaml")
            .forEach { assertNotSame(
                it,
                GroovyFileType,
                types.getFileTypeByFileName(it),
            ) }
    }

    @Test
    fun `gstring interpolation`() {
        assertEquals(
            "GSTRING_BEGIN<\"> GSTRING_TEXT<Hi > \$ IDENT<name> GSTRING_TEXT<, > \$ IDENT<a> . IDENT<b> "
            + "GSTRING_TEXT<. > \$ { IDENT<x> "
            + "+ NUMBER<1> } GSTRING_END<\">",
            lex("\"Hi \$name, \$a.b. \${x + 1}\""),
        )
    }

    @Test
    fun `gstring nesting`() {
        assertEquals(
            "GSTRING_BEGIN<\"> \$ { IDENT<m> . IDENT<collect> { GSTRING_BEGIN<\"> GSTRING_TEXT<<> \$ { IDENT<it> } "
            + "GSTRING_TEXT<>> "
            + "GSTRING_END<\"> } . IDENT<join> ( STRING<','> ) } GSTRING_END<\">",
            lex("\"\${m.collect { \"<\${it}>\" }.join(',')}\""),
        )
    }

    @Test
    fun `highlighting of an edited string`() {
        myFixture.configureByText(
            "a.groovy",
            "def a = \"x <caret>\"\ndef b = a / 2\n",
        )
        myFixture.type("\${a")
        myFixture.type("}")
        myFixture.doHighlighting()
        val highlighter = myFixture.editor.highlighter
        val edited = generateSequence(
            highlighter.createIterator(0),
        ) {
                it.advance()
                it.takeIf { !it.atEnd() }
            }
            .map { it.tokenType }
            .toList()
        assertEquals(
            tokens(myFixture.editor.document.text).map { it.type },
            edited,
        )
    }

    /** The lexer keeps a keyword after a dot; the parser reads it as a member name. */
    @Test
    fun `keyword after a dot is a name`() {
        val file = parses("a.groovy", "a.class.default?.in")
        assertEquals(
            listOf("class", "default", "in"),
            PsiTreeUtil.findChildrenOfType(file, GroovyMember::class.java).mapNotNull { it.name }.sorted(),
        )
    }

    /** As in the official plugin, a keyword ends the path of `$a.b`: `.class` is text, `$in` the keyword. */
    @Test
    fun `keywords inside a string path end it`() {
        assertEquals(
            "GSTRING_BEGIN<\"\"\"> \$ this GSTRING_TEXT<.class > \$ in GSTRING_END<\"\"\">",
            lex("\"\"\"\$this.class \$in\"\"\""),
        )
    }

    /** The editor re-lexes from the nearest token whose state is 0: the tokens must come out the same. */
    @Test
    fun `lexing restarts at any state 0 token`() {
        val text = (
            "def re = /a+/\nprintln \"x \${ [1, 2].collect { \"\$it/\${it / 2}\" } } y\" + a / b\nfoo.class\n"
            + "\"\"\"m\n\$a.b\n\"\"\"\nq = \$/x \$y/\$\n"
        )
        val all = assertRestartsAtState0(text) { GroovyLexer() }
        assertTrue(all.any { it.type == GroovyTokens.GSTRING_TEXT })
        assertTrue(all.count { it.state == 0 } > 10)
    }

    @Test
    fun `negated words`() {
        assertEquals(
            "IDENT<a> !in IDENT<b> ! IDENT<inClosure> IDENT<c> !instanceof IDENT<D> ! IDENT<e> != IDENT<f> !== "
            + "IDENT<g>",
            lex("a !in b !inClosure c !instanceof D !e != f !== g"),
        )
    }

    @Test
    fun `numbers`() {
        assertEquals(
            "NUMBER<1> NUMBER<1_000> NUMBER<0x1F> NUMBER<0b101> NUMBER<1.5> NUMBER<1e10> NUMBER<2.5e-3f> "
            + "NUMBER<10G> NUMBER<7L> "
            + "NUMBER<1> .. NUMBER<5> NUMBER<3> . IDENT<times>",
            lex("1 1_000 0x1F 0b101 1.5 1e10 2.5e-3f 10G 7L 1..5 3.times"),
        )
    }

    @Test
    fun `operators`() {
        assertEquals(
            "IDENT<a> ?. IDENT<b> *. IDENT<c> ?: IDENT<d> <=> IDENT<e> =~ IDENT<f> ==~ IDENT<g> -> IDENT<h> .. "
            + "IDENT<i> ..< IDENT<j> .& "
            + "IDENT<k> :: IDENT<l> ** IDENT<m> === IDENT<n>",
            lex("a?.b*.c ?: d <=> e =~ f ==~ g -> h..i..<j.&k::l ** m === n"),
        )
    }

    @Test
    fun `plain strings are single tokens`() {
        assertEquals(
            "STRING<'a\\'b'> STRING<'''multi\nline'''> STRING<\"plain\"> STRING<\"\"\"plain\ntoo\"\"\"> "
            + "STRING<\"price: \\\$5\">",
            lex("'a\\'b' '''multi\nline''' \"plain\" \"\"\"plain\ntoo\"\"\" \"price: \\\$5\""),
        )
    }

    @Test
    fun `slashy and dollar slashy interpolation`() {
        assertEquals(
            "IDENT<p> = GSTRING_BEGIN</> GSTRING_TEXT<^> \$ IDENT<prefix> GSTRING_TEXT<-\\d+\$> GSTRING_END</> "
            + "IDENT<q> = "
            + "GSTRING_BEGIN<\$/> GSTRING_TEXT<C:> \$ { IDENT<dir> } GSTRING_TEXT</x\$\$> GSTRING_END</\$>",
            lex("p = /^\$prefix-\\d+\$/\nq = \$/C:\${dir}/x\$\$/\$"),
        )
    }

    /** A slashy string is a begin, a text and an end, interpolated or not. */
    @Test
    fun `slashy string after an operator`() {
        assertEquals(
            "IDENT<x> = GSTRING_BEGIN</> GSTRING_TEXT<a\\/b+> GSTRING_END</> IDENT<y> =~ GSTRING_BEGIN</> "
            + "GSTRING_TEXT<\\d+> "
            + "GSTRING_END</> "
            + "IDENT<f> ( GSTRING_BEGIN</> GSTRING_TEXT<re> GSTRING_END</> , GSTRING_BEGIN</> GSTRING_TEXT<x> "
            + "GSTRING_END</> ) "
            + "return GSTRING_BEGIN</> GSTRING_TEXT<z> GSTRING_END</>",
            lex("x = /a\\/b+/\ny =~ /\\d+/\nf(/re/, /x/)\nreturn /z/"),
        )
    }
}

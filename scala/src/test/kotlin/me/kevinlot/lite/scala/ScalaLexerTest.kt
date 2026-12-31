package me.kevinlot.lite.scala

import com.intellij.openapi.fileTypes.FileTypeManager
import me.kevinlot.lite.core.assertRestartsAtState0
import me.kevinlot.lite.core.lex
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** File types and the lexer. */
@RunWith(JUnit4::class)
class ScalaLexerTest : ScalaTestCase() {
    @Test
    fun `characters and symbols`() {
        assertEquals(
            "CHAR<'a'> CHAR<'\\n'> CHAR<'\\u0041'> CHAR<'\\''> CHAR<'\"'> SYMBOL<'sym> SYMBOL<'+> IDENT<f> ( "
            + "CHAR<'('> )",
            lex("'a' '\\n' '\\u0041' '\\'' '\"' 'sym '+ f('(')"),
        )
    }

    @Test
    fun `comments nest`() {
        assertEquals(
            "LINE_COMMENT<// line> BLOCK_COMMENT</* a /* b */ c */> DOC_COMMENT</** doc */> BLOCK_COMMENT</**/> "
            + "IDENT<x>",
            lex("// line\n/* a /* b */ c */ /** doc */ /**/ x"),
        )
    }

    @Test
    fun `file types`() {
        val types = FileTypeManager.getInstance()
        listOf("A.scala", "notes.sc", "build.sbt")
            .forEach { assertEquals(
                it,
                ScalaFileType,
                types.getFileTypeByFileName(it),
            ) }
        assertNotSame(
            ScalaFileType,
            types.getFileTypeByFileName("build.gradle.kts"),
        )
    }

    @Test
    fun `highlighting of an edited string`() {
        myFixture.configureByText(
            "a.scala",
            "val a = s\"x <caret>\"\nval b = a / 2\n",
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
            .map { it.tokenType.toString() }
            .toList()
        assertEquals(
            tokens(myFixture.editor.document.text).map { it.type.toString() },
            edited,
        )
    }

    @Test
    fun `identifiers`() {
        assertEquals(
            "IDENT<`type`> IDENT<unary_!> IDENT<value_=> IDENT<x_1> IDENT<\$name> _ IDENT<_x> _ OP<+> _ IDENT<`a b`>",
            lex("`type` unary_! value_= x_1 \$name _ _x _ + _ `a b`"),
        )
    }

    @Test
    fun `interpolation nests`() {
        assertEquals(
            "INTERPOLATOR<f> ISTRING_BEGIN<\"> \$ { IDENT<m> . IDENT<map> { IDENT<x> => INTERPOLATOR<s> "
            + "ISTRING_BEGIN<\"> "
            + "ISTRING_TEXT<<> \$ IDENT<x> ISTRING_TEXT<>> ISTRING_END<\"> } } ISTRING_TEXT<%s> ISTRING_END<\">",
            lex("f\"\${m.map { x => s\"<\$x>\" }}%s\""),
        )
    }

    @Test
    fun `keywords`() {
        assertEquals(
            "case class IDENT<A> extends IDENT<B> with IDENT<C> IDENT<given> IDENT<enum> IDENT<then> IDENT<end> "
            + "IDENT<using>",
            lex("case class A extends B with C given enum then end using"),
        )
    }

    /** The editor re-lexes from the nearest token whose state is 0: the tokens must come out the same. */
    @Test
    fun `lexing restarts at any state 0 token`() {
        val text = (
            "val a = s\"x \${ List(1, 2).map { i => s\"\$i/\${i / 2}\" } } y\" + b / c\n/* a /* b */ c */ val d = "
            + "'x'\n"
            + "val e = raw\"\"\"m\n\$a \"q\"\n\"\"\"\nval f = \"plain\" :: 'sym :: Nil\n"
        )
        val all = assertRestartsAtState0(text) { ScalaLexer() }
        assertTrue(all.any { it.type.toString() == "ISTRING_TEXT" })
        assertTrue(all.count { it.state == 0 } > 20)
        assertTrue(all.any { it.state == 1 })
    }

    @Test
    fun `numbers`() {
        assertEquals(
            "NUMBER<1> NUMBER<1_000> NUMBER<0x1F> NUMBER<0b101> NUMBER<1.5> NUMBER<1e10> NUMBER<2.5e-3f> NUMBER<7L> "
            + "NUMBER<.5> "
            + "NUMBER<1> . IDENT<second> NUMBER<3> . IDENT<toString>",
            lex("1 1_000 0x1F 0b101 1.5 1e10 2.5e-3f 7L .5 1.second 3.toString"),
        )
    }

    @Test
    fun `operator stops before a comment`() {
        assertEquals(
            "IDENT<a> OP<+> LINE_COMMENT<// c> IDENT<b> OP<*> BLOCK_COMMENT</* d */>",
            lex("a +// c\nb */* d */"),
        )
    }

    @Test
    fun `operators are names`() {
        assertEquals(
            "IDENT<a> OP<+> IDENT<b> OP<::> IDENT<c> OP<->> IDENT<d> OP<==> IDENT<e> OP<&&> OP<!> IDENT<f> OP<<=> "
            + "IDENT<g> OP<%%> "
            + "IDENT<h> OP<:=> IDENT<i>",
            lex("a + b :: c -> d == e && !f <= g %% h := i"),
        )
    }

    @Test
    fun `plain strings are single tokens`() {
        assertEquals(
            "STRING<\"a\\\"b\"> STRING<\"\"\"multi\n\"line\"\"\"\"> STRING<\"\"> STRING<\"#{el} \$x\"> IDENT<x>",
            lex("\"a\\\"b\" \"\"\"multi\n\"line\"\"\"\" \"\" \"#{el} \$x\" x"),
        )
    }

    @Test
    fun `reserved operators`() {
        assertEquals(
            "IDENT<x> : IDENT<T> = IDENT<y> => IDENT<z> <- IDENT<w> <: IDENT<A> >: IDENT<B> # IDENT<C> @ IDENT<D> _ "
            + "⇒ ←",
            lex("x: T = y => z <- w <: A >: B # C @ D _ ⇒ ←"),
        )
    }

    @Test
    fun `script header`() {
        assertEquals(
            "SHEBANG<#!/usr/bin/env scala\n!#> IDENT<println> ( STRING<\"x\"> )",
            lex("#!/usr/bin/env scala\n!#\nprintln(\"x\")"),
        )
    }

    @Test
    fun `string interpolation`() {
        assertEquals(
            "INTERPOLATOR<s> ISTRING_BEGIN<\"> ISTRING_TEXT<Hi > \$ IDENT<name> ISTRING_TEXT<, > \$ { IDENT<x> "
            + "OP<+> NUMBER<1> } "
            + "ISTRING_TEXT< \$\$5 \\\"q\\\"> ISTRING_END<\">",
            lex("s\"Hi \$name, \${x + 1} \$\$5 \\\"q\\\"\""),
        )
    }

    @Test
    fun `triple quoted interpolation`() {
        assertEquals(
            "INTERPOLATOR<raw> ISTRING_BEGIN<\"\"\"> ISTRING_TEXT<a \"q\" > \$ this ISTRING_TEXT<.b\n> \$ IDENT<in> "
            + "ISTRING_TEXT<\"> "
            + "ISTRING_END<\"\"\"> IDENT<x>",
            lex("raw\"\"\"a \"q\" \$this.b\n\$in\"\"\"\" x"),
        )
    }
}

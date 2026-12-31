package me.kevinlot.lite.typescript

import com.intellij.openapi.actionSystem.IdeActions
import me.kevinlot.lite.core.annotated
import me.kevinlot.lite.core.lexed
import me.kevinlot.lite.typescript.ide.TsSyntaxHighlighter
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors and editor helpers (comments). */
@RunWith(JUnit4::class)
class TsHighlightingTest : TsTestCase() {
    @Test
    fun `comment line`() {
        myFixture.configureByText("a.ts", "let<caret> a = 1;\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("//let a = 1;\n")
    }

    @Test
    fun `declarations and calls are colored by kind`() {
        assertEquals(
            "@Component():DECORATOR Component:FUNCTION_CALL Shape:CLASS T:TYPE_PARAMETER implements:KEYWORD "
            + "Named:INTERFACE "
            + "size:PROPERTY "
            + "number:KEYWORD area:METHOD_DECL scale:PARAMETER T:TYPE_PARAMETER string:KEYWORD format:FUNCTION_CALL "
            + "interface:KEYWORD "
            + "Named:INTERFACE type:KEYWORD Id:CLASS string:KEYWORD make:FUNCTION_DECL Shape:CLASS number:KEYWORD",
            annotated(
                "a.ts",
                "@Component()\nclass Shape<T> implements Named {\n  size: number = 1;\n"
                + "  area(scale: T): string { return format(this.size) }\n}\n"
                + "interface Named {}\ntype Id = string\nfunction make() { return new Shape<number>() }\n",
            ),
        )
    }

    @Test
    fun `jsx tags and attributes are colored`() {
        assertEquals(
            "div:JSX_TAG className:JSX_ATTRIBUTE Panel:CLASS open:JSX_ATTRIBUTE div:JSX_TAG",
            annotated(
                "a.tsx",
                "const v = <div className=\"x\"><Panel open /></div>;\n",
            ),
        )
    }

    /** Without resolve: an interface of another file stays a class; a name declared as both is a class. */
    @Test
    fun `only the interfaces of the file are told apart`() {
        assertEquals(
            "from:KEYWORD Both:CLASS interface:KEYWORD Both:INTERFACE Remote:CLASS Both:CLASS",
            annotated(
                "a.ts",
                "import { Remote } from './remote'\nclass Both {}\ninterface Both {}\nlet r: Remote\nlet b: Both\n",
            ),
        )
    }

    @Test
    fun `tokens are colored`() {
        assertEquals(
            "/** Doc. */:DOC_COMMENT const:KEYWORD 0x1F:NUMBER // note:LINE_COMMENT let:KEYWORD `a \${:STRING } "
            + "b`:STRING 'c':STRING "
            + "/* block */:BLOCK_COMMENT const:KEYWORD /ab+c/g:REGEX if:KEYWORD instanceof:KEYWORD return:KEYWORD "
            + "null:KEYWORD",
            lexed(
                "/** Doc. */\nconst n = 0x1F; // note\nlet s = `a \${n} b` + 'c' /* block */\nconst r = /ab+c/g;\n"
                + "if (n instanceof "
                + "Object) return null;\n",
            ),
        )
    }

    @Test
    fun `type parameters are told apart from types`() {
        assertEquals(
            "pair:FUNCTION_DECL A:TYPE_PARAMETER B:TYPE_PARAMETER a:PARAMETER A:TYPE_PARAMETER b:PARAMETER "
            + "B:TYPE_PARAMETER "
            + "A:TYPE_PARAMETER "
            + "B:TYPE_PARAMETER type:KEYWORD Box:CLASS V:TYPE_PARAMETER V:TYPE_PARAMETER g:FUNCTION_DECL x:PARAMETER "
            + "V:CLASS",
            annotated(
                "a.ts",
                "function pair<A, B>(a: A, b: B): [A, B] { return [a, b] }\ntype Box<V> = { v: V }\nfunction g(x: "
                + "V) {}\n",
            )
                .replace(Regex(" v:PROPERTY"), ""),
        )
    }

    private fun annotated(
        name: String,
        code: String,
    ): String {
        return myFixture.annotated(name, code, "TS_")
    }

    private fun lexed(
        code: String,
        jsx: Boolean = false,
    ): String {
        return lexed(TsSyntaxHighlighter(jsx), code, "TS_")
            .replace(
                Regex(" \\S+:(OPERATOR|PARENTHESES|BRACES|BRACKETS|COMMA|SEMICOLON|DOT)"),
                "",
            )
    }
}

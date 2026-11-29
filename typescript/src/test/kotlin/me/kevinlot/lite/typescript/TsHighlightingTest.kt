package me.kevinlot.lite.typescript

import com.intellij.openapi.actionSystem.IdeActions
import me.kevinlot.lite.core.annotated
import me.kevinlot.lite.core.lexed
import me.kevinlot.lite.typescript.ide.TsSyntaxHighlighter

/** Colors and editor helpers (comments). */
class TsHighlightingTest : TsTestCase() {
    private fun lexed(code: String, jsx: Boolean = false) = lexed(TsSyntaxHighlighter(jsx), code, "TS_")
        .replace(Regex(" \\S+:(OPERATOR|PARENTHESES|BRACES|BRACKETS|COMMA|SEMICOLON|DOT)"), "")

    private fun annotated(name: String, code: String) = myFixture.annotated(name, code, "TS_")

    fun `test tokens are colored`() = assertEquals(
        "/** Doc. */:DOC_COMMENT const:KEYWORD 0x1F:NUMBER // note:LINE_COMMENT let:KEYWORD `a \${:STRING } b`:STRING 'c':STRING " +
            "/* block */:BLOCK_COMMENT const:KEYWORD /ab+c/g:REGEX if:KEYWORD instanceof:KEYWORD return:KEYWORD null:KEYWORD",
        lexed("/** Doc. */\nconst n = 0x1F; // note\nlet s = `a \${n} b` + 'c' /* block */\nconst r = /ab+c/g;\nif (n instanceof Object) return null;\n"),
    )

    /** Without resolve: a type parameter or an interface written as a type is colored as a class. */
    fun `test declarations and calls are colored by kind`() = assertEquals(
        "@Component():DECORATOR Component:FUNCTION_CALL Shape:CLASS T:TYPE_PARAMETER implements:KEYWORD Named:CLASS size:PROPERTY " +
            "number:KEYWORD area:METHOD_DECL scale:PARAMETER T:CLASS string:KEYWORD format:FUNCTION_CALL interface:KEYWORD Named:INTERFACE " +
            "type:KEYWORD Id:CLASS string:KEYWORD make:FUNCTION_DECL Shape:CLASS number:KEYWORD",
        annotated("a.ts", "@Component()\nclass Shape<T> implements Named {\n  size: number = 1;\n  area(scale: T): string { return format(this.size) }\n}\n" +
            "interface Named {}\ntype Id = string\nfunction make() { return new Shape<number>() }\n"),
    )

    fun `test jsx tags and attributes are colored`() = assertEquals(
        "div:JSX_TAG className:JSX_ATTRIBUTE Panel:CLASS open:JSX_ATTRIBUTE div:JSX_TAG",
        annotated("a.tsx", "const v = <div className=\"x\"><Panel open /></div>;\n"),
    )

    fun `test comment line`() {
        myFixture.configureByText("a.ts", "let<caret> a = 1;\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("//let a = 1;\n")
    }
}

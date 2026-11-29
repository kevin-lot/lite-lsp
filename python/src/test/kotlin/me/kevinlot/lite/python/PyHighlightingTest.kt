package me.kevinlot.lite.python

import com.intellij.openapi.actionSystem.IdeActions
import me.kevinlot.lite.core.annotated
import me.kevinlot.lite.core.lexed
import me.kevinlot.lite.python.ide.PyNamesValidator
import me.kevinlot.lite.python.ide.PySyntaxHighlighter

/** Colors and editor helpers (comments, rainbow brackets). */
class PyHighlightingTest : PyTestCase() {
    private fun annotated(code: String) = myFixture.annotated("a.py", code, "PY_")

    private fun lexed(code: String) = lexed(PySyntaxHighlighter(), code, "PY_")

    fun `test stub file is highlighted without error`() {
        myFixture.configureByText("lib.pyi", "class Shape:\n    area: float\n")
        myFixture.doHighlighting()
        assertEquals("LitePythonStub", myFixture.file.language.id)
    }

    fun `test annotated parameter`() = one("class A:\n    def <def>m(self): pass\ndef f(a: A):\n    a.<ref>m()\n")

    fun `test optional annotation`() = one("from typing import Optional\nclass A:\n    <def>x = 1\ndef f(a: Optional[A]):\n    return a.<ref>x\n")

    fun `test return annotation chain`() = one("class B:\n    def <def>done(self): pass\nclass A:\n    def next(self) -> 'B': return B()\nA().next().<ref>done()\n")

    fun `test annotated self attribute`() = one("class A:\n    <def>x = 1\nclass R:\n    def __init__(self):\n        self.items: list[A] = []\n    def f(self):\n        for a in self.items:\n            a.<ref>x\n")

    fun `test annotated class attribute`() = one("class B:\n    def <def>done(self): pass\nclass A:\n    b: B\n    def f(self):\n        self.b.<ref>done()\n")

    fun `test function return annotation`() = one("class A:\n    def <def>m(self): pass\ndef make() -> A: return A()\nmake().<ref>m()\n")

    fun `test subscript of an annotated list`() = one("class A:\n    <def>x = 1\ndef f(xs: list[A]):\n    return xs[0].<ref>x\n")

    fun `test comment line`() {
        myFixture.configureByText("a.py", "x<caret> = 1\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("#x = 1\n")
    }

    fun `test declarations and calls are colored by kind`() = assertEquals(
        "cache:DECORATOR Shape:CLASS area:FUNCTION_DECL self:SELF scale:PARAMETER compute:FUNCTION_CALL self:SELF Point:CLASS",
        annotated("@cache\nclass Shape:\n    def area(self, scale):\n        return compute(self.side) + Point(scale)\n"),
    )

    fun `test keywords are not names`() {
        val validator = PyNamesValidator()
        listOf("shape", "_Shape2", "match").forEach { assertTrue(it, validator.isIdentifier(it, project)) }
        listOf("class", "None", "2d", "a.b", "_").forEach { assertFalse(it, validator.isIdentifier(it, project)) }
        assertTrue(validator.isKeyword("lambda", project))
    }

    fun `test tokens are colored`() = assertEquals(
        "def:KEYWORD (:PARENTHESES ):PARENTHESES \"\"\"Doc.\"\"\":DOCSTRING return:KEYWORD [:BRACKETS 1:NUMBER 'a':STRING {:BRACES }:BRACES None:KEYWORD " +
            "]:BRACKETS # note:COMMENT",
        lexed("def f():\n    \"\"\"Doc.\"\"\"\n    return [1, 'a', {}, None]  # note\n").replace(Regex(" \\S+:OPERATOR"), ""),
    )
}

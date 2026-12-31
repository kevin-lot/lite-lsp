package me.kevinlot.lite.python

import com.intellij.openapi.actionSystem.IdeActions
import me.kevinlot.lite.core.annotated
import me.kevinlot.lite.core.lexed
import me.kevinlot.lite.python.ide.PyNamesValidator
import me.kevinlot.lite.python.ide.PySyntaxHighlighter
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors and editor helpers (comments, rainbow brackets). */
@RunWith(JUnit4::class)
class PyHighlightingTest : PyTestCase() {
    @Test
    fun `comment line`() {
        myFixture.configureByText("a.py", "x<caret> = 1\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("#x = 1\n")
    }

    @Test
    fun `declarations and calls are colored by kind`() {
        assertEquals(
            "cache:DECORATOR Shape:CLASS area:FUNCTION_DECL self:SELF scale:PARAMETER compute:FUNCTION_CALL "
            + "self:SELF Point:CLASS",
            annotated(
                "@cache\nclass Shape:\n    def area(self, scale):\n        return compute(self.side) + "
                + "Point(scale)\n",
            ),
        )
    }

    @Test
    fun `keywords are not names`() {
        val validator = PyNamesValidator()
        listOf("shape", "_Shape2", "match").forEach { assertTrue(it, validator.isIdentifier(it, project)) }
        listOf("class", "None", "2d", "a.b", "_").forEach { assertFalse(it, validator.isIdentifier(it, project)) }
        assertTrue(validator.isKeyword("lambda", project))
    }

    @Test
    fun `stub file is highlighted without error`() {
        myFixture.configureByText(
            "lib.pyi",
            "class Shape:\n    area: float\n",
        )
        myFixture.doHighlighting()
        assertEquals(
            "LitePythonStub",
            myFixture.file.language.id,
        )
    }

    @Test
    fun `tokens are colored`() {
        assertEquals(
            "def:KEYWORD (:PARENTHESES ):PARENTHESES \"\"\"Doc.\"\"\":DOCSTRING return:KEYWORD "
            + "[:BRACKETS 1:NUMBER 'a':STRING {:BRACES }:BRACES None:KEYWORD "
            + "]:BRACKETS # note:COMMENT",
            lexed("def f():\n    \"\"\"Doc.\"\"\"\n    return [1, 'a', {}, None]  # note\n")
                .replace(Regex(" \\S+:OPERATOR"), ""),
        )
    }

    private fun annotated(code: String): String {
        return myFixture.annotated("a.py", code, "PY_")
    }

    private fun lexed(code: String): String {
        return lexed(PySyntaxHighlighter(), code, "PY_")
    }
}

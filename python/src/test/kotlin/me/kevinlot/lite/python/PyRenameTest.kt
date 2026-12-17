package me.kevinlot.lite.python

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class PyRenameTest : PyTestCase() {
    @Test
    fun `rename class across files`() {
        val use = myFixture.addFileToProject("main.py", "from shapes import Shape\ns = Shape()\n")
        myFixture.configureByText("shapes.py", "class Sha<caret>pe: pass\n")
        myFixture.renameElementAtCaret("Figure")
        myFixture.checkResult("class Figure: pass\n")
        assertEquals("from shapes import Figure\ns = Figure()\n", use.text)
    }

    @Test
    fun `rename from a call`() {
        myFixture.configureByText("a.py", "def helper(): pass\n\nhel<caret>per()\n")
        myFixture.renameElementAtCaret("tool")
        myFixture.checkResult("def tool(): pass\n\ntool()\n")
    }

    @Test
    fun `rename instance attribute`() {
        myFixture.configureByText(
            "a.py",
            "class A:\n    def __init__(self):\n        self.si<caret>ze = 1\n    def n(self):\n        return self.size\n",
        )
        myFixture.renameElementAtCaret("width")
        myFixture.checkResult("class A:\n    def __init__(self):\n        self.width = 1\n    def n(self):\n        return self.width\n")
    }

    @Test
    fun `rename local keeps other scopes`() {
        myFixture.configureByText("a.py", "def f():\n    x<caret> = 1\n    return x\n\ndef g():\n    x = 2\n    return x\n")
        myFixture.renameElementAtCaret("y")
        myFixture.checkResult("def f():\n    y = 1\n    return y\n\ndef g():\n    x = 2\n    return x\n")
    }

    @Test
    fun `rename method follows calls`() {
        myFixture.configureByText("a.py", "class A:\n    def ar<caret>ea(self): return 1\n\nA().area()\n")
        myFixture.renameElementAtCaret("size")
        myFixture.checkResult("class A:\n    def size(self): return 1\n\nA().size()\n")
    }

    @Test
    fun `rename parameter stays in its function`() {
        myFixture.configureByText("a.py", "def f(a<caret>):\n    return a\n\ndef g(a):\n    return a\n")
        myFixture.renameElementAtCaret("b")
        myFixture.checkResult("def f(b):\n    return b\n\ndef g(a):\n    return a\n")
    }
}

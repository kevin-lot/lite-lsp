package me.kevinlot.lite.python

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class PyRenameTest : PyTestCase() {
    @Test
    fun `rename class across files`() {
        myFixture.checkRename(
            "Shape",
            "Figure",
            TestFile(
                "main.py",
                "from shapes import <ref>Shape\ns = <ref>Shape()\n",
            ),
            TestFile(
                "shapes.py",
                "class <caret>Shape: pass\n",
            ),
        )
    }

    @Test
    fun `rename file updates its imports`() {
        val shape = myFixture.addFileToProject("shape.py", "class A: pass\n")
        val use = myFixture.addFileToProject(
            "use.py",
            "import shape\nfrom shape import A\nshape.A()\n",
        )
        myFixture.renameElement(shape, "form.py")
        assertEquals(
            "import form\nfrom form import A\nform.A()\n",
            use.text,
        )
    }

    @Test
    fun `rename from a call`() {
        myFixture.checkRename(
            "helper",
            "tool",
            TestFile(
                "a.py",
                "def <ref>helper(): pass\n\n<caret>helper()\n",
            ),
        )
    }

    @Test
    fun `rename instance attribute`() {
        myFixture.checkRename(
            "size",
            "width",
            TestFile(
                "a.py",
                "class A:\n    def __init__(self):\n        self.<caret>size = 1\n    def n(self):\n        return "
                + "self.<ref>size\n",
            ),
        )
    }

    @Test
    fun `rename local keeps other scopes`() {
        myFixture.checkRename(
            "x",
            "y",
            TestFile(
                "a.py",
                "def f():\n    <caret>x = 1\n    return <ref>x\n\ndef g():\n    x = 2\n    return x\n",
            ),
        )
    }

    @Test
    fun `rename method follows calls`() {
        myFixture.checkRename(
            "area",
            "size",
            TestFile(
                "a.py",
                "class A:\n    def <caret>area(self): return 1\n\nA().<ref>area()\n",
            ),
        )
    }

    @Test
    fun `rename parameter stays in its function`() {
        myFixture.checkRename(
            "a",
            "b",
            TestFile(
                "a.py",
                "def f(<caret>a):\n    return <ref>a\n\ndef g(a):\n    return a\n",
            ),
        )
    }
}

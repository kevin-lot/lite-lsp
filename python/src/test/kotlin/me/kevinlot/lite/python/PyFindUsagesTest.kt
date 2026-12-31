package me.kevinlot.lite.python

import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import me.kevinlot.lite.core.firstOf
import me.kevinlot.lite.core.usages
import me.kevinlot.lite.python.ide.PyFindUsagesProvider
import me.kevinlot.lite.python.ide.PyRefactoringSupportProvider
import me.kevinlot.lite.python.psi.PyFunction
import me.kevinlot.lite.python.psi.PyNamedDecl
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Find Usages and its scopes. */
@RunWith(JUnit4::class)
class PyFindUsagesTest : PyTestCase() {
    @Test
    fun `find usages honours scope`() {
        val util = myFixture.addFileToProject("pkg/util.py", "def helper(): pass\n")
        myFixture.addFileToProject(
            "a.py",
            "from pkg.util import helper\nhelper()\n",
        )
        myFixture.addFileToProject(
            "b.py",
            "from pkg.util import helper\nhelper()\nhelper()\n",
        )
        val fn = util.firstOf<PyFunction>()
        assertEquals(
            5,
            ReferencesSearch.search(
                fn,
                GlobalSearchScope.projectScope(project),
            ).findAll().size,
        )
        val onlyA = GlobalSearchScope.filesScope(
            project,
            listOf(myFixture.findFileInTempDir("a.py")),
        )
        assertEquals(
            2,
            ReferencesSearch.search(fn, onlyA).findAll().size,
        )
    }

    @Test
    fun `find usages of a local stay in its function`() {
        val locals = declarations("def f():\n    x = 1\n    return x\n\ndef g():\n    x = 2\n    return x + x\n")
            .filter { it.name == "x" }
        assertEquals(
            listOf(1, 2),
            locals.map { usages(it).size },
        )
    }

    @Test
    fun `find usages of a method include inherited calls`() {
        val all = declarations(
            "class Shape:\n    def area(self): return 1\nclass Square(Shape): pass\nShape().area()\n"
            + "Square().area()\n",
        )
        assertEquals(
            2,
            usages(all.single { it.name == "area" }).size,
        )
    }

    @Test
    fun `usage view names each kind`() {
        val provider = PyFindUsagesProvider()
        val all = declarations("import os\nclass A:\n    def m(self, p):\n        self.size = 1\ndef f(): pass\ncount = 0\n")
        val kinds = all.map { "${it.name}: ${provider.getType(it)}" }
        assertEquals(
            listOf(
                "os: name",
                "A: class",
                "m: method",
                "self: parameter",
                "p: parameter",
                "size: attribute",
                "f: function",
                "count: variable",
            ),
            kinds,
        )
    }

    @Test
    fun `usages of a method include the override of an override`() {
        val all = declarations(
            "class A:\n    def f(self): pass\nclass B(A):\n    def f(self): pass\nclass C(B):\n    def f(self): "
            + "pass\n",
        )
        assertEquals(
            2,
            usages(all.first { it.name == "f" }).size,
        )
    }

    @Test
    fun `use scope of locals is their function`() {
        val byName =
            declarations("limit = 1\nclass A:\n    def m(self, p):\n        local = lambda k: k\n        self.size = p\n").associateBy {
                it.name
            }
        listOf("p", "local", "k").forEach { assertTrue(
            it,
            byName.getValue(it).useScope is LocalSearchScope,
        ) }
        listOf("limit", "A", "m", "size").forEach { assertFalse(
            it,
            byName.getValue(it).useScope is LocalSearchScope,
        ) }
        val provider = PyRefactoringSupportProvider()
        assertTrue(provider.isInplaceRenameAvailable(byName.getValue("p"), null))
        assertFalse(provider.isInplaceRenameAvailable(byName.getValue("A"), null))
        assertTrue(provider.isMemberInplaceRenameAvailable(byName.getValue("m"), null))
    }

    private fun usages(declaration: PyNamedDecl): List<String> {
        return usages(
            declaration,
            GlobalSearchScope.allScope(project),
        ) { "${it.element.containingFile.name}:${it.element.textOffset}" }
    }
}

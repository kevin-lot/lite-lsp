package me.kevinlot.lite.typescript

import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import me.kevinlot.lite.core.firstOf
import me.kevinlot.lite.typescript.psi.TsFunction
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Find Usages and its scopes. */
@RunWith(JUnit4::class)
class TsFindUsagesTest : TsTestCase() {
    @Test
    fun `find usages honours scope`() {
        val util = myFixture.addFileToProject(
            "util.ts",
            "export function helper() {}\n",
        )
        myFixture.addFileToProject(
            "a.ts",
            "import { helper } from './util';\nhelper();\n",
        )
        myFixture.addFileToProject(
            "b.ts",
            "import { helper } from './util';\nhelper();\nhelper();\n",
        )
        val fn = util.firstOf<TsFunction>()
        assertEquals(
            5,
            ReferencesSearch.search(
                fn,
                GlobalSearchScope.projectScope(project),
            ).findAll().size,
        )
        val onlyA = GlobalSearchScope.filesScope(
            project,
            listOf(myFixture.findFileInTempDir("a.ts")),
        )
        assertEquals(
            2,
            ReferencesSearch.search(fn, onlyA).findAll().size,
        )
    }

    @Test
    fun `usages of a method include the override of an override`() {
        val file = myFixture.configureByText(
            "a.ts",
            "class A { f() {} }\nclass B extends A { f() {} }\nclass C extends B { f() {} }\n",
        )
        assertEquals(
            2,
            ReferencesSearch.search(file.firstOf<TsFunction>()).findAll().size,
        )
    }
}

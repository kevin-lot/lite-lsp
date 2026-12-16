package me.kevinlot.lite.typescript

import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.typescript.psi.TsFunction
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Find Usages and its scopes. */
@RunWith(JUnit4::class)
class TsFindUsagesTest : TsTestCase() {
    @Test
    fun `find usages honours scope`() {
        val util = myFixture.addFileToProject("util.ts", "export function helper() {}\n")
        myFixture.addFileToProject("a.ts", "import { helper } from './util';\nhelper();\n")
        myFixture.addFileToProject("b.ts", "import { helper } from './util';\nhelper();\nhelper();\n")
        val fn = PsiTreeUtil.findChildOfType(util, TsFunction::class.java)!!
        assertEquals(5, ReferencesSearch.search(fn, GlobalSearchScope.projectScope(project)).findAll().size)
        val onlyA = GlobalSearchScope.filesScope(project, listOf(myFixture.findFileInTempDir("a.ts")))
        assertEquals(2, ReferencesSearch.search(fn, onlyA).findAll().size)
    }
}

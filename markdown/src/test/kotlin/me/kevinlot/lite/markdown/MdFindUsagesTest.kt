package me.kevinlot.lite.markdown

import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil

/** Find Usages and its scopes. */
class MdFindUsagesTest : MdTestCase() {
    fun `test find usages of a header`() {
        val setup = myFixture.addFileToProject("docs/setup.md", "## Getting Started\n[a](#getting-started)\n")
        myFixture.addFileToProject("README.md", "[b](docs/setup.md#getting-started) [c](docs/setup.md#other)\n")
        val header = PsiTreeUtil.findChildOfType(setup, MdHeader::class.java)!!
        assertEquals(2, ReferencesSearch.search(header, GlobalSearchScope.projectScope(project)).findAll().size)
    }
}

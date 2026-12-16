package me.kevinlot.lite.markdown

import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Find Usages and its scopes. */
@RunWith(JUnit4::class)
class MdFindUsagesTest : MdTestCase() {
    @Test
    fun `find usages of a header`() {
        val setup = myFixture.addFileToProject("docs/setup.md", "## Getting Started\n[a](#getting-started)\n")
        myFixture.addFileToProject("README.md", "[b](docs/setup.md#getting-started) [c](docs/setup.md#other)\n")
        val header = PsiTreeUtil.findChildOfType(setup, MdHeader::class.java)!!
        assertEquals(2, ReferencesSearch.search(header, GlobalSearchScope.projectScope(project)).findAll().size)
    }
}

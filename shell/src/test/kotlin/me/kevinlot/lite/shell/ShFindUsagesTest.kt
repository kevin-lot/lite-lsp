package me.kevinlot.lite.shell

import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import me.kevinlot.lite.core.firstOf
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Find Usages and its scopes. */
@RunWith(JUnit4::class)
class ShFindUsagesTest : ShTestCase() {
    @Test
    fun `find usages honours scope`() {
        val lib = myFixture.addFileToProject("lib.sh", "helper() { :; }\n")
        myFixture.addFileToProject("a.sh", "source ./lib.sh\nhelper\n")
        myFixture.addFileToProject(
            "b.sh",
            "source ./lib.sh\nhelper\nhelper\n",
        )
        val fn = lib.firstOf<ShFunction>()
        assertEquals(
            3,
            ReferencesSearch.search(
                fn,
                GlobalSearchScope.projectScope(project),
            ).findAll().size,
        )
        val onlyA = GlobalSearchScope.filesScope(
            project,
            listOf(myFixture.findFileInTempDir("a.sh")),
        )
        assertEquals(
            1,
            ReferencesSearch.search(fn, onlyA).findAll().size,
        )
    }
}

package me.kevinlot.lite.lua

import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Find Usages and its scopes. */
@RunWith(JUnit4::class)
class LuaFindUsagesTest : LuaTestCase() {
    @Test
    fun `find usages of a field`() {
        myFixture.addFileToProject(
            "a.lua",
            "local u = require('util')\nu.trim('a')\nu.trim('b')\n",
        )
        val util = myFixture.addFileToProject(
            "util.lua",
            "local M = {}\nfunction M.trim(s) return s end\nlocal function other() return M.trim('c') end\nreturn "
            + "M\n",
        )
        val def = PsiTreeUtil
            .findChildrenOfType(util, LuaIndexExpr::class.java)
            .first { it.isDefinitionSite }
        assertEquals(
            3,
            ReferencesSearch.search(
                def,
                GlobalSearchScope.projectScope(project),
            ).findAll().size,
        )
    }
}

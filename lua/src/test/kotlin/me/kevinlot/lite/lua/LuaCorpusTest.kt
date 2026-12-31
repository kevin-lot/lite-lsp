package me.kevinlot.lite.lua

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.CorpusReport
import me.kevinlot.lite.core.LiteCorpus
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class LuaCorpusTest : LuaTestCase() {
    /**
     * LITE_LUA_CORPUS=<dir:dir>: every .lua parses; names and fields resolved (globals of the runtime excepted).
     * `LITE_LUA_TARGETS=<file>` writes every reference with its targets, to compare two versions with `diff`.
     */
    @Test
    fun `corpus`() {
        val dirs = LiteCorpus.dirs("LITE_LUA_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(dirs) { it.extension == "lua" }
        val report = CorpusReport("lua corpus")
        for (f in files) {
            val psi = LiteCorpus.psi(project, f) ?: continue
            report.file(psi)
            PsiTreeUtil
                .findChildrenOfType(psi, LuaNameRef::class.java)
                .forEach { report.name(
                    it,
                    LuaResolve.resolveName(it).isNotEmpty(),
                ) }
            PsiTreeUtil
                .findChildrenOfType(psi, LuaIndexExpr::class.java)
                .forEach {
                    val kind = if (LuaResolve.typeOf(it.base).isEmpty()) "fields of an unknown table" else "fields"
                    report.name(
                        it,
                        LuaResolve.resolveField(it).isNotEmpty(),
                        kind,
                    )
                }
        }
        LiteCorpus.writeTargets("LITE_LUA_TARGETS", project, files)
        report.check()
    }
}

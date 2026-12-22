package me.kevinlot.lite.lua

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCorpus
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class LuaCorpusTest : LuaTestCase() {
    /**
     * LITE_LUA_CORPUS=<dir:dir>: every .lua parses; names and fields resolved (globals of the runtime excepted). `LITE_LUA_TARGETS=<file>`
     * writes every reference with its targets, to compare two versions with `diff`.
     */
    @Test
    fun `corpus`() {
        val dirs = LiteCorpus.dirs("LITE_LUA_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(dirs) { it.extension == "lua" }
        var broken = 0
        var names = 0
        var namesOk = 0
        var fields = 0
        var fieldsOk = 0
        var typedMisses = 0
        val misses = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val started = System.nanoTime()
        for (f in files) {
            val psi = LiteCorpus.psi(project, f) ?: continue
            LiteCorpus
                .firstError(psi)
                ?.let {
                    broken++
                    errors += it
                }
            PsiTreeUtil
                .findChildrenOfType(psi, LuaNameRef::class.java)
                .forEach {
                    names++
                    if (LuaResolve.resolveName(it).isNotEmpty()) namesOk++
                }
            PsiTreeUtil
                .findChildrenOfType(psi, LuaIndexExpr::class.java)
                .forEach {
                    fields++
                    if (LuaResolve.resolveField(it).isNotEmpty()) {
                        fieldsOk++
                        return@forEach
                    }
                    if (LuaResolve.typeOf(it.base).isEmpty()) return@forEach
                    typedMisses++
                    if (LiteCorpus.show && misses.size < 40) misses += "${f.name}: ${it.text.take(50)}"
                }
        }
        LiteCorpus.writeTargets("LITE_LUA_TARGETS", project, files)
        println(
            "lua corpus in ${(System.nanoTime() - started) / 1_000_000} ms: ${files.size - broken}/${files.size} files without errors, "
            + "names $namesOk/$names, fields $fieldsOk/$fields ($typedMisses misses on a known table)\n"
            + errors.take(20).joinToString("\n")
            + misses.joinToString("\n"),
        )
    }
}

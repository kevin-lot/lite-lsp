package me.kevinlot.lite.markdown

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCorpus

/** Real files (read-only, optional: the LITE_* variables). */
class MdCorpusTest : MdTestCase() {
    /** LITE_MD_CORPUS=<dir:dir>: every .md parses; local links are counted and resolved. */
    fun `test corpus`() {
        val dirs = LiteCorpus.dirs("LITE_MD_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(
            dirs,
            skipped = setOf("node_modules", ".git", "target", "build"),
            maxBytes = Long.MAX_VALUE,
        ) {
            it.extension == "md"
        }
        var local = 0
        var resolved = 0
        val misses = mutableListOf<String>()
        for (f in files) {
            val psi = LiteCorpus.psi(project, f) ?: continue
            for (d in PsiTreeUtil.findChildrenOfType(psi, MdLinkDestination::class.java)) {
                val refs = d.references
                if (refs.isEmpty()) continue
                local++
                when {
                    refs.all { it.resolve() != null } -> resolved++
                    else -> misses += "${f.path}: ${d.dest}"
                }
            }
        }
        LiteCorpus.writeTargets(
            "LITE_MD_TARGETS",
        ) {
            files.flatMap { f ->
                LiteCorpus.psi(project, f)?.let { LiteCorpus.targets(f.path, it) }.orEmpty()
            }
        }
        println("md corpus: ${files.size} files, $resolved/$local local links resolved\n" + misses.take(20).joinToString("\n"))
    }
}

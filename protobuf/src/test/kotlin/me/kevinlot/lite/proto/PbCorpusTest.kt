package me.kevinlot.lite.proto

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCorpus

/** Real files (read-only, optional: the LITE_* variables). */
class PbCorpusTest : PbTestCase() {
    /** LITE_PROTO_CORPUS=<dir>: every .proto parses; type names resolve (scalars excepted). */
    fun `test corpus`() {
        val dirs = LiteCorpus.dirs("LITE_PROTO_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(dirs, skipped = emptySet(), maxBytes = Long.MAX_VALUE) { it.extension == "proto" }
        var total = 0
        var resolved = 0
        val errors = mutableListOf<String>()
        for (f in files) {
            val psi = LiteCorpus.psi(project, f) ?: continue
            LiteCorpus.firstError(psi)?.let { errors += it }
            PsiTreeUtil
                .findChildrenOfType(psi, PbSymbolPath::class.java)
                .filter { it.parent !is PbSymbolPath && it.text !in PbResolver.SCALARS }
                .forEach {
                    total++
                    if (PbResolver.resolve(it).isNotEmpty()) {
                        resolved++
                        return@forEach
                    }
                    if (LiteCorpus.show) println("  unresolved ${f.name}: ${it.text}")
                }
        }
        LiteCorpus.writeTargets(
            "LITE_PROTO_TARGETS",
        ) {
            files.flatMap { f ->
                LiteCorpus.psi(project, f)?.let { LiteCorpus.targets(f.path, it) }.orEmpty()
            }
        }
        println(
            "proto corpus: ${files.size - errors.size}/${files.size} files without errors, $resolved/$total names resolved\n" +
                errors.take(15).joinToString("\n"),
        )
    }
}

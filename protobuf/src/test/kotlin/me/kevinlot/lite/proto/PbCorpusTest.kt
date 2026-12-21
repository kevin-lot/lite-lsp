package me.kevinlot.lite.proto

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCorpus
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class PbCorpusTest : PbTestCase() {
    /** LITE_PROTO_CORPUS=<dir>: every .proto parses; type names resolve (scalars excepted). */
    @Test
    fun `corpus`() {
        val dirs = LiteCorpus.dirs("LITE_PROTO_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(dirs, maxBytes = Long.MAX_VALUE, skipped = emptySet()) { it.extension == "proto" }
        var total = 0
        var resolved = 0
        val errors = mutableListOf<String>()
        for (f in files) {
            val psi = LiteCorpus.psi(project, f) ?: continue
            LiteCorpus
                .firstError(psi)
                ?.let { errors += it }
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
        LiteCorpus.writeTargets("LITE_PROTO_TARGETS", project, files)
        println(
            "proto corpus: ${files.size - errors.size}/${files.size} files without errors, $resolved/$total names resolved\n"
            + errors.take(15).joinToString("\n"),
        )
    }
}

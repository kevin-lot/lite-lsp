package me.kevinlot.lite.proto

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.CorpusReport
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
        val files = LiteCorpus.files(
            dirs,
            maxBytes = Long.MAX_VALUE,
            skipped = emptySet(),
        ) { it.extension == "proto" }
        val report = CorpusReport("proto corpus")
        for (f in files) {
            val psi = LiteCorpus.psi(project, f) ?: continue
            report.file(psi)
            PsiTreeUtil
                .findChildrenOfType(psi, PbSymbolPath::class.java)
                .filter { it.parent !is PbSymbolPath && it.text !in PbResolver.SCALARS }
                .forEach { report.name(it, PbResolver.resolve(it).isNotEmpty()) }
        }
        LiteCorpus.writeTargets("LITE_PROTO_TARGETS", project, files)
        report.check()
    }
}

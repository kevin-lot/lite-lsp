package me.kevinlot.lite.markdown

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.CorpusReport
import me.kevinlot.lite.core.LiteCorpus
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class MdCorpusTest : MdTestCase() {
    /** LITE_MD_CORPUS=<dir:dir>: every .md parses; local links are counted and resolved. */
    @Test
    fun `corpus`() {
        val dirs = LiteCorpus.dirs("LITE_MD_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(
            dirs,
            maxBytes = Long.MAX_VALUE,
            skipped = setOf(
                "node_modules",
                ".git",
                "target",
                "build",
            ),
        ) { it.extension == "md" }
        val report = CorpusReport("md corpus")
        for (f in files) {
            val psi = LiteCorpus.psi(project, f) ?: continue
            report.file(psi)
            PsiTreeUtil
                .findChildrenOfType(psi, MdLinkDestination::class.java)
                .filter { it.references.isNotEmpty() }
                .forEach { d -> report.name(
                    d,
                    d.references.all { it.resolve() != null },
                    "local links",
                ) }
        }
        LiteCorpus.writeTargets("LITE_MD_TARGETS", project, files)
        report.check()
    }
}

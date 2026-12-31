package me.kevinlot.lite.scala

import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import java.io.File
import me.kevinlot.lite.core.CorpusReport
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.Percent
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class ScalaCorpusTest : ScalaTestCase() {
    private companion object {
        val IGNORED_DIRS = setOf(
            ".bloop",
            ".git",
            ".metals",
            "node_modules",
            "target",
        )
        val MANIFESTS = setOf(
            "build.gradle",
            "build.gradle.kts",
            "pom.xml",
            "settings.gradle",
            "settings.gradle.kts",
        )
    }

    /**
     * LITE_SCALA_CORPUS=<dir:dir>: every Scala file lexes and parses; prints the share of names resolved, per
     * directory.
     */
    @Test
    fun `corpus`() {
        val dirs = LiteCorpus.dirs("LITE_SCALA_CORPUS", testRootDisposable) ?: return
        val targets = mutableListOf<String>()
        val reports = dirs.mapIndexed { i, dir ->
            val files = copy(dir, "corpus$i")
            // Before the copy of the next directory: its names must not resolve these ones.
            if (System.getenv("LITE_SCALA_TARGETS") != null) targets += files.flatMap { LiteCorpus.targets(
                it.virtualFile.path,
                it,
            ) }
            // All the directories print their report, also when one is over the limit.
            report(dir, files).also { it.print() }
        }
        LiteCorpus.writeTargets("LITE_SCALA_TARGETS") { targets }
        reports.forEach { it.verify(maxBroken = Percent(2)) }
    }

    /** Copies [dir] into the test project: the index knows only the files of the project. */
    private fun copy(
        dir: File,
        folder: String,
    ): List<ScalaFile> {
        val sources = LiteCorpus.files(
            listOf(dir),
            IGNORED_DIRS,
        ) { it.extension in setOf("scala", "sc", "sbt") || it.name in MANIFESTS }
        return sources
            .map { myFixture.addFileToProject(
                "$folder/${it.relativeTo(dir).path}",
                it.readText(),
            ) }
            .filterIsInstance<ScalaFile>()
    }

    private fun inImport(reference: PsiPolyVariantReference): Boolean {
        return PsiTreeUtil.getParentOfType(
            reference.element,
            ScalaImportExpr::class.java,
        ) != null
    }

    private fun isName(reference: PsiPolyVariantReference): Boolean {
        return reference !is ScalaOverrideReference && (reference.element as? ScalaOpRef)?.isSymbolic != true
    }

    private fun report(
        dir: File,
        files: List<ScalaFile>,
    ): CorpusReport {
        val report = CorpusReport("scala corpus $dir (no JDK, no Scala library, no jars)")
        for (psi in files) {
            report.file(
                psi,
                unknown = tokens(psi.text).firstOrNull { it.type.toString() == "BAD_CHARACTER" },
            )
            PsiTreeUtil
                .findChildrenOfType(psi, ScalaElement::class.java)
                .flatMap { it.references.toList() }
                .filterIsInstance<PsiPolyVariantReference>()
                .filter(::isName)
                .forEach { report.reference(
                    it,
                    if (inImport(it)) "imports" else "names",
                ) }
        }
        return report
    }
}

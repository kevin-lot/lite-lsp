package me.kevinlot.lite.groovy

import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.TokenType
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
class GroovyCorpusTest : GroovyTestCase() {
    /**
     * LITE_GROOVY_CORPUS=<dir:dir>: every Groovy file lexes and parses; prints the share of references resolved.
     * `LITE_GROOVY_TARGETS=<file>` writes every reference with its targets, to compare two versions with `diff`.
     */
    @Test
    fun `corpus`() {
        val dirs = LiteCorpus.dirs("LITE_GROOVY_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(dirs, accept = ::isGroovy)
        val report = CorpusReport("groovy corpus (no JDK, no Gradle or Jenkins DSL)")
        for (f in files) {
            val psi = LiteCorpus.psi(project, f) as? GroovyFile ?: continue
            val unknown = tokens(psi.text).firstOrNull { it.type == TokenType.BAD_CHARACTER }
            report.file(psi, unknown = unknown)
            PsiTreeUtil
                .findChildrenOfAnyType(
                    psi,
                    GroovyNameRef::class.java,
                    GroovyMember::class.java,
                    GroovyType::class.java,
                )
                .filter { !(it is GroovyNameRef && it.isBindingDefinition) }
                .flatMap { it.references.toList() }
                .filterIsInstance<PsiPolyVariantReference>()
                .forEach { report.reference(it) }
        }
        LiteCorpus.writeTargets("LITE_GROOVY_TARGETS", project, files)
        report.check(maxBroken = Percent(2))
    }

    private fun isGroovy(f: File): Boolean {
        return f.extension in setOf("groovy", "gvy", "gradle") || f.name == "Jenkinsfile"
    }
}

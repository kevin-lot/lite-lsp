package me.kevinlot.lite.groovy

import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.TokenType
import com.intellij.psi.util.PsiTreeUtil
import java.io.File
import me.kevinlot.lite.core.LiteCorpus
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
        val started = System.nanoTime()
        val reports = files.mapNotNull { f ->
            val psi = LiteCorpus.psi(project, f) as? GroovyFile ?: return@mapNotNull null
            val unknown = tokens(psi.text)
                .firstOrNull { it.type == TokenType.BAD_CHARACTER }
                ?.let { "${f.path}: unknown character '${it.text}'" }
            val references = PsiTreeUtil
                .findChildrenOfAnyType(psi, GroovyNameRef::class.java, GroovyMember::class.java, GroovyType::class.java)
                .filter { !(it is GroovyNameRef && it.isBindingDefinition) }
                .flatMap { it.references.toList() }
                .filterIsInstance<PsiPolyVariantReference>()
            val missed = references
                .filter { it.multiResolve(false).isEmpty() }
                .map { "${f.name}: ${it.element.text.take(40)}" }
            Report(error = LiteCorpus.firstError(psi) ?: unknown, missed = missed, total = references.size)
        }
        LiteCorpus.writeTargets("LITE_GROOVY_TARGETS", project, files)
        val broken = reports.mapNotNull { it.error }
        val total = reports.sumOf { it.total }
        val missed = reports.flatMap { it.missed }
        val shown = (broken.take(60) + missed.shuffled(java.util.Random(1)).take(80))
            .takeIf { LiteCorpus.show }
            .orEmpty()
        println(
            "groovy corpus in ${(System.nanoTime() - started) / 1_000_000} ms: "
            + "${reports.size - broken.size}/${reports.size} files without errors, "
            + "references ${total - missed.size}/$total resolved (no JDK, no Gradle or Jenkins DSL)\n"
            + shown.joinToString("\n"),
        )
        assertTrue("${broken.size} of ${reports.size} files with errors", broken.size <= reports.size * TOLERATED_ERROR_RATE)
    }

    private fun isGroovy(f: File) = f.extension in setOf("groovy", "gvy", "gradle") || f.name == "Jenkinsfile"

    /** What the corpus run found in one file. */
    private data class Report(
        /** The first parse error or unknown character; null when the file parses. */
        val error: String?,
        /** The references that resolve to nothing, with the file's name. */
        val missed: List<String>,
        /** The number of references. */
        val total: Int,
    )
}

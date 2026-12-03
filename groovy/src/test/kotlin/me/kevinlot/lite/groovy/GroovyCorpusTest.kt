package me.kevinlot.lite.groovy

import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.TokenType
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCorpus
import java.io.File

/** Real files (read-only, optional: the LITE_* variables). */
class GroovyCorpusTest : GroovyTestCase() {
    private fun isGroovy(f: File) = f.extension in setOf("groovy", "gvy", "gradle") || f.name == "Jenkinsfile"

    /**
     * LITE_GROOVY_CORPUS=<dir:dir>: every Groovy file lexes and parses; prints the share of references resolved.
     * `LITE_GROOVY_TARGETS=<file>` writes every reference with its targets, to compare two versions with `diff`.
     */
    fun `test corpus`() {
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
            val missed = references.filter { it.multiResolve(false).isEmpty() }.map { "${f.name}: ${it.element.text.take(40)}" }
            Triple(LiteCorpus.firstError(psi) ?: unknown, references.size, missed)
        }
        LiteCorpus.writeTargets(
            "LITE_GROOVY_TARGETS",
        ) {
            files.flatMap { f ->
                LiteCorpus.psi(project, f)?.let { LiteCorpus.targets(f.path, it) }.orEmpty()
            }
        }
        val broken = reports.mapNotNull { it.first }
        val total = reports.sumOf { it.second }
        val missed = reports.flatMap { it.third }
        val shown = (broken.take(60) + missed.shuffled(java.util.Random(1)).take(80)).takeIf { LiteCorpus.show }.orEmpty()
        println(
            "groovy corpus in ${(System.nanoTime() - started) / 1_000_000} ms: " +
                "${reports.size - broken.size}/${reports.size} files without errors, " +
                "references ${total - missed.size}/$total resolved (no JDK, no Gradle or Jenkins DSL)\n" +
                shown.joinToString("\n"),
        )
        assertTrue("${broken.size} of ${reports.size} files with errors", broken.size <= reports.size * TOLERATED_ERROR_RATE)
    }
}

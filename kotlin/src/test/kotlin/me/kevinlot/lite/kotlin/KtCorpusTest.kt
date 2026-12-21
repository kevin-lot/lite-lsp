package me.kevinlot.lite.kotlin

import com.intellij.psi.PsiManager
import com.intellij.psi.PsiReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase
import java.io.File
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.kotlin.gradle.GradleProjects
import me.kevinlot.lite.kotlin.psi.KtNameReferenceExpression
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class KtCorpusTest : LightJavaCodeInsightFixtureTestCase() {
    /** Highlighting + every reference of real files (LITE_KOTLIN_CORPUS): no exception, bounded time. */
    @Test
    fun `corpus highlighting and resolve`() {
        val dirs = LiteCorpus.dirs("LITE_KOTLIN_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(
            dirs,
            maxBytes = Long.MAX_VALUE,
            skipped = setOf("build", ".gradle", ".git"),
        ) { it.extension == "kt" || it.extension == "kts" }
        var refs = 0
        var resolved = 0
        val start = System.nanoTime()
        for (f in files) {
            myFixture.configureByText(f.name, f.readText())
            myFixture.doHighlighting()
            PsiTreeUtil.processElements(
                myFixture.file,
            ) { e ->
                e
                    .references
                    .forEach { r: PsiReference ->
                        refs++
                        if (r.resolve() != null) resolved++
                    }
                true
            }
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        println("kotlin corpus: ${files.size} files, $resolved/$refs references resolved (isolated files, no classpath), $ms ms")
        assertTrue(ms < 120_000)
    }

    /** LITE_KOTLIN_CORPUS=<dir>: every .kt/.kts below it must parse (read-only). */
    @Test
    fun `corpus parses`() {
        val dirs = LiteCorpus.dirs("LITE_KOTLIN_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(
            dirs,
            maxBytes = Long.MAX_VALUE,
            skipped = setOf("build", ".gradle", "node_modules", ".git"),
        ) { it.extension == "kt" || it.extension == "kts" }
        val broken = files.mapNotNull { f -> LiteCorpus.firstError(LiteCorpus.psi(project, f)!!, f.path) }
        LiteCorpus.writeTargets("LITE_KOTLIN_TARGETS", project, files)
        println("kotlin corpus: ${files.size - broken.size}/${files.size} files without errors\n" + broken.joinToString("\n"))
        assertEmpty(broken)
    }

    override fun getProjectDescriptor(): LightProjectDescriptor = JAVA_21

    /** Dev tool: LITE_KOTLIN_PROJECT=<dir> loads all its .kt files together (read-only) and lists unresolved names. */
    @Test
    fun `whole project`() {
        val dir = System
            .getenv("LITE_KOTLIN_PROJECT")
            ?.let(::File)
            ?: return
        val files = dir
            .walkTopDown()
            .onEnter { it.name !in setOf("build", ".gradle", ".git", "bin") }
            .filter { it.isFile && it.extension == "kt" }
            .toList()
        // Same classpath as the plugin: jars declared by the build script, found in the Gradle cache.
        val gradleHome = File(System.getProperty("user.home"), ".gradle")
        com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess.allowRootAccess(testRootDisposable, gradleHome.path)
        val jars = me.kevinlot.lite.kotlin.gradle.GradleProjects.jarsFor(File(dir, "build.gradle.kts").takeIf { it.isFile })
        jars.forEach { com.intellij.testFramework.PsiTestUtil.addLibrary(module, it.nameWithoutExtension, it.parent, it.name) }
        val added = files.map { myFixture.addFileToProject(it.relativeTo(dir).path, it.readText()) }
        val samples = StringBuilder()
        var total = 0
        val unresolved = mutableMapOf<String, Int>()
        for (f in added) {
            val psi = PsiManager.getInstance(project).findFile(f.virtualFile)!!
            PsiTreeUtil
                .findChildrenOfType(psi, KtNameReferenceExpression::class.java)
                .filter { it.reference != null }
                .forEach { r ->
                    total++
                    if (r.reference?.resolve() == null) {
                        val n = r
                            .referencedName
                            .orEmpty()
                        if (unresolved.merge(n, 1, Int::plus) == 1 && n in (System.getenv("LITE_SHOW") ?: "").split(',')) {
                            val line = psi
                                .text
                                .substring(0, r.textOffset)
                                .count { it == '\n' }
                            samples.append(
                                "  [$n] ${f.name}:${line + 1}: ${psi.text.lines()[line].trim()}  (parent=${r.parent.node.elementType})\n",
                            )
                        }
                    }
                }
        }
        val missing = unresolved
            .values
            .sum()
        println(
            "PROJECT ${dir.name}: ${jars.size} jars, ${files.size} files, ${total - missing}/$total resolved; unresolved: "
            + unresolved.entries.sortedByDescending { it.value }.take(40).joinToString { "${it.key}×${it.value}" }
            + "\nSAMPLES\n"
            + samples,
        )
    }
}

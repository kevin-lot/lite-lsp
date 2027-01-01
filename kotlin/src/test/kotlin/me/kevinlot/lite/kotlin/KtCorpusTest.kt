package me.kevinlot.lite.kotlin

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase
import java.io.File
import me.kevinlot.lite.core.CorpusReport
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.Percent
import me.kevinlot.lite.core.psiOf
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
        val report = CorpusReport("kotlin corpus (isolated files, no classpath)")
        for (f in files) {
            // The fixture gives the same folder to all the files: the report has the real path.
            myFixture.configureByText(f.name, f.readText())
            myFixture.doHighlighting()
            report.file(myFixture.file, f.path)
            PsiTreeUtil
                .collectElements(myFixture.file) { true }
                .flatMap { it.references.toList() }
                .forEach { report.name(
                    it.element,
                    it.resolve() != null,
                    "references",
                    f.path,
                    it.canonicalText,
                ) }
        }
        report.check()
        assertTrue(report.ms < 120_000)
    }

    /** LITE_KOTLIN_CORPUS=<dir>: every .kt/.kts below it must parse (read-only). */
    @Test
    fun `corpus parses`() {
        val dirs = LiteCorpus.dirs("LITE_KOTLIN_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(
            dirs,
            maxBytes = Long.MAX_VALUE,
            skipped = setOf(
                "build",
                ".gradle",
                "node_modules",
                ".git",
            ),
        ) { it.extension == "kt" || it.extension == "kts" }
        val report = CorpusReport("kotlin corpus")
        files.forEach { report.file(LiteCorpus.psi(project, it) ?: error("no code for $it")) }
        LiteCorpus.writeTargets("LITE_KOTLIN_TARGETS", project, files)
        report.check(maxBroken = Percent(0))
    }

    override fun getProjectDescriptor(): LightProjectDescriptor {
        return JAVA_21
    }

    /** Dev tool: LITE_KOTLIN_PROJECT=<dir> loads all its .kt files (read-only), lists unresolved names. */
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
        val gradleHome = File(
            System.getProperty("user.home"),
            ".gradle",
        )
        com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess.allowRootAccess(testRootDisposable, gradleHome.path)
        val jars = GradleProjects.jarsFor(File(dir, "build.gradle.kts").takeIf { it.isFile })
        jars.forEach { com.intellij.testFramework.PsiTestUtil.addLibrary(
            module,
            it.nameWithoutExtension,
            it.parent,
            it.name,
        ) }
        val added = files.map { myFixture.addFileToProject(it.relativeTo(dir).path, it.readText()) }
        LiteCorpus.writeTargets(
            "LITE_KOTLIN_TARGETS",
        ) { added.flatMap { LiteCorpus.targets(
            it.virtualFile.path,
            project.psiOf(it.virtualFile),
        ) } }
        val report = CorpusReport("kotlin project ${dir.name}, ${jars.size} jars")
        for (f in added) {
            val psi = project.psiOf(f.virtualFile)
            report.file(psi)
            PsiTreeUtil
                .findChildrenOfType(
                    psi,
                    KtNameReferenceExpression::class.java,
                )
                .mapNotNull { it.reference }
                .forEach { report.name(
                    it.element,
                    it.resolve() != null,
                    "references",
                    text = it.canonicalText,
                ) }
        }
        report.check()
    }
}

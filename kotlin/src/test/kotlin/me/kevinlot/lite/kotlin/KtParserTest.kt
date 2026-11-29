package me.kevinlot.lite.kotlin

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.core.LiteCorpus

class KtParserTest : BasePlatformTestCase() {

    private fun errors(file: PsiFile): List<String> = PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java).map { err ->
        val line = file.text.substring(0, err.textOffset).count { it == '\n' } + 1
        "${file.name}:$line ${err.errorDescription}"
    }

    fun `test an empty file parses`() {
        listOf("Empty.kt", "empty.gradle.kts").forEach { name ->
            val file = myFixture.configureByText(name, "")
            assertNull(name, com.intellij.psi.util.PsiTreeUtil.findChildOfType(file, com.intellij.psi.PsiErrorElement::class.java))
        }
    }

    fun `test sample parses without errors`() {
        val f = myFixture.configureByText("sample.kt", File("src/test/testData/parser/sample.kt").readText())
        assertEquals(KtFile::class.java, f.javaClass)
        assertEquals("", errors(f).joinToString("\n"))
    }

    fun `test script parses top level statements`() {
        val f = myFixture.configureByText("build.gradle.kts", "plugins { kotlin(\"jvm\") }\nval x = 1\nprintln(x)\n")
        assertEquals("", errors(f).joinToString("\n"))
    }

    /** LITE_KOTLIN_CORPUS=<dir>: every .kt/.kts below it must parse (read-only). */
    fun `test corpus parses`() {
        val dirs = LiteCorpus.dirs("LITE_KOTLIN_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(dirs, skipped = setOf("build", ".gradle", "node_modules", ".git"), maxBytes = Long.MAX_VALUE) { it.extension == "kt" || it.extension == "kts" }
        val broken = files.flatMap { f -> errors(LiteCorpus.psi(project, f)!!).take(1) }
        LiteCorpus.writeTargets("LITE_KOTLIN_TARGETS") { files.flatMap { f -> LiteCorpus.psi(project, f)?.let { LiteCorpus.targets(f.path, it) }.orEmpty() } }
        println("kotlin corpus: ${files.size - broken.size}/${files.size} files without errors\n" + broken.joinToString("\n"))
        assertEmpty(broken)
    }
}

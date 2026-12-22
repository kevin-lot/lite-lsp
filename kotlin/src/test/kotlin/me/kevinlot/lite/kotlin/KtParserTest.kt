package me.kevinlot.lite.kotlin

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class KtParserTest : BasePlatformTestCase() {
    @Test
    fun `an empty file parses`() {
        listOf("Empty.kt", "empty.gradle.kts").forEach { name ->
            val file = myFixture.configureByText(name, "")
            assertNull(name, com.intellij.psi.util.PsiTreeUtil.findChildOfType(file, com.intellij.psi.PsiErrorElement::class.java))
        }
    }

    @Test
    fun `sample parses without errors`() {
        val f = myFixture.configureByText("sample.kt", File("src/test/testData/parser/sample.kt").readText())
        assertEquals(KtFile::class.java, f.javaClass)
        assertEquals("", errors(f).joinToString("\n"))
    }

    @Test
    fun `script parses top level statements`() {
        val f = myFixture.configureByText("build.gradle.kts", "plugins { kotlin(\"jvm\") }\nval x = 1\nprintln(x)\n")
        assertEquals("", errors(f).joinToString("\n"))
    }

    private fun errors(file: PsiFile): List<String> {
        return PsiTreeUtil
            .findChildrenOfType(file, PsiErrorElement::class.java)
            .map { err ->
                val line = file.text.substring(0, err.textOffset).count { it == '\n' } + 1
                "${file.name}:$line ${err.errorDescription}"
            }
    }
}

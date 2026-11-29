package me.kevinlot.lite.rust

import com.intellij.psi.PsiReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/** Colors and editor helpers. */
class RsHighlightingTest : BasePlatformTestCase() {
    /** Highlighting + every reference on 70 real-world files: must not throw, must stay fast. */
    fun `test highlighting and resolve on upstream fixtures`() {
        val files = File("src/test/testData/parser").listFiles { f -> f.extension == "rs" }!!
        val start = System.nanoTime()
        for (f in files) {
            myFixture.configureByText(f.name, f.readText())
            myFixture.doHighlighting()
            PsiTreeUtil.processElements(myFixture.file) { e -> e.references.forEach(PsiReference::resolve); true }
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("too slow: $ms ms", ms < 60_000)
    }
}

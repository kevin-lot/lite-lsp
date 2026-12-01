package me.kevinlot.lite.rust

import com.intellij.psi.PsiReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/** Colors and editor helpers. */
class RsHighlightingTest : BasePlatformTestCase() {
    /** Highlights [file] and resolves every reference in it; returns the time taken, in milliseconds. */
    private fun highlightAndResolve(file: File): Long {
        val start = System.nanoTime()
        myFixture.configureByText(file.name, file.readText())
        myFixture.doHighlighting()
        PsiTreeUtil.processElements(
            myFixture.file,
        ) { e ->
            e.references.forEach(PsiReference::resolve)
            true
        }
        return (System.nanoTime() - start) / 1_000_000
    }

    /**
     * Highlighting + every reference on 72 real-world files: must not throw, and no file may be pathologically slow.
     * Timed per file, after a warm-up file: a total measures the load of the machine (6 s alone, 60 s with every
     * module's tests), a file stuck in a loop or an exponential stays far above [MAX_MS] wherever it runs.
     */
    fun `test highlighting and resolve on upstream fixtures`() {
        val files = File("src/test/testData/parser").listFiles { f -> f.extension == "rs" }!!.sortedBy { it.name }
        highlightAndResolve(files.first())
        val slowest = files.map { it.name to highlightAndResolve(it) }.maxBy { it.second }
        assertTrue("too slow: ${slowest.first} in ${slowest.second} ms", slowest.second < MAX_MS)
    }

    private companion object {
        /** About 30 times the slowest file on a quiet machine (~0.3 s). */
        const val MAX_MS = 10_000L
    }
}

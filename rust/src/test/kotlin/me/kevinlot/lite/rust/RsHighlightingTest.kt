package me.kevinlot.lite.rust

import com.intellij.psi.PsiReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.core.annotated
import me.kevinlot.lite.core.cpuTime
import me.kevinlot.lite.rust.ide.RsColors
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors and editor helpers. */
@RunWith(JUnit4::class)
class RsHighlightingTest : BasePlatformTestCase() {
    private companion object {
        /** About 30 times the slowest file on a quiet machine (~0.3 s). */
        const val MAX_MS = 10_000L
    }

    @Test
    fun `color keys keep their saved name`() {
        assertEquals(
            "RS_KEYWORD",
            RsColors.KEYWORD.externalName,
        )
    }

    /**
     * Highlighting and every reference on the examples: no throw, no slow file. CPU time of the thread, after a warm-up
     * file. Wall time grows with the load of the machine; a loop or an exponential stays far above [MAX_MS] anywhere.
     */
    @Test
    fun `highlighting and resolve on the examples`() {
        val files = File("src/test/testData/parser")
            .listFiles { f -> f.extension == "rs" }
            .orEmpty()
            .sortedBy { it.name }
        highlightAndResolve(files.first())
        val times = files.associate { it.name to highlightAndResolve(it) }
        val (name, millis) = times.maxBy { it.value }
        assertTrue(
            "too slow: $name in $millis ms",
            millis < MAX_MS,
        )
    }

    /** They are names for the lexer: the same words stay names elsewhere. */
    @Test
    fun `words that are keywords only at some places are colored`() {
        val code = """
            union U { a: u8 }
            async fn f(a: &dyn T) { async move {}; async { }; async |b| b; &raw const c; try { }; }
            fn g(union: u8, dyn: u8) { union; raw; }
        """.trimIndent()
        assertEquals(
            listOf(
                "union",
                "async",
                "dyn",
                "async",
                "async",
                "async",
                "raw",
                "try",
            ),
            myFixture
                .annotated("a.rs", code, "RS_")
                .split(" ")
                .filter { it.endsWith(":KEYWORD") }
                .map { it.substringBefore(":") },
        )
    }

    /** Highlights [file] and resolves every reference in it; returns the CPU time of this thread, in milliseconds. */
    @IgnorableReturnValue
    private fun highlightAndResolve(file: File): Long {
        return cpuTime {
            myFixture.configureByText(file.name, file.readText())
            myFixture.doHighlighting()
            PsiTreeUtil.processElements(
                myFixture.file,
            ) { e ->
                e
                    .references
                    .forEach(PsiReference::resolve)
                true
            }
        }
    }
}

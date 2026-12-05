package me.kevinlot.lite.scala

import com.intellij.openapi.application.ReadAction
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil

/** The proofs of the Scala findings of SECURITY-REPORT.md. */
class ScalaSecurityTest : ScalaTestCase() {
    /** S26: the parser recurses once per level: 1 000 nested parentheses or links of a chain overflow the stack. */
    fun `test deep nesting does not overflow the stack`() {
        val errors = DEEP.mapValues { (name, text) ->
            runCatching {
                val file = myFixture.configureByText("$name.scala", text)
                PsiTreeUtil.collectElements(file) { true }
                myFixture.doHighlighting()
            }
                .exceptionOrNull()
                ?.javaClass
                ?.simpleName
        }
        assertEquals(emptyMap<String, String>(), errors.filterValues { it != null })
    }

    /**
     * S26: the limit of nested levels leaves a margin. Before the JIT compiles the parser, each level of parentheses
     * takes about 2 KB of stack: 500 levels took the 1 MB of the UI thread. A small stack makes the test the same on
     * each run.
     */
    fun `test deep nesting parses on a small stack`() {
        val errors = DEEP.mapValues { (name, text) ->
            var error: Throwable? = null
            val parse = Runnable {
                runCatching {
                    ReadAction.run<Throwable> {
                        val file = PsiFileFactory.getInstance(project).createFileFromText("$name.scala", ScalaLanguage, text)
                        PsiTreeUtil.collectElements(file) { true }
                    }
                }
                    .onFailure { error = it }
            }
            val thread = Thread(null, parse, "parse", SMALL_STACK)
            thread.start()
            thread.join()
            error?.javaClass?.simpleName
        }
        assertEquals(emptyMap<String, String>(), errors.filterValues { it != null })
    }

    private companion object {
        const val SMALL_STACK = 512 * 1024L
        val DEEP = 2_000.let { n ->
            mapOf(
                "chain" to "val a = b" + ".c".repeat(n) + "\n",
                "parentheses" to "val a = " + "(".repeat(n) + "1" + ")".repeat(n) + "\n",
                "types" to "val a: " + "A[".repeat(n) + "B" + "]".repeat(n) + " = null\n",
                "unclosed" to "f(".repeat(n) + "\n",
            )
        }
    }
}

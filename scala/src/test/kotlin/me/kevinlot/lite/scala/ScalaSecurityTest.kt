package me.kevinlot.lite.scala

import com.intellij.psi.util.PsiTreeUtil

/** The proofs of the Scala findings of SECURITY-REPORT.md. */
class ScalaSecurityTest : ScalaTestCase() {
    /** S26: the parser recurses once per level: 1 000 nested parentheses or links of a chain overflow the stack. */
    fun `test deep nesting does not overflow the stack`() {
        val n = 2_000
        val texts = mapOf(
            "chain" to "val a = b" + ".c".repeat(n) + "\n",
            "parentheses" to "val a = " + "(".repeat(n) + "1" + ")".repeat(n) + "\n",
            "types" to "val a: " + "A[".repeat(n) + "B" + "]".repeat(n) + " = null\n",
            "unclosed" to "f(".repeat(n) + "\n",
        )
        val errors = texts.mapValues { (name, text) ->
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
}

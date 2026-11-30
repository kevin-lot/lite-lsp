package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.test.KtLintAssertThat.Companion.assertThatRule
import com.pinterest.ktlint.test.LintViolation
import org.junit.jupiter.api.Test

class StandardIndentRuleTest {
    private val assertThatRule = assertThatRule { StandardIndentRule() }

    @Test
    fun `ktlint's indent is kept elsewhere`() {
        assertThatRule("fun f() {\n  val a = 1\n}\n")
            .hasLintViolation(2, 1, "Unexpected indentation (2) (should be 4)")
            .isFormattedAs("fun f() {\n    val a = 1\n}\n")
    }

    @Test
    fun `an elvis jump is at the indent of its first line`() {
        assertThatRule("fun f() {\n    first()\n    ?:\n    second(\n        2,\n    )\n}\n").hasNoLintViolations()
    }

    @Test
    fun `an elvis jump at ktlint's continuation indent comes back one level`() {
        val code = "fun f() {\n    first()\n        ?:\n        second(\n            2,\n        )\n}\n"
        assertThatRule(code)
            .hasLintViolations(
                LintViolation(3, 1, "Unexpected indentation (8) (should be 4)"),
                LintViolation(4, 1, "Unexpected indentation (8) (should be 4)"),
                LintViolation(5, 1, "Unexpected indentation (12) (should be 8)"),
                LintViolation(6, 1, "Unexpected indentation (8) (should be 4)"),
            )
            .isFormattedAs("fun f() {\n    first()\n    ?:\n    second(\n        2,\n    )\n}\n")
    }

    @Test
    fun `a chain of elvis jumps is at one indent`() {
        assertThatRule("fun f() {\n    val a =\n        first()\n        ?:\n        second()\n        ?:\n        third()\n}\n")
            .hasNoLintViolations()
    }
}

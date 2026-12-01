package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.test.KtLintAssertThat.Companion.assertThatRule
import org.junit.jupiter.api.Test

class BinaryExpressionRuleTest {
    private val assertThatRule = assertThatRule { BinaryExpressionRule() }

    private val join = "Expression fits on one line: join it"

    private val jump = "Elvis over several lines: `?:` alone on its line, between its operands"

    @Test
    fun `an expression on one line is kept`() {
        assertThatRule("val a = b == c && d ?: e\n").hasNoLintViolations()
    }

    @Test
    fun `a wrapped expression that fits is joined`() {
        assertThatRule("val a =\n    b ==\n        c &&\n        d\n")
            .hasLintViolation(2, 5, join)
            .isFormattedAs("val a =\n    b == c && d\n")
    }

    @Test
    fun `a condition counts the closing parenthesis that would come back to its line`() {
        val code = "fun f() {\n    if (aaaa &&\n        bbbb\n    ) {\n        g()\n    }\n}\n"
        assertThatRule(code).withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 22).hasNoLintViolations()
        assertThatRule(code)
            .withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 23)
            .hasLintViolation(2, 9, join)
            .isFormattedAs("fun f() {\n    if (aaaa && bbbb\n    ) {\n        g()\n    }\n}\n")
    }

    @Test
    fun `an expression with a comment or an operand over several lines is kept`() {
        assertThatRule("val a =\n    b && // why\n        c\n").hasNoLintViolations()
        assertThatRule("val a =\n    b &&\n        f(\n            c,\n        )\n").hasNoLintViolations()
    }

    @Test
    fun `an elvis that does not fit is a jump`() {
        val code = "fun f() {\n    val a = first(1) ?: second(2)\n}\n"
        assertThatRule(code)
            .withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 30)
            .hasLintViolation(2, 22, jump)
            .isFormattedAs("fun f() {\n    val a = first(1)\n    ?:\n    second(2)\n}\n")
    }

    @Test
    fun `an elvis whose operand runs over several lines is a jump`() {
        val code = "fun f() {\n    first(\n        1,\n    ) ?: second(2)\n}\n"
        assertThatRule(code)
            .hasLintViolation(4, 7, jump)
            .isFormattedAs("fun f() {\n    first(\n        1,\n    )\n    ?:\n    second(2)\n}\n")
    }

    @Test
    fun `an elvis jump is kept`() {
        assertThatRule("fun f() {\n    first(\n        1,\n    )\n    ?:\n    second(2)\n}\n").hasNoLintViolations()
    }

    @Test
    fun `an assignment is not an operator`() {
        assertThatRule("fun f() {\n    a =\n        b\n}\n").hasNoLintViolations()
    }
}

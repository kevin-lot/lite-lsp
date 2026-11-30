package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.test.KtLintAssertThat.Companion.assertThatRule
import org.junit.jupiter.api.Test

class WhenEntryRuleTest {
    private val assertThatRule = assertThatRule { WhenEntryRule() }

    private val toArrowLine = "Branch fits on the line of its `->`: move it there"

    private val toBlock = "Branch does not fit on the line of its `->`: use a block"

    private val toExpression = "Block of a single expression that fits on the line of its `->`: drop the braces"

    @Test
    fun `branches on their arrow line and blocks of several statements are kept`() {
        val code =
            "fun f(x: Int) {\n    when (x) {\n        1 -> print(1)\n        else -> {\n            print(2)\n            print(3)\n" +
                "        }\n    }\n}\n"
        assertThatRule(code).hasNoLintViolations()
    }

    @Test
    fun `a block of a single expression that fits loses its braces`() {
        val code = "fun f(x: Int) = when (x) {\n    1 -> {\n        null\n    }\n    else -> x\n}\n"
        assertThatRule(code)
            .hasLintViolation(2, 10, toExpression)
            .isFormattedAs("fun f(x: Int) = when (x) {\n    1 -> null\n    else -> x\n}\n")
    }

    @Test
    fun `a block with a comment or a declaration is kept`() {
        assertThatRule("fun f(x: Int) {\n    when (x) {\n        1 -> {\n            // why\n            print(1)\n        }\n    }\n}\n")
            .hasNoLintViolations()
        assertThatRule("fun f(x: Int) {\n    when (x) {\n        1 -> {\n            val a = 1\n        }\n    }\n}\n")
            .hasNoLintViolations()
    }

    @Test
    fun `a branch after its arrow that fits moves to the arrow line`() {
        assertThatRule("fun f(x: Int) = when (x) {\n    1 ->\n        null\n    else -> x\n}\n")
            .hasLintViolation(3, 9, toArrowLine)
            .isFormattedAs("fun f(x: Int) = when (x) {\n    1 -> null\n    else -> x\n}\n")
    }

    @Test
    fun `a branch over several lines becomes a block, one indent deeper`() {
        val code = "fun f(x: Int) = when (x) {\n    1 -> first()\n        ?: second()\n    else -> x\n}\n"
        val formatted = "fun f(x: Int) = when (x) {\n    1 -> {\n        first()\n            ?: second()\n    }\n    else -> x\n}\n"
        assertThatRule(code).hasLintViolation(2, 10, toBlock).isFormattedAs(formatted)
    }

    @Test
    fun `a branch too long for its line becomes a block`() {
        assertThatRule("fun f(x: Int) = when (x) {\n    1 -> compute(1, 2)\n    else -> x\n}\n")
            .withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 20)
            .hasLintViolation(2, 10, toBlock)
            .isFormattedAs("fun f(x: Int) = when (x) {\n    1 -> {\n        compute(1, 2)\n    }\n    else -> x\n}\n")
    }

    @Test
    fun `branches follow each other without a blank line`() {
        val code = "fun f(x: Int) = when (x) {\n    1 -> 2\n\n    else -> 3\n}\n"
        assertThatRule(code)
            .hasLintViolation(4, 5, "No blank line between the branches of a `when`")
            .isFormattedAs("fun f(x: Int) = when (x) {\n    1 -> 2\n    else -> 3\n}\n")
    }
}

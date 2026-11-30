package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.test.KtLintAssertThat.Companion.assertThatRule
import org.junit.jupiter.api.Test

class ExpressionBodyRuleTest {
    private val assertThatRule = assertThatRule { ExpressionBodyRule() }

    private val message = "Expression body does not fit on one line: use a block with a return"

    private val toEqLine = "Expression body fits on the line of its `=`: move it there"

    private val toExpression = "A block of a single return (or a test's single call) that fits is an expression body"

    @Test
    fun `a body on one line is kept`() {
        assertThatRule("fun f(): Int = compute(1, 2)\n").hasNoLintViolations()
    }

    @Test
    fun `a block of several statements is kept`() {
        assertThatRule("fun f(): Int {\n    val a = compute(1, 2)\n    return a\n}\n").hasNoLintViolations()
    }

    @Test
    fun `a block of a single return that fits becomes an expression body`() {
        assertThatRule("fun f(): Int {\n    return compute(1, 2)\n}\n")
            .hasLintViolation(1, 14, toExpression)
            .isFormattedAs("fun f(): Int = compute(1, 2)\n")
    }

    @Test
    fun `a block of a single return too long for the line is kept`() {
        assertThatRule("fun f(): Int {\n    return compute(1, 2)\n}\n")
            .withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 20)
            .hasNoLintViolations()
    }

    @Test
    fun `a block with a comment or a return inside a lambda is kept`() {
        assertThatRule("fun f(): Int {\n    // why\n    return compute(1, 2)\n}\n").hasNoLintViolations()
        assertThatRule("fun f(): Int {\n    return items.firstOrNull { return 0 } ?: 1\n}\n").hasNoLintViolations()
    }

    @Test
    fun `a block of a single when becomes an expression body from the = line`() {
        val code = "fun f(x: Int): Int {\n    return when (x) {\n        1 -> 2\n        else -> 3\n    }\n}\n"
        assertThatRule(code)
            .hasLintViolation(1, 20, toExpression)
            .isFormattedAs("fun f(x: Int): Int = when (x) {\n    1 -> 2\n    else -> 3\n}\n")
    }

    @Test
    fun `a test's block of a single call becomes an expression body`() {
        val code = "class T {\n    fun `test a thing`() {\n        check(\n            a,\n        )\n    }\n}\n"
        assertThatRule(code)
            .hasLintViolation(2, 26, toExpression)
            .isFormattedAs("class T {\n    fun `test a thing`() = check(\n        a,\n    )\n}\n")
    }

    @Test
    fun `a body after its = that fits moves to the = line`() {
        assertThatRule("fun f(): Int =\n    compute(1, 2)\n")
            .hasLintViolation(1, 14, toEqLine)
            .isFormattedAs("fun f(): Int = compute(1, 2)\n")
    }

    @Test
    fun `a body after its = that does not fit becomes a block`() {
        assertThatRule("fun f(): Int =\n    compute(1, 2)\n")
            .withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 20)
            .hasLintViolation(1, 14, message)
            .isFormattedAs("fun f(): Int {\n    return compute(1, 2)\n}\n")
    }

    @Test
    fun `a chain from the = line becomes a block, one indent deeper`() {
        val code = "class A {\n    fun f(): List<Int> = items\n        .filter { it > 0 }\n        .sorted()\n}\n"
        val formatted = "class A {\n    fun f(): List<Int> {\n        return items\n" +
            "            .filter { it > 0 }\n            .sorted()\n    }\n}\n"
        assertThatRule(code).hasLintViolation(2, 24, message).isFormattedAs(formatted)
    }

    @Test
    fun `a body too long for its line becomes a block`() {
        assertThatRule("fun f(): Int = compute(1, 2)\n")
            .withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 20)
            .hasLintViolation(1, 14, message)
            .isFormattedAs("fun f(): Int {\n    return compute(1, 2)\n}\n")
    }

    @Test
    fun `a test runs over several lines from its = line`() {
        assertThatRule("class T {\n    fun `test a thing`() = check(\n        a,\n    )\n}\n").hasNoLintViolations()
    }

    @Test
    fun `a test too long for the = line becomes a block holding the call`() {
        val code = "class T {\n    fun `test a thing`() =\n        check(a, b)\n}\n"
        assertThatRule(code)
            .withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 30)
            .hasLintViolation(2, 26, message)
            .isFormattedAs("class T {\n    fun `test a thing`() {\n        check(a, b)\n    }\n}\n")
    }

    @Test
    fun `a when runs over several lines from its = line`() {
        assertThatRule("fun f(x: Int): Int = when (x) {\n    1 -> 2\n    else -> 3\n}\n").hasNoLintViolations()
    }

    @Test
    fun `a when starting after its = moves to the = line`() {
        val code = "fun f(x: Int): Int =\n    when (x) {\n        1 -> 2\n        else -> 3\n    }\n"
        assertThatRule(code)
            .hasLintViolation(1, 20, toEqLine)
            .isFormattedAs("fun f(x: Int): Int = when (x) {\n    1 -> 2\n    else -> 3\n}\n")
    }

    @Test
    fun `a function without its return type is reported only`() {
        val code = "fun f() = items\n    .filter { it > 0 }\n"
        assertThatRule(code).hasLintViolationWithoutAutoCorrect(1, 9, "$message (declare its return type to have it corrected)")
    }
}

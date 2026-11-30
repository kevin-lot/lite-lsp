package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.test.KtLintAssertThat.Companion.assertThatRule
import org.junit.jupiter.api.Test

class NoElseRuleTest {
    private val assertThatRule = assertThatRule { NoElseRule() }

    private val message = "No `else` after an `if` statement: leave early in the `if` branch, then the main path"

    @Test
    fun `an if used as a value keeps its else`() {
        assertThatRule("fun f(a: Boolean) {\n    val x = if (a) 1 else 2\n    print(x)\n}\n").hasNoLintViolations()
        assertThatRule("val f = { a: Boolean ->\n    if (a) 1 else 2\n}\n").hasNoLintViolations()
    }

    @Test
    fun `an else after a branch that returns is dropped`() {
        val code = "fun f(a: Boolean) {\n    if (a) {\n        print(1)\n        return\n" +
            "    } else {\n        print(2)\n        print(3)\n    }\n}\n"
        val formatted = "fun f(a: Boolean) {\n    if (a) {\n        print(1)\n        return\n    }\n    print(2)\n    print(3)\n}\n"
        assertThatRule(code).hasLintViolation(5, 7, message).isFormattedAs(formatted)
    }

    @Test
    fun `an else if after a branch that continues becomes the next if`() {
        val code = "fun f() {\n    for (x in xs) {\n        if (x > 0) continue else if (x < 0) print(x)\n    }\n}\n"
        val formatted = "fun f() {\n    for (x in xs) {\n        if (x > 0) continue\n        if (x < 0) print(x)\n    }\n}\n"
        assertThatRule(code).hasLintViolation(3, 29, message).isFormattedAs(formatted)
    }

    @Test
    fun `an else after a branch that does not leave is reported only`() {
        val code = "fun f(a: Boolean) {\n    if (a) print(1) else print(2)\n}\n"
        assertThatRule(code).hasLintViolationWithoutAutoCorrect(2, 21, "$message (the `if` branch does not leave: restructure it)")
    }
}

package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.test.KtLintAssertThat.Companion.assertThatRule
import org.junit.jupiter.api.Test

class ArgumentListRuleTest {
    private val assertThatRule = assertThatRule { ArgumentListRule() }

    private val wrap = "Arguments before a lambda over several lines: one per line"

    private val join = "Arguments fit on the line of the call: join them"

    @Test
    fun `arguments on one line and a lambda on one line are kept`() {
        assertThatRule("val a = find(this, 1) { it.isValid }\n").hasNoLintViolations()
    }

    @Test
    fun `arguments before a lambda over several lines are one per line`() {
        val code = "fun f() {\n    find(this, 1) {\n        it.isValid\n    }\n}\n"
        val formatted = "fun f() {\n    find(\n        this,\n        1\n    ) {\n        it.isValid\n    }\n}\n"
        assertThatRule(code).hasLintViolation(2, 9, wrap).isFormattedAs(formatted)
    }

    @Test
    fun `arguments already one per line before a lambda are kept`() {
        assertThatRule("fun f() {\n    find(\n        this,\n    ) {\n        it.isValid\n    }\n}\n").hasNoLintViolations()
    }

    @Test
    fun `a call inside a string is left as written`() {
        assertThatRule("val a = \"${'$'}{f(\n    1,\n)} ${'$'}{g(1) {\n    it\n}}\"\n").hasNoLintViolations()
    }

    @Test
    fun `a lambda without arguments is kept`() {
        assertThatRule("fun f() {\n    items.forEach {\n        print(it)\n    }\n}\n").hasNoLintViolations()
    }

    @Test
    fun `wrapped arguments that fit are joined, without their trailing comma`() {
        assertThatRule("val a = listOf(\n    1,\n    2,\n)\n").hasLintViolation(1, 15, join).isFormattedAs("val a = listOf(1, 2)\n")
    }

    @Test
    fun `a call inside an argument is joined first`() {
        assertThatRule("val a = listOf(\n    f(\n        1,\n    ),\n)\n")
            .hasLintViolation(2, 6, join)
            .isFormattedAs("val a = listOf(f(1))\n")
    }

    @Test
    fun `wrapped arguments that do not fit are kept`() {
        assertThatRule("val a = listOf(\n    1,\n    2,\n)\n")
            .withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 15)
            .hasNoLintViolations()
    }

    @Test
    fun `arguments with a comment or over several lines are kept`() {
        assertThatRule("val a = listOf(\n    1, // one\n    2,\n)\n").hasNoLintViolations()
        assertThatRule("val a = listOf(\n    { x ->\n        x\n    },\n)\n").hasNoLintViolations()
    }
}

package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.test.KtLintAssertThat.Companion.assertThatRule
import org.junit.jupiter.api.Test

class ChainWrappingRuleTest {
    private val assertThatRule = assertThatRule { ChainWrappingRule() }

    private val wrap = "Chain does not fit on one line: every `.` starts a line, from the first one after the root"

    private val join = "Chain fits on one line: join it"

    private val foldRoot = "Lambda of a single statement fits on the line of the root of the chain: fold it"

    @Test
    fun `the lambda of the root is folded when it fits on its line`() {
        val code = "fun f() {\n    val a = guarded {\n        g(1)\n    }\n        .ifEmpty { h() }\n}\n"
        assertThatRule(code)
            .withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 40)
            .hasLintViolation(2, 21, foldRoot)
            .isFormattedAs("fun f() {\n    val a = guarded { g(1) }\n        .ifEmpty { h() }\n}\n")
    }

    @Test
    fun `the lambda of the root is kept when it does not fit on its line`() {
        val code = "fun f() {\n    val a = guarded {\n        g(1)\n    }\n        .ifEmpty { h() }\n}\n"
        assertThatRule(code).withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 24).hasNoLintViolations()
    }

    @Test
    fun `the lambda of the root is kept when it holds two statements`() {
        val code = "fun f() {\n    val a = guarded {\n        g(1)\n        g(2)\n    }\n        .ifEmpty { h() }\n}\n"
        assertThatRule(code).withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 40).hasNoLintViolations()
    }

    @Test
    fun `a chain on one line is kept`() {
        assertThatRule("val a = file.containingDirectory?.files.orEmpty()\n").hasNoLintViolations()
    }

    @Test
    fun `a chain too long wraps every link, from the first one after the root`() {
        val code = "fun f() {\n    val a = file.containingDirectory?.files.orEmpty()\n}\n"
        val formatted = "fun f() {\n    val a = file\n        .containingDirectory\n        ?.files\n        .orEmpty()\n}\n"
        assertThatRule(code).withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 40).hasLintViolation(2, 17, wrap).isFormattedAs(formatted)
    }

    @Test
    fun `a chain half wrapped wraps every link`() {
        val code = "fun f() {\n    val a = file.containingDirectory\n        ?.files\n        .orEmpty()\n}\n"
        val formatted = "fun f() {\n    val a = file\n        .containingDirectory\n        ?.files\n        .orEmpty()\n}\n"
        assertThatRule(code).withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 40).hasLintViolation(2, 17, wrap).isFormattedAs(formatted)
    }

    @Test
    fun `a wrapped chain that fits is joined`() {
        assertThatRule("fun f() {\n    val a = file\n        .parent\n        .name\n}\n")
            .hasLintViolation(3, 9, join)
            .isFormattedAs("fun f() {\n    val a = file.parent.name\n}\n")
    }

    @Test
    fun `a wrapped chain that does not fit is kept`() {
        val code = "fun f() {\n    val a = file\n        .containingDirectory\n        ?.files\n        .orEmpty()\n}\n"
        assertThatRule(code).withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 40).hasNoLintViolations()
    }

    @Test
    fun `the last link may run over several lines`() {
        assertThatRule("fun f() {\n    items.filter { it > 0 }.forEach { x ->\n        print(x)\n    }\n}\n").hasNoLintViolations()
    }

    @Test
    fun `a link after a multi-line lambda starts a line, and the others too`() {
        val code = "fun f() {\n    items.filter {\n        print(it)\n        it > 0\n    }.map { it }\n}\n"
        val formatted = "fun f() {\n    items\n        .filter {\n        print(it)\n        it > 0\n    }\n        .map { it }\n}\n"
        assertThatRule(code).hasLintViolation(2, 10, wrap).isFormattedAs(formatted)
    }

    @Test
    fun `a chain that fits once its lambdas are folded is joined`() {
        assertThatRule("fun f() {\n    items.filter {\n        it > 0\n    }.map { it }\n}\n")
            .hasLintViolation(2, 10, join)
            .isFormattedAs("fun f() {\n    items.filter { it > 0 }.map { it }\n}\n")
    }

    @Test
    fun `a lambda of a wrapped chain is folded on the line of its link`() {
        val code = "fun f() {\n    val a = file\n        .children\n" +
            "        .filter { x ->\n            x.isValid\n        }\n        .orEmpty()\n}\n"
        val formatted = "fun f() {\n    val a = file\n        .children\n        .filter { x -> x.isValid }\n        .orEmpty()\n}\n"
        assertThatRule(code)
            .withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 40)
            .hasLintViolation(4, 17, "Lambda of a single statement fits on the line of its link: fold it")
            .isFormattedAs(formatted)
    }

    @Test
    fun `a link after a multi-line root starts a line`() {
        val code = "fun f() {\n    listOf(\n        1,\n    ).map { it }\n}\n"
        val formatted = "fun f() {\n    listOf(\n        1,\n    )\n        .map { it }\n}\n"
        assertThatRule(code).hasLintViolation(4, 6, wrap).isFormattedAs(formatted)
    }

    @Test
    fun `a package-qualified name is one root`() {
        val code = "fun f() {\n    val a = com.intellij.psi.PsiManager.getInstance(project).findFile(file)\n}\n"
        val formatted = "fun f() {\n    val a = com.intellij.psi.PsiManager\n        .getInstance(project)\n        .findFile(file)\n}\n"
        assertThatRule(code).withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 50).hasLintViolation(2, 40, wrap).isFormattedAs(formatted)
    }

    @Test
    fun `a multi-line string keeps its link on its closing line`() {
        assertThatRule("val a =\n    \"\"\"\n    x\n    \"\"\".trimIndent()\n").hasNoLintViolations()
    }

    @Test
    fun `imports and packages are left as written`() {
        val code = "package me.kevinlot.lite.ktlint\n\nimport com.pinterest.ktlint.rule.engine.core.api.RuleId\n"
        assertThatRule(code).withEditorConfigOverride(MAX_LINE_LENGTH_PROPERTY to 20).hasNoLintViolations()
    }
}

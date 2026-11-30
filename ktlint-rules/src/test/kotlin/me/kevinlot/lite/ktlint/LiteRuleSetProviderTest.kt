package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.api.Code
import com.pinterest.ktlint.rule.engine.api.KtLintRuleEngine
import com.pinterest.ktlint.ruleset.standard.StandardRuleSetProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** As `ktlint --ruleset … --format` runs them: every standard rule and the project's, its .editorconfig, a test file. */
class LiteRuleSetProviderTest {
    @TempDir
    lateinit var dir: Path

    private val rules = StandardRuleSetProvider().getRuleProviders() + LiteRuleSetProvider().getRuleProviders()

    private fun format(code: String): String {
        Files.copy(Path.of("../.editorconfig"), dir.resolve(".editorconfig"))
        val file = dir.resolve("src/test/kotlin/T.kt")
        Files.createDirectories(file.parent)
        Files.writeString(file, code)
        val formatted = KtLintRuleEngine(ruleProviders = rules).format(Code.fromFile(file.toFile())) { _, _ -> }
        Files.writeString(file, formatted)
        val again = KtLintRuleEngine(ruleProviders = rules).format(Code.fromFile(file.toFile())) { _, _ -> }
        assertEquals(formatted, again, "a second run changes nothing")
        return formatted
    }

    @Test
    fun `a test too long for its = line keeps its call in a block`() {
        val call = "resolve.check(foo, descriptor(\"<extensions><x implementationClass=\\\"me.x.<ref>Foo\\\"/></extensions>\"))"
        val name = "`test a class written in full, among the sources`"
        assertEquals("class T {\n    fun $name() {\n        $call\n    }\n}\n", format("class T {\n    fun $name() =\n        $call\n}\n"))
    }

    @Test
    fun `the rules settle together`() {
        val long = "a".repeat(60)
        val code = "class T {\n    fun f(x: Int): List<Int> {\n        return items.filter { it > x }.map { it * 2 }.sortedBy { it }" +
            ".distinct().take($long.length)\n    }\n\n    fun g(a: Boolean) {\n        if (a) {\n            return\n        } else {\n" +
            "            print(1)\n        }\n    }\n}\n"
        val expected = "class T {\n    fun f(x: Int): List<Int> {\n        return items\n            .filter { it > x }\n" +
            "            .map { it * 2 }\n            .sortedBy { it }\n            .distinct()\n" +
            "            .take($long.length)\n    }\n\n" +
            "    fun g(a: Boolean) {\n        if (a) {\n            return\n        }\n        print(1)\n    }\n}\n"
        assertEquals(expected, format(code))
    }

    /** The form asked for: no break at `==`, `?:` a jump, the lambda lined up with the arguments before it. */
    @Test
    fun `an elvis jump with a lambda`() {
        val code = "class T {\n    fun f(): PsiElement? {\n        val found = when {\n            a -> null\n\n            b -> {\n" +
            "                PsiTreeUtil.getParentOfType(this, PyFunction::class.java, true)\n" +
            "                    ?: PsiTreeUtil.findFirstParent(this) {\n                        it.node?.elementType ==\n" +
            "                            me.kevinlot.lite.python.upstream.PyElementTypes.LAMBDA_EXPRESSION\n" +
            "                    }\n            }\n\n            else -> null\n        }\n        return found\n    }\n}\n"
        val expected = "class T {\n    fun f(): PsiElement? {\n        val found = when {\n            a -> null\n            b -> {\n" +
            "                PsiTreeUtil.getParentOfType(this, PyFunction::class.java, true)\n                ?:\n" +
            "                PsiTreeUtil.findFirstParent(\n                    this,\n                ) {\n" +
            "                    it.node?.elementType == me.kevinlot.lite.python.upstream.PyElementTypes.LAMBDA_EXPRESSION\n" +
            "                }\n            }\n            else -> null\n        }\n        return found\n    }\n}\n"
        assertEquals(expected, format(code))
    }
}

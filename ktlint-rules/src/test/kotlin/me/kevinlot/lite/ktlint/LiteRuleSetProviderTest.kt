package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.api.Code
import com.pinterest.ktlint.rule.engine.api.KtLintRuleEngine
import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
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
        val formatted = KtLintRuleEngine(ruleProviders = rules).format(
            Code.fromFile(file.toFile()),
        ) {
            AutocorrectDecision.ALLOW_AUTOCORRECT
        }
        Files.writeString(file, formatted)
        val again = KtLintRuleEngine(ruleProviders = rules).format(Code.fromFile(file.toFile())) { AutocorrectDecision.ALLOW_AUTOCORRECT }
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

    /** A line of a raw string is the string's: a call in its `${'$'}{…}` is not wrapped, however long the line. */
    @Test
    fun `a call inside a long line of a raw string is left as written`() {
        val css =
            "body { font-family: 'Inter'; font-size: ${'$'}{pt(size)}pt; color: ${'$'}{hex(fg)}; background-color: ${'$'}{hex(bg)}; " +
                "margin: 12px 24px; padding: 0; }"
        val code = "class T {\n    fun css(size: Int): String {\n        return \"\"\"\n            $css\n" +
            "            \"\"\".trimIndent()\n    }\n}\n"
        assertEquals(code, format(code))
    }

    /** The root's lambda is folded first; the chain, then on one line, is joined. */
    @Test
    fun `the lambda of the root of a chain`() {
        val body = "RsTypes.typeTargets(target.child(RS_TYPES)).flatMap { member(it, name, ns) }"
        val code = "class T {\n    fun f() {\n        guarded {\n            $body\n        }\n" +
            "            .ifEmpty { associated(target, name) }\n    }\n}\n"
        val expected = "class T {\n    fun f() {\n        guarded { $body }.ifEmpty { associated(target, name) }\n    }\n}\n"
        assertEquals(expected, format(code))
    }

    /** Reindenting a line replaces its white space: the jump's lines are reindented once, not once more. */
    @Test
    fun `an elvis jump in a lambda of a wrapped chain`() {
        val code = "class B {\n    fun f(): List<PsiElement> {\n        imports.star.flatMap { fq ->\n" +
            "            KtJava.findClass(place, fq)?.let { namespaceMember(Namespace.Decl(it), name, place, call) }\n" +
            "                ?: namespaceMember(Namespace.Pkg(fq), name, place, call)\n" +
            "        }.filter { ok(it) || it is PsiMethod }.takeIf { it.isNotEmpty() }?.let { return it }\n" +
            "        return emptyList()\n    }\n}\n"
        val expected = "class B {\n    fun f(): List<PsiElement> {\n        imports\n            .star\n            .flatMap { fq ->\n" +
            "                KtJava.findClass(place, fq)?.let { namespaceMember(Namespace.Decl(it), name, place, call) }\n" +
            "                ?:\n                namespaceMember(Namespace.Pkg(fq), name, place, call)\n            }\n" +
            "            .filter { ok(it) || it is PsiMethod }\n            .takeIf { it.isNotEmpty() }\n" +
            "            ?.let { return it }\n" +
            "        return emptyList()\n    }\n}\n"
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

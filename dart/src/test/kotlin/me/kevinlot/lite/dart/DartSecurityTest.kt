package me.kevinlot.lite.dart

import com.intellij.psi.PsiFileFactory
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.cpuTime
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile file must not freeze the IDE or overflow the stack. */
@RunWith(JUnit4::class)
class DartSecurityTest : DartTestCase() {
    private companion object {
        val OPENINGS = listOf(
            "!",
            "\"\${",
            "(",
            "() => ",
            "({",
            "(a, ",
            "<",
            "@A(",
            "@A<",
            "A Function(",
            "A<",
            "A<(",
            "[",
            "a ? ",
            "a ?? ",
            "a(",
            "a + ",
            "a < ",
            "a = ",
            "a..b(",
            "a: ",
            "await ",
            "case (",
            "class A { ",
            "const [",
            "do ",
            "final (",
            "for (a in ",
            "for (var a in ",
            "if (a case ",
            "if (a) ",
            "if (a) b; else ",
            "switch (a) { ",
            "switch (a) { case ",
            "try { ",
            "void a() { ",
            "void a({A b = ",
            "{ ",
            "{a: ",
        )
    }

    /** A long message must not overflow the stack of the `.arb` token regex. */
    @Test
    fun `a long message does not overflow the stack`() {
        val found = targets(
            TestFile("lib/main.dart", "void f(dynamic context) { context.l10n.<ref>hello; }"),
            TestFile("lib/l10n/app_en.arb", "{ \"hello\": \"" + "x".repeat(40_000) + "\" }"),
        )
        assertEquals(1, found.size)
    }

    @Test
    fun `brackets that are not closed parse in linear time`() {
        OPENINGS.forEach { open ->
            LinearTime(8_000, from = 2_000) { open.repeat(it) }.check(::parseTime)
            LinearTime(8_000, from = 2_000) { "void f() { " + open.repeat(it) }.check(::parseTime)
        }
    }

    @Test
    fun `deep code does not overflow the stack`() {
        OPENINGS.forEach { open ->
            val code = "void f() { " + open.repeat(5_000)
            assertEquals(open, code.length, myFixture.configureByText("a.dart", code).textLength)
        }
    }

    @Test
    fun `long chains parse in linear time`() {
        listOf(" + a", ".a", "(b)", "[c]").forEach { link ->
            LinearTime(32_000, from = 2_000) { "void f() { a" + link.repeat(it) }.check(::parseTime)
        }
    }

    @Test
    fun `long lists parse in linear time`() {
        listOf("a, ", "a ", "a\n", "@A ", "$", "\"$", "/*", "late ", "> ", "int a = 1;\n", "\n", "get ", "a: ").forEach { item ->
            LinearTime(8_000, from = 2_000) { "void f() { g(" + item.repeat(it) }.check(::parseTime)
            LinearTime(8_000, from = 2_000) { "void f() { " + item.repeat(it) }.check(::parseTime)
            LinearTime(8_000, from = 2_000) { item.repeat(it) }.check(::parseTime)
        }
    }

    /** The CPU time of this thread to parse [code], in milliseconds. */
    private fun parseTime(code: String): Long {
        return cpuTime {
            val file = PsiFileFactory
                .getInstance(project)
                .createFileFromText("a.dart", DartLanguage, code)
            file.node.lastChildNode
        }
    }
}

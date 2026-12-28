package me.kevinlot.lite.groovy

import com.intellij.psi.PsiFileFactory
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.cpuTime
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile script must not freeze the IDE, nor overflow the stack. */
@RunWith(JUnit4::class)
class GroovySecurityTest : GroovyTestCase() {
    private companion object {
        val OPENINGS = listOf(
            "(",
            "[",
            "[a: ",
            "{ ",
            "{ a, ",
            "{ a = ",
            "\"\${",
            "a(",
            "a ? ",
            "a = ",
            "a -> ",
            "a: ",
            "@A(",
            "A<",
            "class A { ",
            "def a(",
            "do ",
            "for (",
            "if (a) ",
            "new A() { ",
            "switch (a) { case ",
            "try { ",
        )
    }

    @Test
    fun `brackets that are not closed parse in linear time`() {
        OPENINGS.forEach { open -> LinearTime(8_000, from = 2_000) { open.repeat(it) }.check(::parseTime) }
    }

    @Test
    fun `deep code does not overflow the stack`() {
        OPENINGS.forEach { open ->
            val file = myFixture.configureByText("a.groovy", open.repeat(5_000))
            assertEquals(open, 5_000 * open.length, file.textLength)
        }
    }

    @Test
    fun `long chains parse in linear time`() {
        listOf(" + a", ".a", "(b)", "[c]").forEach { link -> LinearTime(32_000, from = 2_000) { "a" + link.repeat(it) }.check(::parseTime) }
    }

    @Test
    fun `long lists parse in linear time`() {
        listOf("a, ", "a + ", "a\n", "@A ", "(a), ", "{ -> }, ", "\n").forEach { item ->
            LinearTime(8_000, from = 2_000) { "f(" + item.repeat(it) }.check(::parseTime)
            LinearTime(8_000, from = 2_000) { item.repeat(it) }.check(::parseTime)
        }
    }

    @Test
    fun `nested closures and parentheses that close parse in linear time`() {
        listOf("{ " to " }", "(" to ")", "[" to "]").forEach { (open, close) ->
            LinearTime(8_000, from = 2_000) { open.repeat(it) + "a" + close.repeat(it) }.check(::parseTime)
        }
    }

    /** The CPU time of this thread to parse [code], in milliseconds. */
    private fun parseTime(code: String): Long {
        return cpuTime {
            val file = PsiFileFactory
                .getInstance(project)
                .createFileFromText("a.groovy", GroovyLanguage, code)
            file.node.lastChildNode
        }
    }
}

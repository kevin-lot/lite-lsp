package me.kevinlot.lite.shell

import com.intellij.psi.PsiFileFactory
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.cpuTime
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile script must not freeze the IDE: each test fails while its flaw is there. */
@RunWith(JUnit4::class)
class ShSecurityTest : ShTestCase() {
    /** The lexer looks ahead for the end of these brackets: not to the end of the file each time. */
    @Test
    fun `brackets that are not closed parse in linear time`() {
        listOf(
            "((",
            "a[",
            "\${a/'",
            "[[ a =~ [",
            "$((",
            "case a in b) ",
            "a) ",
            "<<a ",
        ).forEach { open -> LinearTime(20_000, from = 5_000) { open.repeat(it) }.check(::parseTime) }
        listOf("[", "[:")
            .forEach { open -> LinearTime(
                20_000,
                from = 5_000,
            ) { "[[ a =~ " + open.repeat(it) + "'" }.check(::parseTime) }
        LinearTime(
            20_000,
            from = 5_000,
        ) { "case a in b) ".repeat(it) + ")".repeat(it) }.check(::parseTime)
    }

    /** The parser must not read a command again for each `{`: the time would double every few braces. */
    @Test
    fun `nested braces parse in linear time`() {
        // Few braces: with the flaw, 24 of them would take minutes.
        LinearTime(
            16,
            from = 12,
        ) { "echo " + "{".repeat(it) + "\n" }.check(::parseTime)
    }

    /** The CPU time of this thread to parse [code] as a shell script, in milliseconds. */
    private fun parseTime(code: String): Long {
        return cpuTime {
            val file = PsiFileFactory
                .getInstance(project)
                .createFileFromText("a.sh", ShLanguage, code)
            file.node.lastChildNode
        }
    }
}

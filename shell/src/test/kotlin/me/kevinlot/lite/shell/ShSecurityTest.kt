package me.kevinlot.lite.shell

import com.intellij.psi.PsiFileFactory
import java.lang.management.ManagementFactory
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile script must not freeze the IDE: each test fails while its flaw is there. */
@RunWith(JUnit4::class)
class ShSecurityTest : ShTestCase() {
    /** The parser must not read a command again for each `{`: the time would double every few braces. */
    @Test
    fun `nested braces parse in linear time`() {
        val times = listOf(12, 16).associateWith { braces -> parseMillis("echo " + "{".repeat(braces) + "\n") }
        assertTrue("CPU ms per number of braces: $times", times.values.all { it < 500 })
    }

    /** The CPU time of this thread to parse [code] as a shell script, in milliseconds. */
    private fun parseMillis(code: String): Long {
        val threads = ManagementFactory.getThreadMXBean()
        val start = threads.currentThreadCpuTime
        val file = PsiFileFactory
            .getInstance(project)
            .createFileFromText("a.sh", ShLanguage, code)
        file.node.lastChildNode
        return (threads.currentThreadCpuTime - start) / 1_000_000
    }
}

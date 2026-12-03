package me.kevinlot.lite.shell

import com.intellij.psi.PsiFileFactory
import java.lang.management.ManagementFactory

/** A hostile script must not freeze the IDE: each test fails while its flaw of SECURITY-REPORT.md is there. */
class ShSecurityTest : ShTestCase() {
    /** S3: the imported parser backtracks on each `{`, so the time doubles every few braces. */
    fun `test nested braces parse in linear time`() {
        val times = listOf(12, 16).map { braces -> braces to parseMillis("echo " + "{".repeat(braces) + "\n") }
        assertTrue("CPU ms per number of braces: $times", times.all { it.second < 500 })
    }

    /** The CPU time of this thread to parse [code] as a shell script, in milliseconds. */
    private fun parseMillis(code: String): Long {
        val threads = ManagementFactory.getThreadMXBean()
        val start = threads.currentThreadCpuTime
        val file = PsiFileFactory.getInstance(project).createFileFromText("a.sh", ShLanguage, code)
        file.node.lastChildNode
        return (threads.currentThreadCpuTime - start) / 1_000_000
    }
}

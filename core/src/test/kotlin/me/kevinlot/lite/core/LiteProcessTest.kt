package me.kevinlot.lite.core

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.LocalProcessService
import com.intellij.execution.process.ProcessOutput
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import java.lang.reflect.Proxy
import java.nio.file.Path
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class LiteProcessTest : BasePlatformTestCase() {
    private val java = Path
        .of(
            System.getProperty("java.home"),
            "bin",
            "java",
        )
        .toString()

    @Test
    fun `a tool gives its output without the PTY plugin`() {
        val output = run(
            GeneralCommandLine(java, "--version"),
            30_000,
        )
        assertEquals(0, output.exitCode)
        assertTrue(
            output.stdout,
            output.stdout.isNotBlank(),
        )
    }

    @Test
    fun `a tool that does not start is a failure`() {
        assertTrue(runTool(
            GeneralCommandLine("/no/such/tool"),
            1_000,
        ) is Outcome.Err)
    }

    @Test
    fun `a tool that is too slow stops without the PTY plugin`() {
        val source = FileUtil
            .createTempDirectory("lite", null)
            .resolve("Slow.java")
            .apply { writeText("void main() throws Exception { Thread.sleep(60_000); }") }
        val start = System.nanoTime()
        val output = run(
            GeneralCommandLine(java, source.path),
            1_000,
        )
        assertTrue(output.isTimeout)
        assertTrue(
            "stopped too late",
            System.nanoTime() - start < 20_000_000_000,
        )
    }

    override fun setUp() {
        super.setUp()
        // the PTY plugin is off: the platform has no such service, and each use of it fails
        val type = LocalProcessService::class.java
        val missing = Proxy.newProxyInstance(
            type.classLoader,
            arrayOf(type),
        ) { _, method, _ -> error("no service: ${method.name}") }
        ApplicationManager
            .getApplication()
            .replaceService(
                type,
                missing as LocalProcessService,
                testRootDisposable,
            )
    }

    private fun run(
        command: GeneralCommandLine,
        timeout: Int,
    ): ProcessOutput {
        return when (val output = runTool(command, timeout)) {
            is Outcome.Err -> error(output.failure.message)
            is Outcome.Ok -> output.value
        }
    }
}

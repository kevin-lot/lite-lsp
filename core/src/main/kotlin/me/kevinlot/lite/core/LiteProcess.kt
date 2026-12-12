package me.kevinlot.lite.core

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput

/**
 * Runs [command] for [timeout] milliseconds at most, and gives its output. The platform asks its PTY plugin if the process
 * has a terminal, and that plugin can be off: the answer is given here, so it does not ask.
 */
fun runTool(
    command: GeneralCommandLine,
    timeout: Int,
): ProcessOutput {
    val handler = CapturingProcessHandler(command)
    handler.setHasPty(false)
    return handler.runProcess(timeout)
}

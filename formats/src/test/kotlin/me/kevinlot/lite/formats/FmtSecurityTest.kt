package me.kevinlot.lite.formats

import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.lang.management.ManagementFactory

/** The proofs of the format findings of SECURITY-REPORT.md: the editor lexes a file on the UI thread when it opens. */
class FmtSecurityTest : BasePlatformTestCase() {
    /** CPU time of the editor lexer on [text], in ms. */
    private fun lex(
        name: String,
        text: String,
    ): Long {
        val type = com.intellij.openapi.fileTypes.FileTypeManager.getInstance().getFileTypeByFileName(name)
        val highlighter = EditorHighlighterFactory.getInstance().createEditorHighlighter(project, LightVirtualFile(name, type, text))
        val threads = ManagementFactory.getThreadMXBean()
        val start = threads.currentThreadCpuTime
        highlighter.setText(text)
        return (threads.currentThreadCpuTime - start) / 1_000_000
    }

    /** S25: a long Mermaid name with dashes overflows the stack of the lexer. */
    fun `test a long mermaid name does not overflow the stack`() {
        val error = runCatching { lex("a.mmd", "graph TD\n" + "a-".repeat(10_000) + "a\n") }.exceptionOrNull()
        assertNull("$error", error)
        val list = "graph TD\nclassDef " + "a, ".repeat(10_000) + "a fill:#fff\n"
        val annotated = runCatching {
            myFixture.configureByText("b.mmd", list)
            myFixture.doHighlighting()
        }
            .exceptionOrNull()
        assertNull("$annotated", annotated)
    }
}

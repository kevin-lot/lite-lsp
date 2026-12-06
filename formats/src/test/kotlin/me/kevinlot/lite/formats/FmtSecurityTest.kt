package me.kevinlot.lite.formats

import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.lang.management.ManagementFactory

/** The proofs of the format findings of SECURITY-REPORT.md: the editor lexes a file on the UI thread when it opens. */
class FmtSecurityTest : BasePlatformTestCase() {
    /** S27: a repeated group that is not possessive takes one stack frame per turn, so one long line overflows the stack. */
    fun `test a long line does not overflow the stack`() {
        val n = 10_000
        val files = listOf(
            "a.arb" to "{ \"a\": \"" + "x".repeat(4 * n) + "\" }",
            "a.dockerfile" to "RUN " + "--a ".repeat(n) + "x",
            "a.fish" to "set " + "-a ".repeat(n) + "x",
            "a.flex" to "<" + "a,".repeat(n) + "a> x",
            "a.log" to "at " + "a/".repeat(n) + "a.b(A.java:1)",
            "a.mk" to "override ".repeat(n) + "a = 1",
            "a.rego" to "package " + "a.".repeat(n) + "a",
            "a.tf" to "a " + "\" \" ".repeat(n),
            "a.tf" to "b = var.a" + ".a".repeat(n),
            "a.yaml" to "a: " + "&a ".repeat(n) + "|",
            "package.json" to "{ \"scripts\": { \"a\": \"npm run " + "-a ".repeat(n) + "b\" } }",
        )
        val errors = files.mapNotNull { (name, text) ->
            runCatching {
                lex(name, text + "\n")
                myFixture.configureByText(name, text + "\n")
                myFixture.doHighlighting()
            }
                .exceptionOrNull()
                ?.let { "$name ${text.take(8)}: ${it.javaClass.simpleName}" }
        }
        assertEquals(emptyList<String>(), errors)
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

    /**
     * S24: one line of 40 000 characters took seconds on the UI thread, and 4 times more at each doubling. A lexer that
     * reads the line again for each token has a smaller cost by character: it gets 160 000.
     */
    fun `test one long line is lexed in linear time`() {
        val n = 40_000
        val lines = listOf(
            "a.bnf" to "a(".repeat(n / 2),
            "a.dockerfile" to "- " + "$".repeat(4 * n),
            "a.fish" to "- " + "$".repeat(n),
            "a.flex" to "[".repeat(n),
            "a.hocon" to "a " + "-".repeat(n),
            "a.hocon" to "a.".repeat(n / 2),
            "a.j2" to "{".repeat(n),
            "a.j2" to "<<(>>".repeat(2 * n / 5),
            "a.json5" to "a " + "$".repeat(n),
            "a.kdl" to "- " + "%".repeat(n),
            "a.kdl" to "#".repeat(n),
            "a.kdl" to "(".repeat(n),
            "a.mmd" to "<".repeat(n),
            "a.sql" to "a " + "[".repeat(n),
            "a.tf" to "[a".repeat(n / 2),
            "a.toml" to "a = " + "-".repeat(n),
            "a.toml" to "a.".repeat(n / 2),
            "CODEOWNERS" to "a: " + "+".repeat(n),
            "justfile" to "a".repeat(n),
            "justfile" to ",".repeat(4 * n),
            "Makefile" to "a = " + "&".repeat(4 * n),
            "Pipfile" to "a: " + "-".repeat(n),
        )
        val slow = lines.map { (name, line) -> "$name ${line.take(6)}" to lex(name, line + "\n") }.filter { it.second > 1_500 }
        assertEquals("ms of CPU for $n characters", emptyList<Pair<String, Long>>(), slow)
    }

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
}

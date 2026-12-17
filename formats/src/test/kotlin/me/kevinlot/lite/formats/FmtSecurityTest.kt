package me.kevinlot.lite.formats

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile file must not freeze the IDE: the editor lexes a file on the UI thread when it opens. */
@RunWith(JUnit4::class)
class FmtSecurityTest : FmtTestCase() {
    /** A long Mermaid name with dashes must not overflow the stack of the lexer. */
    @Test
    fun `a long mermaid name does not overflow the stack`() {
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

package me.kevinlot.lite.shell

import com.intellij.openapi.actionSystem.IdeActions
import me.kevinlot.lite.core.annotated
import me.kevinlot.lite.core.lexed
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors and editor helpers (comments, brace matching). */
@RunWith(JUnit4::class)
class ShHighlightingTest : ShTestCase() {
    @Test
    fun `a quoted heredoc expands nothing`() {
        assertEquals(
            "",
            annotated("cat <<'EOF'\nhello \$who\nEOF\ncat <<\\EOF\n\$who\nEOF\n")
                .replace(Regex("cat:COMMAND ?"), "")
                .trim(),
        )
    }

    @Test
    fun `comment line`() {
        myFixture.configureByText("a.sh", "echo<caret> hi\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("#echo hi\n")
    }

    @Test
    fun `expansions in a heredoc are colored over its body`() {
        assertEquals(
            "\$who:VARIABLE \${dir}:VARIABLE \${n:VARIABLE",
            annotated("cat <<EOF\nhello \$who in \${dir}, \${n:-0} \\\$not\nEOF\n").replace(Regex("cat:COMMAND ?"), ""),
        )
    }

    @Test
    fun `functions, commands and assignments are colored by kind`() {
        assertEquals(
            "greet:FUNCTION_DECL local:COMMAND who:ASSIGNED printf:COMMAND NAME:ASSIGNED greet:COMMAND",
            annotated("greet() { local who=\"\$1\"; printf '%s\\n' \"\$who\"; }\nNAME=world\ngreet \"\$NAME\"\n"),
        )
    }

    /** The body is one token, its expansions included. */
    @Test
    fun `heredoc is colored`() {
        assertEquals(
            "<<:HEREDOC_MARKER EOF:HEREDOC_MARKER hello \$who\n:HEREDOC EOF:HEREDOC_MARKER",
            lexed("cat <<EOF\nhello \$who\nEOF\n"),
        )
    }

    @Test
    fun `tokens are colored`() {
        assertEquals(
            "#!/bin/sh:COMMENT if:KEYWORD \":STRING \$NAME:VARIABLE \":STRING ;:OPERATOR then:KEYWORD 'raw':STRING "
            + "42:NUMBER >:REDIRECT "
            + "2:NUMBER >&:REDIRECT 1:NUMBER |:OPERATOR ;:OPERATOR fi:KEYWORD # done:COMMENT",
            lexed("#!/bin/sh\nif [ -n \"\$NAME\" ]; then echo 'raw' 42 > out.log 2>&1 | wc -l; fi # done\n"),
        )
    }

    private fun annotated(code: String): String {
        return myFixture.annotated("a.sh", code, "SH_")
    }

    private fun lexed(code: String): String {
        return lexed(ShSyntaxHighlighter(), code, "SH_")
    }
}

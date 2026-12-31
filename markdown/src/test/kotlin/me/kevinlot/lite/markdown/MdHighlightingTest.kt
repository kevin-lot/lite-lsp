package me.kevinlot.lite.markdown

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.editor.markup.EffectType
import java.awt.Font
import me.kevinlot.lite.core.annotated
import me.kevinlot.lite.core.lexed
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors and editor helpers (comments). */
@RunWith(JUnit4::class)
class MdHighlightingTest : MdTestCase() {
    @Test
    fun `comment line`() {
        myFixture.configureByText("a.md", "some<caret> text\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("<!--some text-->\n")
    }

    @Test
    fun `emphasis is styled`() {
        myFixture.configureByText("a.md", "**strong** *em* ~~gone~~\n")
        val styles = myFixture
            .doHighlighting()
            .mapNotNull { info ->
                info
                    .forcedTextAttributes
                    ?.let { a ->
                        "${info.text}:${if (a.effectType == EffectType.STRIKEOUT) {
                        "STRUCK"
                    } else {
                        when (a.fontType) {
                            Font.BOLD -> "BOLD"
                            Font.ITALIC -> "ITALIC"
                            else -> "PLAIN"
                        }
                    }}"
                    }
            }
        assertEquals(
            listOf(
                "**strong**:BOLD",
                "*em*:ITALIC",
                "~~gone~~:STRUCK",
            ),
            styles,
        )
    }

    @Test
    fun `headers and link texts are colored`() {
        assertEquals(
            "# Title:HEADER the:LINK_TEXT guide:LINK_TEXT",
            myFixture.annotated(
                "a.md",
                "# Title\nSee [the guide](docs/guide.md).\n",
                "MD_",
            ),
        )
    }

    @Test
    fun `the box of a task is a marker`() {
        assertEquals(
            "-:MARKER [ ]:MARKER *:MARKER [x]:MARKER >:MARKER 1.:MARKER [X]:MARKER",
            lexed("- [ ] task\n* [x] done\n> 1. [X] quoted\nnot [ ] a box, - [ ] nor this\n"),
        )
    }

    @Test
    fun `tokens are colored`() {
        assertEquals(
            "---\ntitle: x\n---:FRONT_MATTER #:HEADER -:MARKER [ ]:MARKER *:MARKER *:MARKER `code`:CODE "
            + "docs/a.md:LINK_DEST <br>:HTML "
            + "<!-- note -->:COMMENT >:MARKER ```:FENCE kotlin:FENCE val a = 1\n:CODE ```:FENCE ref:LABEL "
            + "https://example.com:LINK_DEST",
            lexed(
                "---\ntitle: x\n---\n# Title\n- [ ] *a* `code` [text](docs/a.md) <br> <!-- note -->\n> quote\n"
                + "```kotlin\nval a = 1\n"
                + "```\n[ref]: https://example.com\n",
            ),
        )
    }

    private fun lexed(code: String): String {
        return lexed(MdSyntaxHighlighter(), code, "MD_")
    }
}

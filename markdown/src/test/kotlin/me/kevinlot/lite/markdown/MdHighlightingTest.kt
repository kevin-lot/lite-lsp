package me.kevinlot.lite.markdown

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.editor.markup.EffectType
import me.kevinlot.lite.core.annotated
import me.kevinlot.lite.core.lexed
import java.awt.Font

/** Colors and editor helpers (comments). */
class MdHighlightingTest : MdTestCase() {
    private fun lexed(code: String) = lexed(MdSyntaxHighlighter(), code, "MD_")

    fun `test tokens are colored`() = assertEquals(
        "---\ntitle: x\n---:FRONT_MATTER #:HEADER -:MARKER [ ]:MARKER *:MARKER *:MARKER `code`:CODE docs/a.md:LINK_DEST <br>:HTML " +
            "<!-- note -->:COMMENT >:MARKER ```:FENCE kotlin:FENCE val a = 1\n:CODE ```:FENCE ref:LABEL https://example.com:LINK_DEST",
        lexed(
            "---\ntitle: x\n---\n# Title\n- [ ] *a* `code` [text](docs/a.md) <br> <!-- note -->\n> quote\n```kotlin\nval a = 1\n```\n[ref]: https://example.com\n",
        ),
    )

    fun `test headers and link texts are colored`() = assertEquals(
        "# Title:HEADER the:LINK_TEXT guide:LINK_TEXT",
        myFixture.annotated("a.md", "# Title\nSee [the guide](docs/guide.md).\n", "MD_"),
    )

    fun `test emphasis is styled`() {
        myFixture.configureByText("a.md", "**strong** *em* ~~gone~~\n")
        val styles = myFixture.doHighlighting().mapNotNull { info ->
            info.forcedTextAttributes?.let { a ->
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
        assertEquals(listOf("**strong**:BOLD", "*em*:ITALIC", "~~gone~~:STRUCK"), styles)
    }

    fun `test the box of a task is a marker`() = assertEquals(
        "-:MARKER [ ]:MARKER *:MARKER [x]:MARKER >:MARKER 1.:MARKER [X]:MARKER",
        lexed("- [ ] task\n* [x] done\n> 1. [X] quoted\nnot [ ] a box, - [ ] nor this\n"),
    )

    fun `test comment line`() {
        myFixture.configureByText("a.md", "some<caret> text\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("<!--some text-->\n")
    }
}

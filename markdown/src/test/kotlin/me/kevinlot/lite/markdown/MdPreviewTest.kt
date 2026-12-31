package me.kevinlot.lite.markdown

import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.HTMLEditorKitBuilder
import java.net.URL
import javax.swing.JEditorPane
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLDocument
import javax.swing.text.html.ImageView
import me.kevinlot.lite.core.firstIn
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class MdPreviewTest : BasePlatformTestCase() {
    @Test
    fun `fenced code is colored by its language`() {
        val h = html("```markdown\n# Title\n[link](a.md)\n```\n")
        assertTrue(
            h,
            Regex(
                """<pre><code>.*<span style="[^"]*color: #[0-9a-fA-F]{6}""",
                RegexOption.DOT_MATCHES_ALL,
            )
                .containsMatchIn(h),
        )
        assertTrue(
            h,
            "# Title" in h.replace(Regex("<[^>]+>"), ""),
        )
    }

    @Test
    fun `front matter is a block`() {
        val h = html("---\ntitle: Tour\n---\n# Tour\n")
        assertTrue(
            h,
            Regex(
                """<pre><code>.*title: Tour.*</code></pre>""",
                RegexOption.DOT_MATCHES_ALL,
            )
                .containsMatchIn(h.replace(Regex("<span[^>]*>|</span>"), "")),
        )
        assertTrue(h, "<hr" !in h)
    }

    @Test
    fun `gfm table`() {
        val h = html("| a | b |\n|---|:-:|\n| 1 | 2 |\n")
        assertTrue(
            h,
            "<table cellspacing=\"0\" cellpadding=\"5\">" in h && "<td" in h && "<th" in h,
        )
    }

    @Test
    fun `headers get github anchors`() {
        val h = html("# Getting Started\n## Getting Started\n## `code` & more\n")
        assertTrue(
            h,
            "<a name=\"getting-started\"></a>" in h,
        )
        assertTrue(
            h,
            "<a name=\"getting-started-1\"></a>" in h,
        )
        assertTrue(h, "<a name=\"code--more\"></a>" in h)
    }

    @Test
    fun `markdown files open with a preview`() {
        val file = myFixture
            .addFileToProject("a.md", "# Hello\n")
            .virtualFile
        val provider = MdSplitEditorProvider()
        assertTrue(provider.accept(project, file))
        val editor = provider.createEditor(project, file)
        try {
            assertTrue(editor is TextEditorWithPreview)
            val preview = (editor as TextEditorWithPreview).previewEditor as MdPreviewEditor
            PlatformTestUtil.waitWithEventsDispatching(
                "preview not rendered",
                { "Hello" in preview.shownText },
                10,
            )
        } finally {
            Disposer.dispose(editor)
        }
    }

    @Test
    fun `raw html drops what loads or runs`() {
        val h = html(
            "<div style=\"background: url(http://a/b)\" onclick=\"x()\">kept</div>\n\n<script>alert(1)</script>\n\n"
            + "<base href=\"http://a/\"><object classid=\"x\"></object><img src='//host/a.png'><a "
            + "href=\"smb://h/s\">s</a> 1 < 2\n",
        )
        assertTrue(h, "<div>kept</div>" in h)
        listOf(
            "style",
            "onclick",
            "script",
            "alert",
            "base",
            "object",
            "host",
            "smb",
        ).forEach { assertFalse(it, it in h.substringAfter("<body>")) }
        assertTrue(h, "1 &lt; 2" in h)
    }

    @Test
    fun `raw html keeps what github shows`() {
        val h = html(
            "<p align=\"center\">\n  <img src=\"img/logo.png\" width=\"120\" alt=\"Logo\">\n</p>\n\n"
            + "<details><summary>More</summary>Text</details>\n",
        )
        assertTrue(
            h,
            Regex("""<p align="center">\s*<img src="file:[^"]*/docs/img/logo.png" width="120" alt="Logo">""")
                .containsMatchIn(h),
        )
        assertTrue(
            h,
            "<details><summary>More</summary>Text</details>" in h,
        )
    }

    @Test
    fun `relative image becomes a file url and remote image a link`() {
        val h = html("![logo](img/logo.png)\n![badge](https://img.shields.io/x.svg)\n![diagram](arch.svg)\n")
        assertTrue(
            h,
            Regex("""<img [^>]*src="file:[^"]*/docs/img/logo.png"""").containsMatchIn(h),
        )
        assertTrue(
            h,
            "<a href=\"https://img.shields.io/x.svg\">[image: badge]</a>" in h,
        )
        assertTrue(
            h,
            "[image: diagram]</a>" in h && "arch.svg\"" in h,
        )
    }

    @Test
    fun `relative link becomes a file url`() {
        val h = html("[guide](guide.md#install)\n[web](https://example.org)\n[top](#title)\n")
        assertTrue(
            h,
            Regex("""href="file:[^"]*/docs/guide.md#install"""").containsMatchIn(h),
        )
        assertTrue(
            h,
            "href=\"https://example.org\"" in h && "href=\"#title\"" in h,
        )
    }

    @Test
    fun `strikethrough`() {
        val h = html("~~gone~~ *i* **b**")
        assertTrue(
            h,
            "<strike>gone</strike>" in h && "<em>i</em>" in h && "<strong>b</strong>" in h,
        )
    }

    @Test
    fun `swing displays the page`() {
        val pane = JEditorPane().apply { editorKit = HTMLEditorKitBuilder().withWordWrapViewFactory().build() }
        pane.text = html("# T\n\n| a |\n|---|\n| 1 |\n\n```markdown\n# x\n```\n\n> quote\n\n- [x] ok\n")
        val text = pane
            .document
            .getText(0, pane.document.length)
        assertTrue(
            text,
            "T" in text && "quote" in text && "ok" in text,
        )
    }

    @Test
    fun `task list`() {
        val h = html("- [x] done\n- [ ] todo\n")
        assertTrue(
            h,
            "&#9745;" in h && "&#9744;" in h && "<input" !in h,
        )
    }

    @Test
    fun `the page loads images only from memory and this machine`() {
        val logo = java
            .io
            .File(
                com.intellij.openapi.util.io.FileUtil.createTempDirectory("lite-logo", null),
                "my logo+1.png",
            )
        val diagram = java
            .awt
            .image
            .BufferedImage(
                1,
                1,
                java.awt.image.BufferedImage.TYPE_INT_RGB,
            )
        javax.imageio.ImageIO.write(diagram, "png", logo)
        val key = DiagramKey("0".repeat(40))
        val images = MdImages(mapOf(MdDiagrams.url(key) to diagram))
        assertSame(
            diagram,
            images[java.net.URI(MdDiagrams.url(key)).toURL()],
        )
        // Swing makes the address of an image with `URL(base, src)`, which does not encode the space
        assertNotNull(images[swingUrl("file:" + logo.path)])
        assertNull(images[java.net.URI("http://127.0.0.1/a.png").toURL()])
        assertNull(images[java.net.URI("file://host/share/a.png").toURL()])
    }

    @Test
    fun `the preview zooms within its limits and resets`() {
        val file = myFixture
            .addFileToProject("docs/zoom.md", "Hello\n")
            .virtualFile
        val editor = MdSplitEditorProvider().createEditor(project, file)
        try {
            val preview = (editor as TextEditorWithPreview).previewEditor as MdPreviewEditor
            preview.zoomTo(1.0)
            PlatformTestUtil.waitWithEventsDispatching(
                "preview not rendered",
                { "Hello" in preview.shownText },
                10,
            )
            val normal = bodySize(preview.shownText)
            preview.zoomTo(100.0)
            PlatformTestUtil.waitWithEventsDispatching(
                "preview not zoomed",
                { bodySize(preview.shownText) == normal * 4 },
                10,
            )
            preview.zoomTo(1.0)
            PlatformTestUtil.waitWithEventsDispatching(
                "zoom not reset",
                { bodySize(preview.shownText) == normal },
                10,
            )
        } finally {
            Disposer.dispose(editor)
        }
    }

    @Test
    fun `unknown fence is escaped text`() {
        val h = html("```nope\n<b>x</b> & y\n```\n")
        assertTrue(h, "&lt;b&gt;x&lt;/b&gt; &amp; y" in h)
    }

    @Test
    fun `zoom scales the text and the diagrams`() {
        val markdown = "# T\n\n```mermaid\ngraph TD\n  A --> B\n```\n"
        val width = Regex("""<img src="[^"]+" width="(\d+)"""")
        val plain = MdHtml.render(markdown, null)
        val zoomed = MdHtml.render(markdown, null, zoom = 2.0)
        assertEquals(bodySize(plain) * 2, bodySize(zoomed))
        assertEquals(
            width.firstIn(plain).groupValues[1].toDouble() * 2,
            width.firstIn(zoomed).groupValues[1].toDouble(),
            1.0,
        )
    }

    private fun bodySize(html: String): Int {
        return Regex("""body \{[^}]*font-size: (\d+)pt""")
            .firstIn(html)
            .groupValues[1]
            .toInt()
    }

    private fun html(
        markdown: String,
        path: String = "docs/readme.md",
    ): String {
        val file = myFixture.addFileToProject(path, markdown)
        return MdHtml.render(markdown, file.virtualFile)
    }

    /** The address that Swing asks the image cache for, for an `<img>` of [src]. */
    private fun swingUrl(src: String): URL {
        val html = "<html><body><img src=\"$src\"></body></html>"
        val document = MdHtml.document(MdHtml.kit(), html, MdImages(emptyMap())) as HTMLDocument
        val start = document
            .getIterator(HTML.Tag.IMG)
            .startOffset
        return ImageView(document.getCharacterElement(start)).imageURL
    }
}

package me.kevinlot.lite.markdown

import com.intellij.ide.browsers.BrowserLauncher
import com.intellij.ide.browsers.BrowserLauncherAppless
import com.intellij.ide.browsers.WebBrowser
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.util.ui.UIUtil
import com.sun.net.httpserver.HttpServer
import java.awt.Container
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections
import javax.swing.JEditorPane
import javax.swing.event.HyperlinkEvent

/** The proofs of the Markdown findings of SECURITY-REPORT.md (domain "Markdown preview and links"). */
class MdSecurityTest : BasePlatformTestCase() {
    /** The preview pane of [markdown], once it shows [shown]; [check] runs on it before the editor closes. */
    private fun preview(
        markdown: String,
        shown: String,
        check: (JEditorPane) -> Unit,
    ) {
        val file = myFixture.addFileToProject("readme.md", markdown).virtualFile
        val editor = MdSplitEditorProvider().createEditor(project, file)
        try {
            val preview = (editor as TextEditorWithPreview).previewEditor as MdPreviewEditor
            PlatformTestUtil.waitWithEventsDispatching("preview not rendered", { shown in preview.shownText }, 10)
            check(UIUtil.findComponentOfType(preview.component, JEditorPane::class.java)!!)
        } finally {
            Disposer.dispose(editor)
        }
    }

    private fun components(container: Container): List<String> {
        return container.components.flatMap { listOf(it.javaClass.name) + ((it as? Container)?.let(::components) ?: emptyList()) }
    }

    fun `test raw html of a readme sends no request`() {
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext(
            "/",
        ) { exchange ->
            requests.add(exchange.requestURI.path)
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}"
            val markdown =
                """
                <img src='$url/single-quotes.png'>
                <IMG SRC="$url/upper-case.png">
                <div style="background-image: url($url/style.png)">x</div>
                <table background="$url/table.png"><tr><td>x</td></tr></table>
                <input type="image" src="$url/input.png">

                # Done
                """.trimIndent()
            preview(markdown, "Done") { pane -> pane.paint(UIUtil.createImage(pane, 800, 600, 1).graphics) }
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertEmpty(requests)
        } finally {
            server.stop(0)
        }
    }

    fun `test an object tag creates no java component`() {
        preview(
            "<object classid=\"javax.swing.JLabel\"><param name=\"text\" value=\"made\"></object>\n\n# Done\n",
            "Done",
        ) { pane ->
            assertEmpty(components(pane))
        }
    }

    fun `test a frameset does not break the preview`() {
        preview(
            "<frameset><frame src=\"a.html\"></frameset>\n\n# Done\n",
            "Done",
        ) { pane ->
            assertTrue(pane.document.getText(0, pane.document.length).contains("Done"))
        }
    }

    fun `test a link opens only web and mail addresses`() {
        val opened = Collections.synchronizedList(mutableListOf<String>())
        val launcher = object : BrowserLauncherAppless() {
            override fun browse(
                url: String,
                browser: WebBrowser?,
                project: Project?,
            ) {
                opened.add(url)
            }
        }
        ApplicationManager.getApplication().replaceService(BrowserLauncher::class.java, launcher, testRootDisposable)
        val links = listOf("https://example.org/", "mailto:a@example.org", "smb://host/share", "vscode://x/y", "javascript:alert(1)")
        preview(
            "# Done\n",
            "Done",
        ) { pane ->
            links.forEach { pane.fireHyperlinkUpdate(HyperlinkEvent(pane, HyperlinkEvent.EventType.ACTIVATED, null, it)) }
        }
        assertEquals(links.take(2), opened.toList())
    }

    fun `test a huge diagram makes no huge image`() {
        val diagrams = mapOf(
            "long label" to "graph TD\n  A[\"${"x".repeat(3_000)}\"] --> B\n",
            "many messages" to "sequenceDiagram\n" + (1..800).joinToString("\n") { "  A->>B: m$it" } + "\n",
            "many slices" to "pie\n" + (1..800).joinToString("\n") { "  \"s$it\" : 1" } + "\n",
        )
        val style = DiagramStyle(UIUtil.getLabelFont(), java.awt.Color.BLACK, java.awt.Color.WHITE)
        for ((name, code) in diagrams) {
            val image = MdDiagram.paint(MdMermaid.parse(code)!!, style)?.image ?: continue
            val pixels = image.width.toLong() * image.height
            assertTrue("$name: ${image.width} x ${image.height}", pixels <= MAX_DIAGRAM_PIXELS)
        }
    }

    /** Another user of the machine can make `lite-mermaid` first in the shared temporary folder (here: a file). */
    fun `test a diagram does not depend on the shared temporary folder`() {
        val folder = File(FileUtil.getTempDirectory(), "lite-mermaid")
        FileUtil.delete(folder)
        folder.writeText("taken")
        try {
            val html = runCatching { MdHtml.render("```mermaid\ngraph TD\n  A${System.nanoTime()} --> B\n```\n\n# Done\n", null) }
            assertTrue(html.exceptionOrNull()?.toString().orEmpty(), html.getOrNull().orEmpty().contains("<img"))
        } finally {
            FileUtil.delete(folder)
        }
    }

    fun `test the html filter takes linear time on hostile input`() {
        val inputs = listOf("<!--", "<style>", "<a ", "<a b=\"", "<a b='c' ", "</", "<<", "<a\n", "<a \"").map { it.repeat(50_000 / it.length) }
        for (input in inputs) {
            val start = System.nanoTime()
            MdHtmlFilter.clean(input, null)
            val ms = (System.nanoTime() - start) / 1_000_000
            assertTrue("${input.take(8)}: $ms ms", ms < 1_000)
        }
    }

    private companion object {
        /** 64 MB of RGB pixels. */
        const val MAX_DIAGRAM_PIXELS = 16_000_000L
    }
}

package me.kevinlot.lite.markdown

import com.intellij.ide.browsers.BrowserLauncher
import com.intellij.ide.browsers.BrowserLauncherAppless
import com.intellij.ide.browsers.WebBrowser
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.util.ui.UIUtil
import com.sun.net.httpserver.HttpServer
import java.awt.Container
import java.io.File
import java.lang.management.ManagementFactory
import java.net.InetSocketAddress
import java.util.Collections
import javax.swing.JEditorPane
import javax.swing.event.HyperlinkEvent

/** The proofs of the Markdown findings of SECURITY-REPORT.md (domain "Markdown preview and links"). */
class MdSecurityTest : BasePlatformTestCase() {
    private companion object {
        /** 64 MB of RGB pixels. */
        const val MAX_DIAGRAM_PIXELS = 16_000_000L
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

    fun `test a frameset does not break the preview`() {
        preview(
            "<frameset><frame src=\"a.html\"></frameset>\n\n# Done\n",
            "Done",
        ) { pane ->
            assertTrue(pane.document.getText(0, pane.document.length).contains("Done"))
        }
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

    /** S19: a small image file of the repository that decodes to gigabytes of pixels, or a link to a device, is not loaded. */
    fun `test a local image bomb is not loaded`() {
        val dir = FileUtil.createTempDirectory("lite-s19", null)
        val bomb = File(dir, "bomb.png")
        bomb.writeBytes(png(50_000, 50_000))
        val zero = File(dir, "zero.png")
        java.nio.file.Files.createSymbolicLink(zero.toPath(), File("/dev/zero").toPath())
        val images = MdImages(emptyMap())
        assertNull("a ${bomb.length()} bytes PNG of 50 000 x 50 000 pixels is loaded", images.get(bomb.toURI().toURL()))
        assertNull("a link to /dev/zero is loaded", images.get(zero.toURI().toURL()))
    }

    /** S29: Swing lays out a paragraph, or a nested list, in a time that grows with its square, on the UI thread. */
    fun `test a long paragraph or a deep list lays out in linear time`() {
        val markdown = listOf("[a](b) ".repeat(20_000), (0 until 600).joinToString("") { "  ".repeat(it) + "- x\n" })
        val slow = markdown.map { text -> text.take(6) to layoutTime(text) }.filter { it.second > 1_000 }
        assertEquals("ms of CPU on the UI thread", emptyList<Pair<String, Long>>(), slow)
    }

    /** S27: the task and autolink regexes repeat a group for each `>` or domain part: a long line overflows the stack. */
    fun `test a long quote or autolink does not overflow the stack`() {
        val lines = listOf("> ".repeat(10_000) + "- [ ] x", "<a@" + "b.".repeat(10_000) + "b>")
        val errors = lines.mapNotNull { text ->
            val highlighter = EditorHighlighterFactory.getInstance().createEditorHighlighter(project, LightVirtualFile("a.md", text))
            runCatching { highlighter.setText(text) }.exceptionOrNull()?.let { "${text.take(4)}: ${it.javaClass.simpleName}" }
        }
        assertEquals(emptyList<String>(), errors)
    }

    /** S22: Shift+F6 on a link to a file out of the project renames that file, for example one of the home folder. */
    fun `test a rename never writes a file out of the project`() {
        val base = FileUtil.createTempDirectory("lite-l1", null)
        val outside = File(base, "outside/target.md").apply { parentFile.mkdirs() }.apply { writeText("# T\n") }
        File(base, "project/readme.md").apply { parentFile.mkdirs() }.writeText("[setup](../outside/target.md)\n")
        val fs = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
        val dir = fs.refreshAndFindFileByIoFile(File(base, "project"))!!
        com.intellij.testFramework.PsiTestUtil.addContentRoot(module, dir)
        try {
            val readme = dir.findChild("readme.md")!!
            myFixture.configureFromExistingVirtualFile(readme)
            val offset = myFixture.file.text.indexOf("target")
            myFixture.editor.caretModel.moveToOffset(offset)
            val target = myFixture.file.findReferenceAt(offset)?.resolve() as? com.intellij.psi.PsiFile
            assertEquals(fs.refreshAndFindFileByIoFile(outside), target?.virtualFile)
            assertFalse(com.intellij.psi.PsiManager.getInstance(project).isInProject(target!!))
            runCatching { myFixture.renameElementAtCaretUsingHandler("renamed.md") }
            assertTrue("the file out of the project was renamed", outside.isFile)
        } finally {
            com.intellij.testFramework.PsiTestUtil.removeContentEntry(module, dir)
        }
    }

    /** S19: an image reader that fails with a runtime error leaves the image as its text, and the preview goes on. */
    fun `test an image whose reader fails is not loaded`() {
        val spi = FailingReaderSpi()
        val registry = javax.imageio.spi.IIORegistry.getDefaultInstance()
        registry.registerServiceProvider(spi)
        try {
            val file = File(FileUtil.createTempDirectory("lite-s19", null), "bad.img").apply { writeBytes(FailingReaderSpi.MAGIC) }
            val image = runCatching { MdImages(emptyMap()).get(file.toURI().toURL()) }
            assertNull("the error of the reader leaves the preview: ${image.exceptionOrNull()}", image.exceptionOrNull())
            assertNull(image.getOrNull())
        } finally {
            registry.deregisterServiceProvider(spi)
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

    /** S30: the Markdown parser of the preview calls itself for each level: 2 000 nested quotes overflow the stack. */
    fun `test deep nesting does not overflow the preview`() {
        val markdown = listOf("> ".repeat(2_000) + "x\n", (0 until 1_000).joinToString("") { "  ".repeat(it) + "- x\n" })
        val errors = markdown.mapNotNull { text ->
            runCatching { MdHtml.render(text, null) }.exceptionOrNull()?.let { "${text.take(4)}: ${it.javaClass.simpleName}" }
        }
        assertEquals(emptyList<String>(), errors)
    }

    /** S19: one file under two addresses uses the budget of pixels once. */
    fun `test one image under two addresses counts once`() {
        val dir = FileUtil.createTempDirectory("lite-s19", null)
        val file = File(dir, "first.png").apply { writeBytes(png(8_000, 5_000)) }
        val images = MdImages(emptyMap())
        assertNotNull(images.get(file.toURI().toURL()))
        assertNotNull("the same file through `./` is refused", images.get(File(dir, "./first.png").toURI().toURL()))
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

    fun `test the html filter takes linear time on hostile input`() {
        val inputs = listOf("<!--", "<style>", "<a ", "<a b=\"", "<a b='c' ", "</", "<<", "<a\n", "<a \"").map {
            it.repeat(50_000 / it.length)
        }
        for (input in inputs) {
            val start = System.nanoTime()
            MdHtmlFilter.clean(input, null)
            val ms = (System.nanoTime() - start) / 1_000_000
            assertTrue("${input.take(8)}: $ms ms", ms < 1_000)
        }
    }

    /** S19: the local images of a page share the budget of pixels of the diagrams. */
    fun `test the local images of a page share a budget of pixels`() {
        val dir = FileUtil.createTempDirectory("lite-s19", null)
        val first = File(dir, "first.png").apply { writeBytes(png(8_000, 5_000)) }
        val second = File(dir, "second.png").apply { writeBytes(png(8_000, 5_000)) }
        val images = MdImages(emptyMap())
        assertNotNull("an image of 40 million pixels is not loaded", images.get(first.toURI().toURL()))
        assertNotNull("an image that was loaded is not loaded again", images.get(first.toURI().toURL()))
        assertNull("80 million pixels are loaded in one page", images.get(second.toURI().toURL()))
    }

    private fun components(container: Container): List<String> {
        return container.components.flatMap { listOf(it.javaClass.name) + ((it as? Container)?.let(::components) ?: emptyList()) }
    }

    /** The CPU time, in ms, of the preview of [markdown] on the UI thread: the document, then the layout of the pane. */
    private fun layoutTime(markdown: String): Long {
        val html = MdHtml.render(markdown, null)
        val threads = ManagementFactory.getThreadMXBean()
        var time = 0L
        ApplicationManager.getApplication().invokeAndWait {
            val start = threads.currentThreadCpuTime
            val pane = JEditorPane().apply { editorKit = MdHtml.kit() }
            pane.document = MdHtml.document(pane.editorKit, html, MdImages(emptyMap()))
            pane.setSize(800, 100)
            pane.preferredSize
            time = (threads.currentThreadCpuTime - start) / 1_000_000
        }
        return time
    }

    /** A PNG of [width] x [height] black pixels, one bit each: a few hundred KB on disk for 2.5 billion pixels. */
    private fun png(
        width: Int,
        height: Int,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val data = java.io.DataOutputStream(out)

        fun chunk(
            type: String,
            body: ByteArray,
        ) {
            val crc = java.util.zip.CRC32().apply { update(type.toByteArray()) }.apply { update(body) }
            data.writeInt(body.size)
            data.write(type.toByteArray())
            data.write(body)
            data.writeInt(crc.value.toInt())
        }
        data.write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
        val header = java.nio.ByteBuffer.allocate(13).putInt(width).putInt(height).put(byteArrayOf(1, 0, 0, 0, 0))
        chunk("IHDR", header.array())
        val pixels = java.io.ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(pixels, java.util.zip.Deflater(9)).use { z ->
            val row = ByteArray(1 + (width + 7) / 8)
            repeat(height) { z.write(row) }
        }
        chunk("IDAT", pixels.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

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
}

private class FailingReader(
    spi: javax.imageio.spi.ImageReaderSpi,
) : javax.imageio.ImageReader(spi) {
    override fun getHeight(imageIndex: Int): Int = throw IllegalStateException("a broken reader")

    override fun getImageMetadata(imageIndex: Int): javax.imageio.metadata.IIOMetadata? = null

    override fun getImageTypes(imageIndex: Int): Iterator<javax.imageio.ImageTypeSpecifier> {
        return emptyList<javax.imageio.ImageTypeSpecifier>().iterator()
    }

    override fun getNumImages(allowSearch: Boolean) = 1

    override fun getStreamMetadata(): javax.imageio.metadata.IIOMetadata? = null

    override fun getWidth(imageIndex: Int): Int = throw IllegalStateException("a broken reader")

    override fun read(
        imageIndex: Int,
        param: javax.imageio.ImageReadParam?,
    ): java.awt.image.BufferedImage = throw IllegalStateException("a broken reader")
}

/** An image reader for a fake format that fails as a broken reader of a plugin does: with a runtime error. */
private class FailingReaderSpi :
    javax.imageio.spi.ImageReaderSpi(
        "lite",
        "1",
        arrayOf("litefail"),
        arrayOf("litefail"),
        arrayOf("image/x-lite-fail"),
        "FailingReader",
        arrayOf(javax.imageio.stream.ImageInputStream::class.java),
        null,
        false,
        null,
        null,
        null,
        null,
        false,
        null,
        null,
        null,
        null,
    ) {
    companion object {
        val MAGIC = "LITEFAIL".toByteArray()
    }

    override fun canDecodeInput(source: Any?): Boolean {
        val input = source as? javax.imageio.stream.ImageInputStream ?: return false
        val head = ByteArray(MAGIC.size)
        input.mark()
        try {
            input.readFully(head)
        } catch (_: java.io.IOException) {
            return false
        } finally {
            input.reset()
        }
        return head.contentEquals(MAGIC)
    }

    override fun createReaderInstance(extension: Any?): javax.imageio.ImageReader = FailingReader(this)

    override fun getDescription(locale: java.util.Locale?) = "A reader that fails, for the tests of Lite"
}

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
import java.net.InetSocketAddress
import java.util.Collections
import javax.swing.JEditorPane
import javax.swing.event.HyperlinkEvent
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.cpuTime
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile Markdown file must not freeze the IDE, send a request or reach a file out of the project. */
@RunWith(JUnit4::class)
class MdSecurityTest : BasePlatformTestCase() {
    private companion object {
        /** 64 MB of RGB pixels. */
        const val MAX_DIAGRAM_PIXELS = 16_000_000L
    }

    /** Another user of the machine can make `lite-mermaid` first in the shared temporary folder (here: a file). */
    @Test
    fun `a diagram does not depend on the shared temporary folder`() {
        val folder = File(
            FileUtil.getTempDirectory(),
            "lite-mermaid",
        )
        FileUtil.delete(folder)
        folder.writeText("taken")
        try {
            val html = MdHtml.render(
                "```mermaid\ngraph TD\n  A${System.nanoTime()} --> B\n```\n\n# Done\n",
                null,
            )
            assertTrue(html, html.contains("<img"))
        } finally {
            FileUtil.delete(folder)
        }
    }

    @Test
    fun `a frameset does not break the preview`() {
        preview(
            "<frameset><frame src=\"a.html\"></frameset>\n\n# Done\n",
            "Done",
        ) { pane -> assertTrue(pane.document.getText(0, pane.document.length).contains("Done")) }
    }

    @Test
    fun `a huge diagram makes no huge image`() {
        val diagrams = mapOf(
            "long label" to "graph TD\n  A[\"${"x".repeat(3_000)}\"] --> B\n",
            "many messages" to "sequenceDiagram\n" + (1..800).joinToString("\n") { "  A->>B: m$it" } + "\n",
            "many slices" to "pie\n" + (1..800).joinToString("\n") { "  \"s$it\" : 1" } + "\n",
        )
        val style = DiagramStyle(
            UIUtil.getLabelFont(),
            java.awt.Color.BLACK,
            java.awt.Color.WHITE,
        )
        for ((name, code) in diagrams) {
            val image = MdDiagram
                .paint(
                    MdMermaid.parse(code) ?: error("$name: no diagram"),
                    style,
                )
                ?.image
                ?: continue
            val pixels = image.width.toLong() * image.height
            assertTrue(
                "$name: ${image.width} x ${image.height}",
                pixels <= MAX_DIAGRAM_PIXELS,
            )
        }
    }

    @Test
    fun `a link opens only web and mail addresses`() {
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
        ApplicationManager
            .getApplication()
            .replaceService(
                BrowserLauncher::class.java,
                launcher,
                testRootDisposable,
            )
        val links = listOf(
            "https://example.org/",
            "mailto:a@example.org",
            "smb://host/share",
            "vscode://x/y",
            "javascript:alert(1)",
        )
        preview(
            "# Done\n",
            "Done",
        ) { pane -> links.forEach { pane.fireHyperlinkUpdate(HyperlinkEvent(
            pane,
            HyperlinkEvent.EventType.ACTIVATED,
            null,
            it,
        )) } }
        assertEquals(links.take(2), opened.toList())
    }

    /**
     * A small image file of the repository that decodes to gigabytes of pixels, or a link to a device, is not loaded.
     */
    @Test
    fun `a local image bomb is not loaded`() {
        val dir = FileUtil.createTempDirectory("lite", null)
        val bomb = File(dir, "bomb.png")
        bomb.writeBytes(png(50_000, 50_000))
        val zero = File(dir, "zero.png")
        java.nio.file.Files.createSymbolicLink(
            zero.toPath(),
            File("/dev/zero").toPath(),
        )
        val images = MdImages(emptyMap())
        assertNull(
            "a ${bomb.length()} bytes PNG of 50 000 x 50 000 pixels is loaded",
            images.get(bomb.toURI().toURL()),
        )
        assertNull(
            "a link to /dev/zero is loaded",
            images.get(zero.toURI().toURL()),
        )
    }

    /** Swing lays out a paragraph, or a nested list, in a time that grows with its square, on the UI thread. */
    @Test
    fun `a long paragraph or a deep list lays out in linear time`() {
        LinearTime(20_000) { "[a](b) ".repeat(it) }.check(::layoutTime)
        LinearTime(600, text = ::deepList).check(::layoutTime)
    }

    /** A long line of `>` or of domain parts must not overflow the stack of the task and autolink regexes. */
    @Test
    fun `a long quote or autolink does not overflow the stack`() {
        val lines = listOf(
            "> ".repeat(10_000) + "- [ ] x",
            "<a@" + "b.".repeat(10_000) + "b>",
        )
        lines.forEach { text ->
            val highlighter = EditorHighlighterFactory
                .getInstance()
                .createEditorHighlighter(project, LightVirtualFile("a.md", text))
            highlighter.setText(text)
        }
    }

    /** Shift+F6 on a link must not rename a file out of the project, for example one of the home folder. */
    @Test
    fun `a rename never writes a file out of the project`() {
        val base = FileUtil.createTempDirectory("lite-l1", null)
        val outside = File(base, "outside/target.md")
            .apply { parentFile.mkdirs() }
            .apply { writeText("# T\n") }
        File(base, "project/readme.md")
            .apply { parentFile.mkdirs() }
            .writeText("[setup](../outside/target.md)\n")
        val fs = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
        val dir = fs.refreshAndFindFileByIoFile(File(base, "project")) ?: error("no folder at $base/project")
        com.intellij.testFramework.PsiTestUtil.addContentRoot(module, dir)
        try {
            val readme = dir.findChild("readme.md") ?: error("no readme.md in $dir")
            myFixture.configureFromExistingVirtualFile(readme)
            val offset = myFixture
                .file
                .text
                .indexOf("target")
            myFixture
                .editor
                .caretModel
                .moveToOffset(offset)
            val target = myFixture.file.findReferenceAt(offset)?.resolve() as? com.intellij.psi.PsiFile
                ?: error("the link has no target")
            assertEquals(
                fs.refreshAndFindFileByIoFile(outside),
                target.virtualFile,
            )
            assertFalse(com.intellij.psi.PsiManager.getInstance(project).isInProject(target))
            // the platform finds no rename for this file
            assertThrows(
                AssertionError::class.java,
                "No handler for this context",
            ) { myFixture.renameElementAtCaretUsingHandler("renamed.md") }
            assertTrue(
                "the file out of the project was renamed",
                outside.isFile,
            )
        } finally {
            com.intellij.testFramework.PsiTestUtil.removeContentEntry(module, dir)
        }
    }

    /** An image reader that fails with a runtime error leaves the image as its text, and the preview goes on. */
    @Test
    fun `an image whose reader fails is not loaded`() {
        val spi = FailingReaderSpi()
        val registry = javax.imageio.spi.IIORegistry.getDefaultInstance()
        registry.registerServiceProvider(spi)
        try {
            val file = File(
                FileUtil.createTempDirectory("lite", null),
                "bad.img",
            )
                .apply { writeBytes(FailingReaderSpi.MAGIC) }
            assertNull(MdImages(emptyMap()).get(file.toURI().toURL()))
        } finally {
            registry.deregisterServiceProvider(spi)
        }
    }

    @Test
    fun `an object tag creates no java component`() {
        preview(
            "<object classid=\"javax.swing.JLabel\"><param name=\"text\" value=\"made\"></object>\n\n# Done\n",
            "Done",
        ) { pane -> assertEmpty(components(pane)) }
    }

    /** The Markdown parser calls itself for each level: 2 000 nested quotes must not overflow the stack. */
    @Test
    fun `deep nesting does not overflow the preview`() {
        val markdown = listOf(
            "> ".repeat(2_000) + "x\n",
            (0 until 1_000).joinToString("") { "  ".repeat(it) + "- x\n" },
        )
        val failed = markdown
            .map { MdHtml.render(it, null) }
            .filter { "The preview failed" in it }
        assertEquals(emptyList<String>(), failed)
    }

    /** One file under two addresses uses the budget of pixels once. */
    @Test
    fun `one image under two addresses counts once`() {
        val dir = FileUtil.createTempDirectory("lite", null)
        val file = File(dir, "first.png").apply { writeBytes(png(8_000, 5_000)) }
        val images = MdImages(emptyMap())
        assertNotNull(images.get(file.toURI().toURL()))
        assertNotNull(
            "the same file through `./` is refused",
            images.get(File(dir, "./first.png").toURI().toURL()),
        )
    }

    @Test
    fun `raw html of a readme sends no request`() {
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
            val markdown = """
                <img src='$url/single-quotes.png'>
                <IMG SRC="$url/upper-case.png">
                <div style="background-image: url($url/style.png)">x</div>
                <table background="$url/table.png"><tr><td>x</td></tr></table>
                <input type="image" src="$url/input.png">

                # Done
                """
                .trimIndent()
            preview(
                markdown,
                "Done",
            ) { pane -> pane.paint(UIUtil.createImage(pane, 800, 600, 1).graphics) }
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertEmpty(requests)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `the html filter takes linear time on hostile input`() {
        val inputs = listOf(
            "<!--",
            "<style>",
            "<a ",
            "<a b=\"",
            "<a b='c' ",
            "</",
            "<<",
            "<a\n",
            "<a \"",
        )
        for (input in inputs) {
            LinearTime(
                50_000,
            ) { input.repeat(it / input.length) }
                .check { cpuTime { val _ = MdHtmlFilter.clean(it, null) } }
        }
    }

    /** The local images of a page share the budget of pixels of the diagrams. */
    @Test
    fun `the local images of a page share a budget of pixels`() {
        val dir = FileUtil.createTempDirectory("lite", null)
        val first = File(dir, "first.png").apply { writeBytes(png(8_000, 5_000)) }
        val second = File(dir, "second.png").apply { writeBytes(png(8_000, 5_000)) }
        val images = MdImages(emptyMap())
        assertNotNull(
            "an image of 40 million pixels is not loaded",
            images.get(first.toURI().toURL()),
        )
        assertNotNull(
            "an image that was loaded is not loaded again",
            images.get(first.toURI().toURL()),
        )
        assertNull(
            "80 million pixels are loaded in one page",
            images.get(second.toURI().toURL()),
        )
    }

    private fun components(container: Container): List<String> {
        return container
            .components
            .flatMap { listOf(it.javaClass.name) + ((it as? Container)?.let(::components) ?: emptyList()) }
    }

    /** A list of [depth] levels, each one level deeper than the one before. */
    private fun deepList(depth: Int): String {
        return (0 until depth).joinToString("") { "  ".repeat(it) + "- x\n" }
    }

    /**
     * The CPU time, in ms, of the preview of [markdown] on the UI thread: the document, then the layout of the pane.
     */
    private fun layoutTime(markdown: String): Long {
        val html = MdHtml.render(markdown, null)
        var time = 0L
        ApplicationManager
            .getApplication()
            .invokeAndWait {
                time = cpuTime {
                    val pane = JEditorPane().apply { editorKit = MdHtml.kit() }
                    pane.document = MdHtml.document(
                        pane.editorKit,
                        html,
                        MdImages(emptyMap()),
                    )
                    pane.setSize(800, 100)
                    pane.preferredSize
                }
            }
        return time
    }

    /** A PNG of [width] x [height] black pixels, one bit each: a few hundred KB on disk for 2.5 billion pixels. */
    private fun png(
        width: Int,
        height: Int,
    ): ByteArray {
        val out = java
            .io
            .ByteArrayOutputStream()
        val data = java
            .io
            .DataOutputStream(out)

        fun chunk(
            type: String,
            body: ByteArray,
        ) {
            val crc = java
                .util
                .zip
                .CRC32()
                .apply { update(type.toByteArray()) }
                .apply { update(body) }
            data.writeInt(body.size)
            data.write(type.toByteArray())
            data.write(body)
            data.writeInt(crc.value.toInt())
        }
        data.write(byteArrayOf(
            -119,
            80,
            78,
            71,
            13,
            10,
            26,
            10,
        ))
        val header = java.nio.ByteBuffer
            .allocate(13)
            .putInt(width)
            .putInt(height)
            .put(byteArrayOf(1, 0, 0, 0, 0))
        chunk("IHDR", header.array())
        val pixels = java
            .io
            .ByteArrayOutputStream()
        java
            .util
            .zip
            .DeflaterOutputStream(pixels, java.util.zip.Deflater(9))
            .use { z ->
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
        val file = myFixture
            .addFileToProject("readme.md", markdown)
            .virtualFile
        val editor = MdSplitEditorProvider().createEditor(project, file)
        try {
            val preview = (editor as TextEditorWithPreview).previewEditor as MdPreviewEditor
            PlatformTestUtil.waitWithEventsDispatching(
                "preview not rendered",
                { shown in preview.shownText },
                10,
            )
            check(UIUtil.findComponentOfType(
                preview.component,
                JEditorPane::class.java,
            ) ?: error("no preview pane"))
        } finally {
            Disposer.dispose(editor)
        }
    }
}

private class FailingReader(
    spi: javax.imageio.spi.ImageReaderSpi,
) : javax.imageio.ImageReader(
    spi,
) {
    override fun getHeight(imageIndex: Int): Int {
        throw IllegalStateException("a broken reader")
    }

    override fun getImageMetadata(imageIndex: Int): javax.imageio.metadata.IIOMetadata? {
        return null
    }

    override fun getImageTypes(imageIndex: Int): Iterator<javax.imageio.ImageTypeSpecifier> {
        return emptyList<javax.imageio.ImageTypeSpecifier>().iterator()
    }

    override fun getNumImages(allowSearch: Boolean): Int {
        return 1
    }

    override fun getStreamMetadata(): javax.imageio.metadata.IIOMetadata? {
        return null
    }

    override fun getWidth(imageIndex: Int): Int {
        throw IllegalStateException("a broken reader")
    }

    override fun read(
        imageIndex: Int,
        param: javax.imageio.ImageReadParam?,
    ): java.awt.image.BufferedImage {
        throw IllegalStateException("a broken reader")
    }
}

/** An image reader for a fake format that fails as a broken reader of a plugin does: with a runtime error. */
private class FailingReaderSpi : javax.imageio.spi.ImageReaderSpi(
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

    override fun createReaderInstance(extension: Any?): javax.imageio.ImageReader {
        return FailingReader(this)
    }

    override fun getDescription(locale: java.util.Locale?): String {
        return "A reader that fails, for the tests of Lite"
    }
}

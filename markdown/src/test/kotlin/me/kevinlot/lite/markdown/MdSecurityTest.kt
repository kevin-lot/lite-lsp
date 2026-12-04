package me.kevinlot.lite.markdown

import com.intellij.ide.browsers.BrowserLauncher
import com.intellij.ide.browsers.BrowserLauncherAppless
import com.intellij.ide.browsers.WebBrowser
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.util.ui.UIUtil
import java.awt.Container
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

    private companion object {
        /** 64 MB of RGB pixels. */
        const val MAX_DIAGRAM_PIXELS = 16_000_000L
    }
}

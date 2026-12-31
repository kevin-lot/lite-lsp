package me.kevinlot.lite.core

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.JComponent
import javax.swing.JLabel
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class LitePreviewTest : BasePlatformTestCase() {
    @Test
    fun `a closed preview shows no page`() {
        val file = myFixture
            .addFileToProject("a.txt", "one")
            .virtualFile
        val document = FileDocumentManager
            .getInstance()
            .getDocument(file)
            ?: error("no document for $file")
        val preview = TextPreviewEditor(file, document)
        // the UI thread waits here, so the page cannot show before the editor closes
        assertTrue(preview.read.await(10, TimeUnit.SECONDS))
        Thread.sleep(200)
        Disposer.dispose(preview)
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        assertEquals("", preview.label.text)
    }

    @Test
    fun `the page is made without a read action`() {
        val file = myFixture
            .addFileToProject("a.txt", "one")
            .virtualFile
        val editor = TextSplitEditorProvider().createEditor(project, file) as TextEditorWithPreview
        try {
            val preview = editor.previewEditor as TextPreviewEditor
            PlatformTestUtil.waitWithEventsDispatching(
                "first page not shown",
                { preview.label.text == "one" },
                10,
            )
            assertFalse(preview.locked)
        } finally {
            Disposer.dispose(editor)
        }
    }

    @Test
    fun `the preview follows the changes of the text`() {
        val file = myFixture
            .addFileToProject("a.txt", "one")
            .virtualFile
        val provider = TextSplitEditorProvider()
        assertTrue(provider.accept(project, file))
        val editor = provider.createEditor(project, file) as TextEditorWithPreview
        try {
            val preview = editor.previewEditor as TextPreviewEditor
            PlatformTestUtil.waitWithEventsDispatching(
                "first page not shown",
                { preview.label.text == "one" },
                10,
            )
            val document = editor.textEditor.editor.document
            WriteCommandAction.runWriteCommandAction(project) { document.setText("two") }
            PlatformTestUtil.waitWithEventsDispatching(
                "change not shown",
                { preview.label.text == "two" },
                10,
            )
        } finally {
            Disposer.dispose(editor)
        }
    }

    private class TextPreviewEditor(
        file: VirtualFile,
        document: Document,
    ) : LitePreviewEditor<String>(
        document,
        file,
        "Text",
    ) {
        val label = JLabel("")
        val read = CountDownLatch(1)

        /** True when a page was made with the read lock, which makes a key press wait. */
        @Volatile
        var locked = false

        init {
            schedule()
        }

        override fun getComponent(): JComponent {
            return label
        }

        override fun getPreferredFocusedComponent(): JComponent {
            return label
        }

        override fun read(text: CharSequence): String {
            locked = locked || ApplicationManager.getApplication().isReadAccessAllowed
            read.countDown()
            return text.toString()
        }

        override fun show(page: String) {
            label.text = page
        }
    }

    private class TextSplitEditorProvider : LiteSplitEditorProvider(
        EditorTypeId("lite-text-preview"),
        PlainTextFileType.INSTANCE,
        "Text",
        { _, file, document -> TextPreviewEditor(file, document) },
    )
}

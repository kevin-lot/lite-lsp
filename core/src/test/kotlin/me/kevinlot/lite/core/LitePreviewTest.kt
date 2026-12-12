package me.kevinlot.lite.core

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import javax.swing.JComponent
import javax.swing.JLabel

class LitePreviewTest : BasePlatformTestCase() {
    fun `test the preview follows the changes of the text`() {
        val file = myFixture.addFileToProject("a.txt", "one").virtualFile
        val provider = TextSplitEditorProvider()
        assertTrue(provider.accept(project, file))
        val editor = provider.createEditor(project, file) as TextEditorWithPreview
        try {
            val preview = editor.previewEditor as TextPreviewEditor
            PlatformTestUtil.waitWithEventsDispatching("first page not shown", { preview.label.text == "one" }, 10)
            val document = editor.textEditor.editor.document
            WriteCommandAction.runWriteCommandAction(project) { document.setText("two") }
            PlatformTestUtil.waitWithEventsDispatching("change not shown", { preview.label.text == "two" }, 10)
        } finally {
            Disposer.dispose(editor)
        }
    }

    private class TextPreviewEditor(
        project: Project,
        file: VirtualFile,
        private val document: Document,
    ) : LitePreviewEditor<String>(document, file, "Text", project) {
        val label = JLabel()

        init {
            schedule()
        }

        override fun getComponent(): JComponent = label

        override fun getPreferredFocusedComponent(): JComponent = label

        override fun read(): String = ReadAction.computeBlocking<String, RuntimeException> { document.text }

        override fun show(page: String) {
            label.text = page
        }
    }

    private class TextSplitEditorProvider :
        LiteSplitEditorProvider("lite-text-preview", PlainTextFileType.INSTANCE, "Text", ::TextPreviewEditor)
}

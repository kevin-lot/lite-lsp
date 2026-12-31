package me.kevinlot.lite.core

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.fileEditor.impl.text.TextEditorProvider
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.Alarm
import java.beans.PropertyChangeListener

/** The name of an editor in the saved state of a project: with another name, the IDE does not find the editor again. */
@JvmInline
value class EditorTypeId(
    val value: String,
)

/**
 * The preview of [document], in a tab called [name]. Shortly after each change, [read] makes the page again and [show]
 * displays it. The subclass calls [schedule] at the end of its `init` for the first page.
 */
abstract class LitePreviewEditor<T>(
    private val document: Document,
    private val file: VirtualFile,
    private val name: String,
) : UserDataHolderBase(), FileEditor {
    private companion object {
        const val CHANGE_DELAY = 300
    }

    private val alarm = Alarm(Alarm.ThreadToUse.POOLED_THREAD, this)

    init {
        document.addDocumentListener(
            object : DocumentListener {
                override fun documentChanged(event: DocumentEvent) {
                    schedule(CHANGE_DELAY)
                }
            },
            this,
        )
    }

    /**
     * The new page, of [text]. It runs on a background thread, without a read action: the user can type while it works.
     */
    protected abstract fun read(text: CharSequence): T

    /** Displays [page], on the UI thread. */
    protected abstract fun show(page: T)

    override fun addPropertyChangeListener(listener: PropertyChangeListener) {}

    override fun dispose() {}

    override fun getFile(): VirtualFile {
        return file
    }

    override fun getName(): String {
        return name
    }

    override fun isModified(): Boolean {
        return false
    }

    override fun isValid(): Boolean {
        return file.isValid
    }

    override fun removePropertyChangeListener(listener: PropertyChangeListener) {}

    override fun setState(state: FileEditorState) {}

    /**
     * Makes the page again after [delay] milliseconds, in place of the page that waits. A closed editor shows no page.
     */
    protected fun schedule(delay: Int = 0) {
        alarm.cancelAllRequests()
        alarm.addRequest(
            {
                val page = read(document.immutableCharSequence)
                ApplicationManager
                    .getApplication()
                    .invokeLater(
                        { show(page) },
                        ModalityState.any(),
                    ) { alarm.isDisposed }
            },
            delay,
        )
    }
}

/**
 * The files of [fileType] open as editor + preview (the toolbar switches to one of the two). The user reads [label].
 */
abstract class LiteSplitEditorProvider(
    private val editorTypeId: EditorTypeId,
    private val fileType: FileType,
    private val label: String,
    private val preview: (Project, VirtualFile, Document) -> FileEditor,
) : FileEditorProvider, DumbAware {
    override fun accept(
        project: Project,
        file: VirtualFile,
    ): Boolean {
        return file.fileType == fileType
    }

    override fun createEditor(
        project: Project,
        file: VirtualFile,
    ): FileEditor {
        val text = TextEditorProvider.getInstance().createEditor(project, file) as TextEditor
        val side = preview(project, file, text.editor.document)
        return TextEditorWithPreview(
            text,
            side,
            label,
            TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW,
        )
    }

    override fun getEditorTypeId(): String {
        return editorTypeId.value
    }

    override fun getPolicy(): FileEditorPolicy {
        return FileEditorPolicy.HIDE_DEFAULT_EDITOR
    }
}

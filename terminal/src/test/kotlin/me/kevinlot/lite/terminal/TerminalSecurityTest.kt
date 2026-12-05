package me.kevinlot.lite.terminal

import com.intellij.openapi.editor.EditorFactory
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.BorderLayout
import javax.swing.JPanel
import javax.swing.JTextField

/** The proofs of the terminal findings of SECURITY-REPORT.md (domain "terminal"). */
class TerminalSecurityTest : BasePlatformTestCase() {
    /** S14: the search bar of a reworked terminal sits in the header of its editor, inside the view. */
    fun `test a key typed in the search bar of a terminal stays there`() {
        val factory = EditorFactory.getInstance()
        val document = factory.createDocument("$ ")
        val editor = factory.createViewer(document)
        try {
            val search = JTextField()
            editor.setHeaderComponent(search)
            val view = JPanel(BorderLayout()).apply { add(editor.component) }
            assertTrue("the terminal's own input", TerminalKeys.isInput(editor.contentComponent, view))
            assertFalse("the search field", TerminalKeys.isInput(search, view))
        } finally {
            factory.releaseEditor(editor)
        }
    }
}

package me.kevinlot.lite.terminal

import com.intellij.openapi.editor.EditorFactory
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.BorderLayout
import javax.swing.JPanel
import javax.swing.JTextField
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A key typed in a text field of the terminal must not reach the program. */
@RunWith(JUnit4::class)
class TerminalSecurityTest : BasePlatformTestCase() {
    /** The search bar of a reworked terminal sits in the header of its editor, inside the view. */
    @Test
    fun `a key typed in the search bar of a terminal stays there`() {
        val factory = EditorFactory.getInstance()
        val document = factory.createDocument("$ ")
        val editor = factory.createViewer(document)
        try {
            val search = JTextField()
            editor.setHeaderComponent(search)
            val view = JPanel(BorderLayout()).apply { add(editor.component) }
            assertTrue(
                "the terminal's own input",
                TerminalKeys.isInput(editor.contentComponent, view),
            )
            assertFalse(
                "the search field",
                TerminalKeys.isInput(search, view),
            )
        } finally {
            factory.releaseEditor(editor)
        }
    }
}

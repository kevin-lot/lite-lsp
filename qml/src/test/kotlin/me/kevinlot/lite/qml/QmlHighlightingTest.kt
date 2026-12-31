package me.kevinlot.lite.qml

import com.intellij.openapi.actionSystem.IdeActions
import me.kevinlot.lite.core.annotated
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors and editor helpers (comments, rainbow brackets). */
@RunWith(JUnit4::class)
class QmlHighlightingTest : QmlTestCase() {
    @Test
    fun `a soft keyword of an expression keeps the JavaScript color`() {
        assertEquals(
            "Item:TYPE onMoved:HANDLER of:TS_KEYWORD",
            annotated("Item {\n  onMoved: { for (const a of []) {} }\n}"),
        )
    }

    @Test
    fun `comment line`() {
        myFixture.configureByText(
            "Main.qml",
            "Item {\n  wid<caret>th: 1\n}\n",
        )
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("Item {\n//  width: 1\n}\n")
    }

    @Test
    fun `document structure is colored by kind`() {
        assertEquals(
            "QtQuick:MODULE Item:TYPE id:KEYWORD root:ID property:KEYWORD int:TYPE count:PROPERTY signal:KEYWORD "
            + "moved:SIGNAL int:TYPE "
            + "x:PROPERTY Mode:TYPE Off:PROPERTY On:PROPERTY component:KEYWORD Card:TYPE Item:TYPE onMoved:HANDLER "
            + "Layout:TYPE "
            + "fillWidth:PROPERTY width:PROPERTY",
            annotated(document),
        )
    }

    private fun annotated(code: String): String {
        return myFixture.annotated("Main.qml", code, "QML_", "TS_KEYWORD")
    }
}

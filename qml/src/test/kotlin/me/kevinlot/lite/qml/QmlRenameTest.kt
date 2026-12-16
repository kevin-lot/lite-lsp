package me.kevinlot.lite.qml

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class QmlRenameTest : QmlTestCase() {
    @Test
    fun `rename document renames its uses`() {
        val use = myFixture.addFileToProject("Main.qml", "Item {\n  MyButton {}\n  property MyButton other\n}\n")
        myFixture.renameElement(myFixture.addFileToProject("MyButton.qml", "Item {}\n"), "Knob.qml")
        assertEquals("Item {\n  Knob {}\n  property Knob other\n}\n", use.text)
    }

    @Test
    fun `rename enum value follows javascript`() {
        myFixture.configureByText("Main.qml", "Item {\n  enum Mode { Off, O<caret>n }\n  property int m: Main.On\n}\n")
        myFixture.renameElementAtCaret("Lit")
        myFixture.checkResult("Item {\n  enum Mode { Off, Lit }\n  property int m: Main.Lit\n}\n")
    }

    @Test
    fun `rename id`() {
        myFixture.configureByText("Main.qml", "Item {\n  id: ro<caret>ot\n  Item { width: root.width }\n}\n")
        myFixture.renameElementAtCaret("main")
        myFixture.checkResult("Item {\n  id: main\n  Item { width: main.width }\n}\n")
    }

    @Test
    fun `rename inline component follows its uses`() {
        myFixture.configureByText("Main.qml", "Item {\n  component Ca<caret>rd: Item {}\n  Card {}\n  property Card first\n}\n")
        myFixture.renameElementAtCaret("Tile")
        myFixture.checkResult("Item {\n  component Tile: Item {}\n  Tile {}\n  property Tile first\n}\n")
    }

    @Test
    fun `rename property follows bindings and handlers`() {
        myFixture.configureByText(
            "Main.qml",
            "Item {\n  id: root\n  property int cou<caret>nt: 0\n  count: 1\n  onCountChanged: console.log(root.count)\n}\n",
        )
        myFixture.renameElementAtCaret("total")
        myFixture.checkResult("Item {\n  id: root\n  property int total: 0\n  total: 1\n  onTotalChanged: console.log(root.total)\n}\n")
    }

    @Test
    fun `rename signal follows its handler`() {
        myFixture.configureByText("Main.qml", "Item {\n  signal mov<caret>ed(int x)\n  onMoved: {}\n}\n")
        myFixture.renameElementAtCaret("dragged")
        myFixture.checkResult("Item {\n  signal dragged(int x)\n  onDragged: {}\n}\n")
    }
}

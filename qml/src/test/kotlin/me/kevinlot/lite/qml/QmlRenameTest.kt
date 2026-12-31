package me.kevinlot.lite.qml

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class QmlRenameTest : QmlTestCase() {
    @Test
    fun `rename document renames its uses`() {
        val use = myFixture.addFileToProject(
            "Main.qml",
            "Item {\n  MyButton {}\n  property MyButton other\n}\n",
        )
        myFixture.renameElement(
            myFixture.addFileToProject("MyButton.qml", "Item {}\n"),
            "Knob.qml",
        )
        assertEquals(
            "Item {\n  Knob {}\n  property Knob other\n}\n",
            use.text,
        )
    }

    @Test
    fun `rename document renames its uses in javascript`() {
        val use = myFixture.addFileToProject(
            "Main.qml",
            "Item {\n  property int m: Mode.On\n}\n",
        )
        myFixture.renameElement(
            myFixture.addFileToProject(
                "Mode.qml",
                "Item {\n  enum Kind { Off, On }\n}\n",
            ),
            "State.qml",
        )
        assertEquals(
            "Item {\n  property int m: State.On\n}\n",
            use.text,
        )
    }

    @Test
    fun `rename document to a name with two extensions writes only the name of its type`() {
        val use = myFixture.addFileToProject(
            "Main.qml",
            "Item {\n  Form {}\n  property int m: Form.On\n}\n",
        )
        val form = myFixture.addFileToProject(
            "Form.qml",
            "Item {\n  enum Kind { Off, On }\n}\n",
        )
        myFixture.renameElement(form, "Panel.ui.qml")
        assertEquals(
            "Item {\n  Panel {}\n  property int m: Panel.On\n}\n",
            use.text,
        )
    }

    @Test
    fun `rename enum value follows javascript`() {
        myFixture.checkRename(
            "On",
            "Lit",
            TestFile(
                "Main.qml",
                "Item {\n  enum Mode { Off, <caret>On }\n  property int m: Main.<ref>On\n}\n",
            ),
        )
    }

    @Test
    fun `rename id`() {
        myFixture.checkRename(
            "root",
            "main",
            TestFile(
                "Main.qml",
                "Item {\n  id: <caret>root\n  Item { width: <ref>root.width }\n}\n",
            ),
        )
    }

    @Test
    fun `rename inline component follows its uses`() {
        myFixture.checkRename(
            "Card",
            "Tile",
            TestFile(
                "Main.qml",
                "Item {\n  component <caret>Card: Item {}\n  <ref>Card {}\n  property <ref>Card first\n}\n",
            ),
        )
    }

    @Test
    fun `rename javascript file keeps the name of its import`() {
        val code = "import \"util.js\" as Util\nItem {\n  width: Util.size()\n}\n"
        val use = myFixture.addFileToProject("Main.qml", code)
        myFixture.renameElement(
            myFixture.addFileToProject(
                "util.js",
                "function size() { return 1; }\n",
            ),
            "tools.js",
        )
        assertEquals(code, use.text)
    }

    @Test
    fun `rename property follows bindings and handlers`() {
        myFixture.configureByText(
            "Main.qml",
            "Item {\n  id: root\n  property int cou<caret>nt: 0\n  count: 1\n  onCountChanged: "
            + "console.log(root.count)\n}\n",
        )
        myFixture.renameElementAtCaret("total")
        myFixture.checkResult("Item {\n  id: root\n  property int total: 0\n  total: 1\n  onTotalChanged: console.log(root.total)\n}\n")
    }

    @Test
    fun `rename signal follows its handler`() {
        myFixture.configureByText(
            "Main.qml",
            "Item {\n  signal mov<caret>ed(int x)\n  onMoved: {}\n}\n",
        )
        myFixture.renameElementAtCaret("dragged")
        myFixture.checkResult("Item {\n  signal dragged(int x)\n  onDragged: {}\n}\n")
    }
}

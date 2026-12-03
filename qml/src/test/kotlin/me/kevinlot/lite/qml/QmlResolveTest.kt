package me.kevinlot.lite.qml

import com.intellij.psi.PsiPolyVariantReference
import me.kevinlot.lite.qml.resolve.QmlEnvironment

/** Ctrl/Cmd+Click: what each reference resolves to. */
class QmlResolveTest : QmlTestCase() {
    private fun one(code: String) = check("Main.qml" to code)

    /** <ref> in [code] resolves into the Qt file [qtFile] (skipped without a Qt installation). */
    private fun qt(
        code: String,
        qtFile: String,
    ) {
        if (!hasQt) return
        var text = code.trimIndent()
        val r = text.indexOf("<ref>")
        text = text.removeRange(r, r + 5)
        val file = myFixture.configureByText("Main.qml", text)
        val ref = file.findReferenceAt(r) as? PsiPolyVariantReference ?: error("no reference at <ref>")
        val targets = ref.multiResolve(false).mapNotNull { it.element }
        assertTrue(
            "resolved to ${targets.map { "${it.containingFile?.name}: ${it.text.take(60)}" }}",
            targets.any {
                it.containingFile?.name == qtFile
            },
        )
    }

    fun `test id from javascript`() = one("Item {\n  id: <def>root\n  property int x: 1\n  Item { width: <ref>root.x }\n}")

    fun `test property from javascript`() = one("Item {\n  property int <def>count: 0\n  Item { width: <ref>count }\n}")

    fun `test member through id`() = one("Item {\n  id: root\n  property int <def>count: 0\n  Item { width: root.<ref>count }\n}")

    fun `test binding to own property`() = one("Item {\n  property int <def>count\n  <ref>count: 2\n}")

    fun `test property change handler`() = one("Item {\n  property int <def>count\n  <ref>onCountChanged: {}\n}")

    fun `test signal handler`() = one("Item {\n  signal <def>moved(int x)\n  <ref>onMoved: x => x\n}")

    fun `test function member`() = one("Item {\n  function <def>reset() {}\n  Item { width: <ref>reset() }\n}")

    fun `test enum value`() = one("Item {\n  enum Mode { Off, <def>On }\n  property int m: Main.<ref>On\n}")

    fun `test inline component`() = one("Item {\n  component <def>Card: Item {}\n  <ref>Card {}\n}")

    fun `test sibling document type`() = resolve.toFile(
        "MyButton.qml",
        "MyButton.qml" to "Item {}",
        "Main.qml" to "Item { <ref>MyButton {} }",
    )

    fun `test property of sibling type`() = check(
        "MyButton.qml" to "Item { property string <def>label }",
        "Main.qml" to "Item { MyButton { <ref>label: \"x\" } }",
    )

    fun `test javascript member of sibling type`() = check(
        "MyButton.qml" to "Item { property string <def>label }",
        "Main.qml" to "Item {\n  MyButton { id: b }\n  Item { visible: b.<ref>label }\n}",
    )

    fun `test inherited member of sibling type`() = check(
        "Base.qml" to "Item { property int <def>size }",
        "MyButton.qml" to "Base {}",
        "Main.qml" to "Item { MyButton { <ref>size: 2 } }",
    )

    fun `test group property`() = check(
        "MyFont.qml" to "Item { property bool <def>bold }",
        "Main.qml" to "Item {\n  property MyFont font: MyFont {}\n  font { <ref>bold: true }\n}",
    )

    fun `test directory import`() = resolve.toFile(
        "widgets/Badge.qml",
        "widgets/Badge.qml" to "Item {}",
        "Main.qml" to "import \"widgets\"\nItem { <ref>Badge {} }",
    )

    fun `test quickshell qs module`() = resolve.toFile(
        "shell/Widgets/NButton.qml",
        "shell/shell.qml" to "Item {}",
        "shell/Widgets/NButton.qml" to "Item {}",
        "shell/Modules/Bar.qml" to "import qs.Widgets\nItem { <ref>NButton {} }",
    )

    fun `test javascript resource`() = check(
        "util.js" to "function <def>fmt(v) { return v }",
        "Main.qml" to "import \"util.js\" as Util\nItem { width: Util.<ref>fmt(1) }",
    )

    fun `test singleton from javascript`() = check(
        "Style.qml" to "pragma Singleton\nimport QtQuick\nQtObject { property int <def>marginM: 4 }",
        "Main.qml" to "Item { width: Style.<ref>marginM }",
    )

    fun `test aliased directory import`() = resolve.toFile(
        "widgets/Badge.qml",
        "widgets/Badge.qml" to "Item {}",
        "Main.qml" to "import \"widgets\" as W\nItem { W.<ref>Badge {} }",
    )

    fun `test binding to a behavior target`() = one("Item {\n  property int <def>count\n  Behavior on <ref>count {}\n}")

    fun `test dotted binding into a property object`() = check(
        "MyFont.qml" to "Item { property bool <def>bold }",
        "Main.qml" to "Item {\n  property MyFont font: MyFont {}\n  font.<ref>bold: true\n}",
    )

    fun `test dotted project module`() = resolve.toFile(
        "acme/Shapes/Tri.qml",
        "acme/Shapes/Tri.qml" to "Item {}",
        "Main.qml" to "import acme.Shapes\nItem { <ref>Tri {} }",
    )

    fun `test enum value of another document`() = check(
        "Panel.qml" to "Item { enum Mode { Off, <def>On } }",
        "Main.qml" to "Item { property int m: Panel.<ref>On }",
    )

    fun `test explicit changed signal handler`() = one("Item {\n  signal <def>dataChanged()\n  <ref>onDataChanged: {}\n}")

    fun `test function of another document through its id`() = check(
        "MyButton.qml" to "Item { function <def>reset() {} }",
        "Main.qml" to "Item {\n  MyButton { id: b }\n  Item { visible: b.<ref>reset() }\n}",
    )

    fun `test inline component base type`() = resolve.toFile(
        "MyButton.qml",
        "MyButton.qml" to "Item {}",
        "Main.qml" to "Item { component Card: <ref>MyButton {} }",
    )

    fun `test inline component member`() = one("Item {\n  component Card: Item { property int <def>pad }\n  Card { <ref>pad: 1 }\n}")

    fun `test inline component of another document`() = check(
        "Cards.qml" to "Item { component <def>Card: Item {} }",
        "Main.qml" to "Item { Cards.<ref>Card {} }",
    )

    fun `test inline component root from javascript`() = one(
        "Item {\n  component Card: Item {\n    property int <def>pad\n    Item { width: <ref>pad }\n  }\n}",
    )

    fun `test javascript member through a typed property`() = check(
        "MyButton.qml" to "Item { property string <def>label }",
        "Main.qml" to "Item {\n  property MyButton button\n  Item { visible: button.<ref>label }\n}",
    )

    fun `test javascript member through an alias property`() = one(
        "Item {\n  id: root\n  property alias inner: box\n  Item { id: box; property int <def>size }\n  Item { width: root.inner.<ref>size }\n}",
    )

    fun `test list property element type`() = resolve.toFile(
        "MyButton.qml",
        "MyButton.qml" to "Item {}",
        "Main.qml" to "Item { property list<<ref>MyButton> buttons }",
    )

    fun `test module qmldir import is followed`() = resolve.toFile(
        "KitBase/Knob.qml",
        "Kit/qmldir" to "module Kit\nimport KitBase",
        "KitBase/Knob.qml" to "Item {}",
        "Main.qml" to "import Kit\nItem { <ref>Knob {} }",
    )

    fun `test module qmldir names a document`() = resolve.toFile(
        "Forms/impl/SquareImpl.qml",
        "Forms/qmldir" to "module Forms\nSquare 1.0 impl/SquareImpl.qml",
        "Forms/impl/SquareImpl.qml" to "Item {}",
        "Main.qml" to "import Forms\nItem { <ref>Square {} }",
    )

    fun `test property type`() = resolve.toFile(
        "MyButton.qml",
        "MyButton.qml" to "Item {}",
        "Main.qml" to "Item { property <ref>MyButton button }",
    )

    fun `test qmldir of the document folder`() = resolve.toFile(
        "impl/FancyImpl.qml",
        "qmldir" to "Fancy 1.0 impl/FancyImpl.qml",
        "impl/FancyImpl.qml" to "Item {}",
        "Main.qml" to "Item { <ref>Fancy {} }",
    )

    fun `test quickshell module needs the shell config`() = unresolved(
        "Widgets/NButton.qml" to "Item {}",
        "Modules/Bar.qml" to "import qs.Widgets\nItem { <ref>NButton {} }",
    )

    fun `test quickshell root module`() = resolve.toFile(
        "conf/Bar.qml",
        "conf/shell.qml" to "Item {}",
        "conf/Bar.qml" to "Item {}",
        "conf/Modules/Panel.qml" to "import qs\nItem { <ref>Bar {} }",
    )

    fun `test required inherited property`() = check(
        "MyButton.qml" to "Item { property string <def>label }",
        "Main.qml" to "Item { MyButton { required <ref>label } }",
    )

    fun `test signal handler of sibling type`() = check(
        "MyButton.qml" to "Item { signal <def>pressed() }",
        "Main.qml" to "Item { MyButton { <ref>onPressed: {} } }",
    )

    fun `test signal parameter type`() = resolve.toFile(
        "MyButton.qml",
        "MyButton.qml" to "Item {}",
        "Main.qml" to "Item { signal picked(button: <ref>MyButton) }",
    )

    fun `test var property is untyped`() = unresolved("Main.qml" to "Item {\n  property var data\n  Item { width: data.<ref>size }\n}")

    fun `test quickshell root is the folder of shell qml`() {
        val panel = myFixture.addFileToProject("conf/Modules/Panel.qml", "Item {}").virtualFile
        assertNull(QmlEnvironment.quickshellRoot(panel, project))
        assertEmpty(QmlEnvironment.moduleDirs("qs.Modules", panel, project))
        myFixture.addFileToProject("conf/shell.qml", "Item {}")
        assertEquals("/src/conf", QmlEnvironment.quickshellRoot(panel, project)?.path)
        assertEquals(listOf("/src/conf"), QmlEnvironment.moduleDirs("qs", panel, project).map { it.path })
        assertEquals(listOf("/src/conf/Modules"), QmlEnvironment.moduleDirs("qs.Modules", panel, project).map { it.path })
    }

    fun `test qt property`() = qt("import QtQuick\nItem { <ref>width: 1 }", "plugins.qmltypes")

    fun `test qt inherited property`() = qt("import QtQuick\nRectangle { <ref>width: 1 }", "plugins.qmltypes")

    fun `test qt attached property`() {
        qt("import QtQuick\nimport QtQuick.Layouts\nColumnLayout { Item { Layout.<ref>fillWidth: true } }", "plugins.qmltypes")
    }

    fun `test component on completed`() = qt("import QtQuick\nItem { Component.<ref>onCompleted: {} }", "plugins.qmltypes")

    fun `test grouped qt property`() = qt("import QtQuick\nItem { anchors.<ref>fill: parent }", "plugins.qmltypes")

    fun `test javascript global`() = qt("import QtQuick\nItem { width: Math.<ref>max(1, 2) }", "jsroot.qmltypes")

    fun `test parent member`() = qt("import QtQuick\nItem { Item { width: parent.<ref>width } }", "plugins.qmltypes")

    fun `test qt enum value`() = qt("import QtQuick\nText { horizontalAlignment: Text.<ref>AlignHCenter }", "plugins.qmltypes")
}

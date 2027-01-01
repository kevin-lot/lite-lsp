package me.kevinlot.lite.qml

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.withExcluded
import me.kevinlot.lite.qml.psi.QmlModuleUri
import me.kevinlot.lite.qml.resolve.QmlEnvironment
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Ctrl/Cmd+Click: what each reference resolves to. */
@RunWith(JUnit4::class)
class QmlResolveTest : QmlTestCase() {
    @Test
    fun `aliased directory import`() {
        resolve.toFile(
            "widgets/Badge.qml",
            TestFile("widgets/Badge.qml", "Item {}"),
            TestFile(
                "Main.qml",
                "import \"widgets\" as W\nItem { W.<ref>Badge {} }",
            ),
        )
    }

    @Test
    fun `binding to a behavior target`() {
        one("Item {\n  property int <def>count\n  Behavior on <ref>count {}\n}")
    }

    @Test
    fun `binding to own property`() {
        one("Item {\n  property int <def>count\n  <ref>count: 2\n}")
    }

    @Test
    fun `component on completed`() {
        qt(
            "import QtQuick\nItem { Component.<ref>onCompleted: {} }",
            "plugins.qmltypes",
        )
    }

    @Test
    fun `directory import`() {
        resolve.toFile(
            "widgets/Badge.qml",
            TestFile("widgets/Badge.qml", "Item {}"),
            TestFile(
                "Main.qml",
                "import \"widgets\"\nItem { <ref>Badge {} }",
            ),
        )
    }

    @Test
    fun `dotted binding into a property object`() {
        check(
            TestFile(
                "MyFont.qml",
                "Item { property bool <def>bold }",
            ),
            TestFile(
                "Main.qml",
                "Item {\n  property MyFont font: MyFont {}\n  font.<ref>bold: true\n}",
            ),
        )
    }

    @Test
    fun `dotted project module`() {
        resolve.toFile(
            "acme/Shapes/Tri.qml",
            TestFile("acme/Shapes/Tri.qml", "Item {}"),
            TestFile(
                "Main.qml",
                "import acme.Shapes\nItem { <ref>Tri {} }",
            ),
        )
    }

    @Test
    fun `enum value`() {
        one("Item {\n  enum Mode { Off, <def>On }\n  property int m: Main.<ref>On\n}")
    }

    @Test
    fun `enum value of another document`() {
        check(
            TestFile(
                "Panel.qml",
                "Item { enum Mode { Off, <def>On } }",
            ),
            TestFile(
                "Main.qml",
                "Item { property int m: Panel.<ref>On }",
            ),
        )
    }

    @Test
    fun `explicit changed signal handler`() {
        one("Item {\n  signal <def>dataChanged()\n  <ref>onDataChanged: {}\n}")
    }

    @Test
    fun `function member`() {
        one("Item {\n  function <def>reset() {}\n  Item { width: <ref>reset() }\n}")
    }

    @Test
    fun `function of another document through its id`() {
        check(
            TestFile(
                "MyButton.qml",
                "Item { function <def>reset() {} }",
            ),
            TestFile(
                "Main.qml",
                "Item {\n  MyButton { id: b }\n  Item { visible: b.<ref>reset() }\n}",
            ),
        )
    }

    @Test
    fun `group property`() {
        check(
            TestFile(
                "MyFont.qml",
                "Item { property bool <def>bold }",
            ),
            TestFile(
                "Main.qml",
                "Item {\n  property MyFont font: MyFont {}\n  font { <ref>bold: true }\n}",
            ),
        )
    }

    @Test
    fun `grouped qt property`() {
        qt(
            "import QtQuick\nItem { anchors.<ref>fill: parent }",
            "plugins.qmltypes",
        )
    }

    @Test
    fun `id from javascript`() {
        one("Item {\n  id: <def>root\n  property int x: 1\n  Item { width: <ref>root.x }\n}")
    }

    @Test
    fun `inherited member of sibling type`() {
        check(
            TestFile(
                "Base.qml",
                "Item { property int <def>size }",
            ),
            TestFile("MyButton.qml", "Base {}"),
            TestFile(
                "Main.qml",
                "Item { MyButton { <ref>size: 2 } }",
            ),
        )
    }

    @Test
    fun `inline component`() {
        one("Item {\n  component <def>Card: Item {}\n  <ref>Card {}\n}")
    }

    @Test
    fun `inline component base type`() {
        resolve.toFile(
            "MyButton.qml",
            TestFile("MyButton.qml", "Item {}"),
            TestFile(
                "Main.qml",
                "Item { component Card: <ref>MyButton {} }",
            ),
        )
    }

    @Test
    fun `inline component member`() {
        one("Item {\n  component Card: Item { property int <def>pad }\n  Card { <ref>pad: 1 }\n}")
    }

    @Test
    fun `inline component of another document`() {
        check(
            TestFile(
                "Cards.qml",
                "Item { component <def>Card: Item {} }",
            ),
            TestFile(
                "Main.qml",
                "Item { Cards.<ref>Card {} }",
            ),
        )
    }

    @Test
    fun `inline component root from javascript`() {
        one("Item {\n  component Card: Item {\n    property int <def>pad\n    Item { width: <ref>pad }\n  }\n}")
    }

    @Test
    fun `javascript global`() {
        qt(
            "import QtQuick\nItem { width: Math.<ref>max(1, 2) }",
            "jsroot.qmltypes",
        )
    }

    @Test
    fun `javascript member of sibling type`() {
        check(
            TestFile(
                "MyButton.qml",
                "Item { property string <def>label }",
            ),
            TestFile(
                "Main.qml",
                "Item {\n  MyButton { id: b }\n  Item { visible: b.<ref>label }\n}",
            ),
        )
    }

    @Test
    fun `javascript member through a typed property`() {
        check(
            TestFile(
                "MyButton.qml",
                "Item { property string <def>label }",
            ),
            TestFile(
                "Main.qml",
                "Item {\n  property MyButton button\n  Item { visible: button.<ref>label }\n}",
            ),
        )
    }

    @Test
    fun `javascript member through an alias property`() {
        one(
            "Item {\n  id: root\n  property alias inner: box\n  Item { id: box; property int <def>size }\n  Item { "
            + "width: "
            + "root.inner.<ref>size }\n}",
        )
    }

    @Test
    fun `javascript resource`() {
        check(
            TestFile(
                "util.js",
                "function <def>fmt(v) { return v }",
            ),
            TestFile(
                "Main.qml",
                "import \"util.js\" as Util\nItem { width: Util.<ref>fmt(1) }",
            ),
        )
    }

    @Test
    fun `list property element type`() {
        resolve.toFile(
            "MyButton.qml",
            TestFile("MyButton.qml", "Item {}"),
            TestFile(
                "Main.qml",
                "Item { property list<<ref>MyButton> buttons }",
            ),
        )
    }

    @Test
    fun `member through id`() {
        one("Item {\n  id: root\n  property int <def>count: 0\n  Item { width: root.<ref>count }\n}")
    }

    @Test
    fun `module of the project in an excluded folder`() {
        myFixture.withExcluded(
            "build",
        ) {
            resolve.toFile(
                "Lib/Badge.qml",
                TestFile("Lib/Badge.qml", "Item {}"),
                TestFile(
                    "build/Main.qml",
                    "import Lib\nItem { <ref>Badge {} }",
                ),
            )
        }
    }

    @Test
    fun `module qmldir import is followed`() {
        resolve.toFile(
            "KitBase/Knob.qml",
            TestFile(
                "Kit/qmldir",
                "module Kit\nimport KitBase",
            ),
            TestFile("KitBase/Knob.qml", "Item {}"),
            TestFile(
                "Main.qml",
                "import Kit\nItem { <ref>Knob {} }",
            ),
        )
    }

    @Test
    fun `module qmldir names a document`() {
        resolve.toFile(
            "Forms/impl/SquareImpl.qml",
            TestFile(
                "Forms/qmldir",
                "module Forms\nSquare 1.0 impl/SquareImpl.qml",
            ),
            TestFile("Forms/impl/SquareImpl.qml", "Item {}"),
            TestFile(
                "Main.qml",
                "import Forms\nItem { <ref>Square {} }",
            ),
        )
    }

    @Test
    fun `parent member`() {
        qt(
            "import QtQuick\nItem { Item { width: parent.<ref>width } }",
            "plugins.qmltypes",
        )
    }

    @Test
    fun `property change handler`() {
        one("Item {\n  property int <def>count\n  <ref>onCountChanged: {}\n}")
    }

    @Test
    fun `property from javascript`() {
        one("Item {\n  property int <def>count: 0\n  Item { width: <ref>count }\n}")
    }

    @Test
    fun `property of sibling type`() {
        check(
            TestFile(
                "MyButton.qml",
                "Item { property string <def>label }",
            ),
            TestFile(
                "Main.qml",
                "Item { MyButton { <ref>label: \"x\" } }",
            ),
        )
    }

    @Test
    fun `property type`() {
        resolve.toFile(
            "MyButton.qml",
            TestFile("MyButton.qml", "Item {}"),
            TestFile(
                "Main.qml",
                "Item { property <ref>MyButton button }",
            ),
        )
    }

    @Test
    fun `qmldir of the document folder`() {
        resolve.toFile(
            "impl/FancyImpl.qml",
            TestFile("qmldir", "Fancy 1.0 impl/FancyImpl.qml"),
            TestFile("impl/FancyImpl.qml", "Item {}"),
            TestFile("Main.qml", "Item { <ref>Fancy {} }"),
        )
    }

    @Test
    fun `qt attached property`() {
        qt(
            "import QtQuick\nimport QtQuick.Layouts\nColumnLayout { Item { Layout.<ref>fillWidth: true } }",
            "plugins.qmltypes",
        )
    }

    @Test
    fun `qt enum value`() {
        qt(
            "import QtQuick\nText { horizontalAlignment: Text.<ref>AlignHCenter }",
            "plugins.qmltypes",
        )
    }

    @Test
    fun `qt inherited property`() {
        qt(
            "import QtQuick\nRectangle { <ref>width: 1 }",
            "plugins.qmltypes",
        )
    }

    @Test
    fun `qt property`() {
        qt(
            "import QtQuick\nItem { <ref>width: 1 }",
            "plugins.qmltypes",
        )
    }

    @Test
    fun `quickshell module needs the shell config`() {
        unresolved(
            TestFile("Widgets/NButton.qml", "Item {}"),
            TestFile(
                "Modules/Bar.qml",
                "import qs.Widgets\nItem { <ref>NButton {} }",
            ),
        )
    }

    @Test
    fun `quickshell qs module`() {
        resolve.toFile(
            "shell/Widgets/NButton.qml",
            TestFile("shell/shell.qml", "Item {}"),
            TestFile("shell/Widgets/NButton.qml", "Item {}"),
            TestFile(
                "shell/Modules/Bar.qml",
                "import qs.Widgets\nItem { <ref>NButton {} }",
            ),
        )
    }

    @Test
    fun `quickshell root is the folder of shell qml`() {
        val panel = myFixture
            .addFileToProject("conf/Modules/Panel.qml", "Item {}")
            .virtualFile
        assertNull(QmlEnvironment.quickshellRoot(
            panel,
            project,
        ))
        assertEmpty(QmlEnvironment.moduleDirs(
            QmlModuleUri("qs.Modules"),
            panel,
            project,
        ))
        myFixture.addFileToProject("conf/shell.qml", "Item {}")
        assertEquals(
            "/src/conf",
            QmlEnvironment.quickshellRoot(panel, project)?.path,
        )
        assertEquals(
            listOf("/src/conf"),
            QmlEnvironment.moduleDirs(QmlModuleUri("qs"), panel, project).map { it.path },
        )
        assertEquals(
            listOf("/src/conf/Modules"),
            QmlEnvironment.moduleDirs(
                QmlModuleUri("qs.Modules"),
                panel,
                project,
            ).map { it.path },
        )
    }

    @Test
    fun `quickshell root module`() {
        resolve.toFile(
            "conf/Bar.qml",
            TestFile("conf/shell.qml", "Item {}"),
            TestFile("conf/Bar.qml", "Item {}"),
            TestFile(
                "conf/Modules/Panel.qml",
                "import qs\nItem { <ref>Bar {} }",
            ),
        )
    }

    @Test
    fun `required inherited property`() {
        check(
            TestFile(
                "MyButton.qml",
                "Item { property string <def>label }",
            ),
            TestFile(
                "Main.qml",
                "Item { MyButton { required <ref>label } }",
            ),
        )
    }

    @Test
    fun `sibling document type`() {
        resolve.toFile(
            "MyButton.qml",
            TestFile("MyButton.qml", "Item {}"),
            TestFile("Main.qml", "Item { <ref>MyButton {} }"),
        )
    }

    @Test
    fun `signal handler`() {
        one("Item {\n  signal <def>moved(int x)\n  <ref>onMoved: x => x\n}")
    }

    @Test
    fun `signal handler of sibling type`() {
        check(
            TestFile(
                "MyButton.qml",
                "Item { signal <def>pressed() }",
            ),
            TestFile(
                "Main.qml",
                "Item { MyButton { <ref>onPressed: {} } }",
            ),
        )
    }

    @Test
    fun `signal parameter type`() {
        resolve.toFile(
            "MyButton.qml",
            TestFile("MyButton.qml", "Item {}"),
            TestFile(
                "Main.qml",
                "Item { signal picked(button: <ref>MyButton) }",
            ),
        )
    }

    @Test
    fun `singleton from javascript`() {
        check(
            TestFile(
                "Style.qml",
                "pragma Singleton\nimport QtQuick\nQtObject { property int <def>marginM: 4 }",
            ),
            TestFile(
                "Main.qml",
                "Item { width: Style.<ref>marginM }",
            ),
        )
    }

    @Test
    fun `var property is untyped`() {
        unresolved(TestFile(
            "Main.qml",
            "Item {\n  property var data\n  Item { width: data.<ref>size }\n}",
        ))
    }

    private fun one(code: String) {
        check(TestFile("Main.qml", code))
    }

    /** <ref> in [code] resolves into the Qt file [qtFile] (skipped without a Qt installation). */
    private fun qt(
        code: String,
        qtFile: String,
    ) {
        if (!hasQt) return
        val targets = resolve.targets(TestFile("Main.qml", code))
        assertTrue(
            "resolved to ${targets.map { "${it.containingFile?.name}: ${it.text.take(60)}" }}",
            targets.any { it.containingFile?.name == qtFile },
        )
    }
}

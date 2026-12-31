package me.kevinlot.lite.qml

import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.parses
import me.kevinlot.lite.qml.resolve.QmlDirs
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class QmlParserTest : QmlTestCase() {
    @Test
    fun `an empty file has no element`() {
        listOf("Empty.qml", "empty.qmltypes")
            .forEach { name -> assertEmpty(
                name,
                myFixture.configureByText(name, "").children.toList(),
            ) }
    }

    @Test
    fun `parses qml`() {
        parses(
            "A.qml",
            """
        pragma Singleton
        pragma ComponentBehavior: Bound
        import QtQuick 2.15
        import QtQuick.Layouts as L
        import "widgets"
        import "util.js" as Util

        L.ColumnLayout {
            id: root
            default property alias content: inner.data
            required property var api
            readonly property real ratio: width / Math.max(1, height)
            property list<Item> items: [ Item {}, Item {} ]
            property Item current: Item { width: 1 }
            signal moved(int x, real y)
            signal picked(name: string)
            enum Mode { Off, On = 2 }
            component Card: Rectangle { radius: 4 }

            spacing: Style.marginM; visible: true
            anchors { left: parent.left; margins: 4 }
            Layout.fillWidth: true
            onMoved: (x, y) => console.log(x, y)
            Component.onCompleted: {
                const n = items.length
                for (let i = 0; i < n; i++) Util.log(i)
            }
            NumberAnimation on opacity { to: 1 }
            Behavior on width { NumberAnimation {} }

            function reset(value: int): bool {
                return api?.instance?.value ?? (value || 10)
            }
            Item { id: inner }
        }
    """,
        )
    }

    @Test
    fun `parses qmltypes`() {
        parses(
            "plugins.qmltypes",
            """
        import QtQuick.tooling 1.2
        Module {
            Component {
                name: "QQuickItem"
                prototype: "QObject"
                exports: ["QtQuick/Item 2.0", "QtQuick/Item 6.0"]
                Enum { name: "TransformOrigin"; values: ["TopLeft", "Top"] }
                Property { name: "width"; type: "double"; read: "width" }
                Signal { name: "childrenRectChanged"; Parameter { name: "rect"; type: "QRectF" } }
                Method { name: "grabToImage"; type: "bool"; isJavaScriptFunction: true }
            }
        }
    """,
        )
    }

    @Test
    fun `qmldir lists types, singletons, imports and type descriptions`() {
        val text = """
            module Listed
            typeinfo plugins.qmltypes
            import Base
            default import Listed.Basic
            optional import Listed.Fancy
            singleton Theme 1.0 Theme.qml
            internal Helper Helper.qml
            Square 2.0 Square2.qml
            Square 1.0 Square.qml
            Util 1.0 util.js
            # a comment
            """
            .trimIndent()
        val qmldir = QmlDirs.read(myFixture.tempDirFixture.createFile("Listed/qmldir", text).parent)
            ?: error("no qmldir")
        assertEquals(
            mapOf(
                "Theme" to "Theme.qml",
                "Helper" to "Helper.qml",
                "Square" to "Square2.qml",
                "Util" to "util.js",
            ),
            qmldir.types.mapValues { it.value.value },
        )
        assertEquals(setOf("Theme"), qmldir.singletons)
        assertEquals(
            listOf("Base", "Listed.Basic"),
            qmldir.imports.map { it.value },
        )
        assertEquals(
            listOf(LinkPath("plugins.qmltypes")),
            qmldir.typeInfo,
        )
        assertNull(QmlDirs.read(
            myFixture.tempDirFixture.findOrCreateDir("Unlisted"),
        ))
    }
}

package me.kevinlot.lite.qml

import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.parses
import me.kevinlot.lite.qml.resolve.QmlEnvironment

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class QmlTestCase : BasePlatformTestCase() {
    protected val document = """
        import QtQuick
        Item {
          id: root
          property int count: 0
          signal moved(int x)
          enum Mode { Off, On }
          component Card: Item {}
          onMoved: {}
          Layout.fillWidth: true
          width: 1
        }
        """
        .trimIndent()

    protected val hasQt: Boolean
        get() {
            return QmlEnvironment
                .importPaths
                .any { it.findChild("builtins.qmltypes") != null }
        }

    protected val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture, parses = true)
        }

    override fun setUp() {
        super.setUp()
        QmlEnvironment
            .importPaths
            .forEach { VfsRootAccess.allowRootAccess(testRootDisposable, it.path) }
    }

    protected fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    /** A module described by a type description, `<def>` put before [target] (once in it). */
    protected fun described(
        module: String,
        description: String,
        target: String,
    ): Array<TestFile> {
        val text = description.trimIndent()
        require(
            text.split(target).size == 2,
        ) { "$target: not once in the description" }
        return arrayOf(
            TestFile(
                "$module/qmldir",
                "module $module\ntypeinfo plugins.qmltypes",
            ),
            TestFile(
                "$module/plugins.qmltypes",
                text.replace(target, "<def>$target"),
            ),
        )
    }

    protected fun parses(
        name: String,
        code: String,
    ) {
        myFixture.parses(name, code)
    }

    protected fun unresolved(vararg files: TestFile) {
        resolve.none(*files)
    }
}

package me.kevinlot.lite.qml

import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.parses
import me.kevinlot.lite.qml.resolve.QmlEnvironment

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class QmlTestCase : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        QmlEnvironment.importPaths.forEach { VfsRootAccess.allowRootAccess(testRootDisposable, it.path) }
    }

    protected val resolve get() = MarkedResolve(myFixture, parses = true)

    protected fun check(vararg files: Pair<String, String>) = resolve.check(*files)

    protected fun unresolved(vararg files: Pair<String, String>) = resolve.none(*files)

    protected val hasQt get() = QmlEnvironment.importPaths.any { it.findChild("builtins.qmltypes") != null }

    protected fun parses(
        name: String,
        code: String,
    ) {
        myFixture.parses(name, code)
    }

    protected val document =
        """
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
        """.trimIndent()

    /** A module described by a type description, `<def>` put before [target] (once in it). */
    protected fun described(
        module: String,
        description: String,
        target: String,
    ): Array<Pair<String, String>> {
        val text = description.trimIndent()
        require(text.split(target).size == 2) { "$target: not once in the description" }
        return arrayOf(
            "$module/qmldir" to "module $module\ntypeinfo plugins.qmltypes",
            "$module/plugins.qmltypes" to text.replace(target, "<def>$target"),
        )
    }
}

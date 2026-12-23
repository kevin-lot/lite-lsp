package me.kevinlot.lite.qml

import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import java.io.File
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class QmlCorpusTest : QmlTestCase() {
    /** LITE_QML_CORPUS=<dir>: every .qml / .qmltypes must parse. */
    @Test
    fun `corpus parses`() {
        val dirs = LiteCorpus.dirs("LITE_QML_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(
            dirs,
            maxBytes = Long.MAX_VALUE,
            skipped = emptySet(),
        ) { it.extension == "qml" || it.extension == "qmltypes" }
        val broken = LiteCorpus.firstErrors(project, files)
        LiteCorpus.writeTargets("LITE_QML_TARGETS", project, files)
        println("qml corpus: ${files.size - broken.size}/${files.size} files without errors\n" + broken.take(25).joinToString("\n"))
        assertTrue(broken.size * 100 <= files.size)
    }

    @Test
    fun `deeply nested objects`() {
        val depth = 20_000
        val file = myFixture.configureByText("Deep.qml", "Item { ".repeat(depth) + "}".repeat(depth))
        assertEquals("Item", (file as QmlFile).rootObject?.typeName)
    }

    @Test
    fun `type description enum value`() {
        check(*shapes("Enum {"), TestFile("Main.qml", "import Shapes\nShape { property int mode: Shape.<ref>On }"))
    }

    @Test
    fun `type description member from javascript`() {
        check(
            *gauges("Property {"),
            TestFile("Main.qml", "import Gauges\nItem {\n  Gauge { id: gauge }\n  Item { width: gauge.<ref>level }\n}"),
        )
    }

    @Test
    fun `type description method from javascript`() {
        check(
            *gauges("Method {"),
            TestFile("Main.qml", "import Gauges\nItem {\n  Gauge { id: gauge }\n  Item { visible: gauge.<ref>reset() }\n}"),
        )
    }

    @Test
    fun `type description property`() {
        check(*shapes("Property { name: \"size\""), TestFile("Main.qml", "import Shapes\nShape { <ref>size: 1 }"))
    }

    @Test
    fun `type description property change handler`() {
        check(*gauges("Property {"), TestFile("Main.qml", "import Gauges\nGauge { <ref>onLevelChanged: {} }"))
    }

    @Test
    fun `type description signal handler`() {
        check(*gauges("Signal {"), TestFile("Main.qml", "import Gauges\nGauge { <ref>onOverflowed: {} }"))
    }

    @Test
    fun `type description type`() = check(*gauges("Component {"), TestFile("Main.qml", "import Gauges\nItem { <ref>Gauge {} }"))

    /** LITE_QML_PROJECT=<dir>: resolution rate of every QML name (types, bindings, JavaScript); LITE_SHOW=1 lists misses. */
    @Test
    fun `whole project`() {
        val dir = System
            .getenv("LITE_QML_PROJECT")
            ?.let(::File)
            ?: return
        VfsRootAccess.allowRootAccess(testRootDisposable, dir.path)
        val files = dir
            .walkTopDown()
            .filter { (it.isFile && it.extension in setOf("qml", "js")) || it.name == "qmldir" }
            .toList()
        val added = files.map { myFixture.addFileToProject("proj/" + it.relativeTo(dir).path, it.readText()) }
        var total = 0
        val unresolved = mutableMapOf<String, Int>()
        val where = mutableListOf<String>()
        val started = System.nanoTime()
        added
            .filterIsInstance<QmlFile>()
            .forEach { f ->
                PsiTreeUtil
                    .collectElements(f) { true }
                    .forEach { e ->
                        if (e.firstChild == null) return@forEach
                        val ref = e.reference as? PsiPolyVariantReference ?: return@forEach
                        if (
                            e is me.kevinlot.lite.typescript.psi.TsReferenceExpr
                            && e.qualifier != null
                            && e.qualifier !is me.kevinlot.lite.typescript.psi.TsReferenceExpr
                        ) {
                            return@forEach
                        }
                        total++
                        if (ref.multiResolve(false).isEmpty()) {
                            unresolved.merge(ref.canonicalText, 1, Int::plus)
                            where += "${f.name}:${f.text.substring(0, e.textOffset).count { it == '\n' } + 1} ${e.text.take(50)}"
                        }
                    }
            }
        val ms = (System.nanoTime() - started) / 1_000_000
        println(
            "QMLPROJECT ${total - unresolved.values.sum()}/$total resolved in $ms ms; unresolved: "
            + unresolved.entries.sortedByDescending { it.value }.take(40).joinToString { "${it.key}×${it.value}" },
        )
        if (LiteCorpus.show) println(where.take(60).joinToString("\n"))
    }

    private fun gauges(target: String): Array<TestFile> {
        return described(
            "Gauges",
            """
            Module {
                Component {
                    name: "GaugeItem"
                    exports: ["Gauges/Gauge 1.0"]
                    Property { name: "level"; type: "int" }
                    Signal { name: "overflowed" }
                    Method { name: "reset" }
                }
            }
        """,
            target,
        )
    }

    private fun shapes(target: String): Array<TestFile> {
        return described(
            "Shapes",
            """
            Module {
                Component {
                    name: "ShapeItem"
                    exports: ["Shapes/Shape 1.0"]
                    Enum { name: "Mode"; values: ["Off", "On"] }
                    Property { name: "size"; type: "int" }
                }
            }
        """,
            target,
        )
    }
}

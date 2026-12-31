package me.kevinlot.lite.qml

import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.usages
import me.kevinlot.lite.qml.ide.QmlFindUsagesProvider
import me.kevinlot.lite.qml.psi.QmlNamed
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Find Usages and its scopes. */
@RunWith(JUnit4::class)
class QmlFindUsagesTest : QmlTestCase() {
    @Test
    fun `find usages of a property include its change handler`() {
        val all = declarations("Item {\n  id: root\n  property int count: 0\n  count: 1\n  onCountChanged: console.log(root.count)\n}\n")
        assertEquals(
            listOf("count", "onCountChanged", "root.count"),
            usages(all.single { it.name == "count" }),
        )
    }

    @Test
    fun `find usages of a signal include its handler`() {
        val all = declarations("Item {\n  id: root\n  signal moved(int x)\n  onMoved: {}\n  Item { width: root.moved(1) }\n}\n")
        assertEquals(
            listOf("onMoved", "root.moved"),
            usages(all.single { it.name == "moved" }),
        )
    }

    @Test
    fun `id is only used in its document`() {
        myFixture.addFileToProject(
            "Other.qml",
            "Item {\n  id: root\n  Item { width: root.width }\n}\n",
        )
        val root = declarations("Item {\n  id: root\n  Item { width: root.width; height: root.height }\n}\n").single()
        assertEquals(
            LocalSearchScope(myFixture.file),
            root.useScope,
        )
        assertEquals(listOf("root", "root"), usages(root))
    }

    @Test
    fun `usage view names each kind`() {
        val provider = QmlFindUsagesProvider()
        assertEquals(
            listOf(
                "root: id",
                "count: property",
                "moved: signal",
                "x: parameter",
                "Mode: enum",
                "Off: enum value",
                "On: enum value",
                "Card: component",
            ),
            declarations(document).map { "${it.name}: ${provider.getType(it)}" },
        )
    }

    private fun declarations(code: String): List<QmlNamed> {
        return PsiTreeUtil
            .findChildrenOfType(
                myFixture.configureByText("Main.qml", code),
                QmlNamed::class.java,
            )
            .toList()
    }

    private fun usages(declaration: QmlNamed): List<String> {
        return usages(
            declaration,
            GlobalSearchScope.allScope(project),
        ) { it.element.text }
    }
}

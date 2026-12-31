package me.kevinlot.lite.dart

import com.intellij.psi.search.searches.ReferencesSearch
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.leafAt
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Find Usages and its scopes. */
@RunWith(JUnit4::class)
class DartFindUsagesTest : DartTestCase() {
    @Test
    fun `usages of a message are its getter`() {
        targets(
            TestFile(
                "lib/main.dart",
                "$use<ref>buttonCancel; }",
            ),
            *bundles,
        )
        val arb = myFixture.configureFromTempProjectFile("lib/l10n/app_en.arb")
        val usages = myFixture.findUsages(arb.leafAt("Button_Cancel").parent)
        assertEquals(
            listOf("main.dart"),
            usages.mapNotNull { it.file?.name },
        )
    }

    @Test
    fun `usages of a method in another file`() {
        val shape = myFixture.addFileToProject(
            "shape.dart",
            "class Shape { void draw() {} }",
        )
        myFixture.addFileToProject(
            "main.dart",
            "import 'shape.dart';\nvoid f(Shape s) { s.draw(); s..draw(); }",
        )
        assertEquals(
            2,
            ReferencesSearch.search(named(shape, "draw")).findAll().size,
        )
    }

    @Test
    fun `usages of a record field`() {
        val file = myFixture.configureByText("main.dart", fields)
        assertEquals(
            4,
            myFixture.findUsages(named(file, "n")).size,
        )
    }
}

package me.kevinlot.lite.dart

import com.intellij.psi.search.searches.ReferencesSearch
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.core.leafAt
import me.kevinlot.lite.core.tempPsi
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class DartRenameTest : DartTestCase() {
    @Test
    fun `names are ascii`() {
        val validator = DartNamesValidator()
        listOf("size", "_size2", "\$size").forEach { assertTrue(it, validator.isIdentifier(it, project)) }
        listOf("\u00e9t\u00e91", "2d", "class").forEach { assertFalse(it, validator.isIdentifier(it, project)) }
    }

    @Test
    fun `rename from the label of a literal renames the field of its type`() {
        myFixture.checkRename(
            "n",
            "node",
            TestFile(
                "main.dart",
                "class V {} typedef P = ({V <ref>n, int m}); void f(P p) { p.<ref>n; final P q = (<caret>n: "
                + "p.<ref>n, m: 1); }",
            ),
        )
    }

    @Test
    fun `rename of a class reaches its constructors and the other files`() {
        myFixture.checkRename(
            "Shape",
            "Form",
            TestFile(
                "main.dart",
                "import 'shape.dart';\n<ref>Shape f() => <ref>Shape.unit();",
            ),
            TestFile(
                "shape.dart",
                "class <caret>Shape { <ref>Shape(); <ref>Shape.unit(); factory <ref>Shape.of() => <ref>Shape(); }",
            ),
        )
    }

    @Test
    fun `rename of a field reaches named arguments and field parameters`() {
        myFixture.checkRename(
            "size",
            "width",
            TestFile(
                "a.dart",
                "class A { final int <caret>size; A({required this.<ref>size}); }\nint f() => A(<ref>size: "
                + "1).<ref>size;",
            ),
        )
    }

    @Test
    fun `rename of a file updates its imports`() {
        val shape = myFixture.addFileToProject("src/shape.dart", "class Shape {}")
        val main = myFixture.addFileToProject(
            "main.dart",
            "import 'src/shape.dart';\nShape? s;",
        )
        myFixture.renameElement(shape, "form.dart")
        assertEquals(
            "import 'src/form.dart';\nShape? s;",
            main.text,
        )
    }

    @Test
    fun `rename of a file with no folder updates its imports`() {
        val shape = myFixture.addFileToProject("shape.dart", "class Shape {}")
        val main = myFixture.addFileToProject(
            "main.dart",
            "import 'shape.dart';\nShape? s;",
        )
        myFixture.renameElement(shape, "form.dart")
        assertEquals(
            "import 'form.dart';\nShape? s;",
            main.text,
        )
    }

    @Test
    fun `rename of a message renames every locale and its getter`() {
        targets(
            TestFile(
                "lib/main.dart",
                "$use<ref>buttonCancel; }",
            ),
            *bundles,
        )
        val main = myFixture.file
        val arb = myFixture.configureFromTempProjectFile("lib/l10n/app_en.arb")
        myFixture.renameElement(
            arb.leafAt("Button_Cancel").parent,
            "Button_Close",
        )
        assertTrue(
            main.text,
            "AppLocalizations.of(c).buttonClose;" in main.text,
        )
        assertTrue(
            arb.text,
            "\"Button_Close\": \"Cancel\"" in arb.text,
        )
        val other = myFixture.tempPsi("lib/l10n/app_fr.arb")
        assertTrue(
            other.text,
            "\"Button_Close\": \"Annuler\"" in other.text,
        )
    }

    @Test
    fun `rename of a record field`() {
        myFixture.checkRename(
            "n",
            "node",
            TestFile(
                "main.dart",
                "class V {} typedef P = ({V <caret>n, int m}); void f(P p) { p.<ref>n; final P q = (<ref>n: "
                + "p.<ref>n, m: 1); if (p case "
                + "(<ref>n: final x, m: _)) {} }",
            ),
        )
    }

    @Test
    fun `rename of an extension`() {
        myFixture.checkRename(
            "Ext",
            "Moves",
            TestFile(
                "main.dart",
                "class V {} extension <caret>Ext on V { void go() {} } void f(V a) { <ref>Ext(a).go(); }",
            ),
        )
    }

    @Test
    fun `rename of the field of a record literal`() {
        myFixture.checkRename(
            "n",
            "node",
            TestFile(
                "main.dart",
                "void f() { final r = (<caret>n: 1, 2); print(r.<ref>n); }",
            ),
        )
    }

    @Test
    fun `usages and rename of a class reach its constructor calls`() {
        val file = myFixture.configureByText(
            "main.dart",
            "class A { A(int x); } void f(A a) { A(1); new A(2); }",
        )
        assertEquals(
            3,
            myFixture.findUsages(named(file, "A")).size,
        )
        myFixture.renameElement(named(file, "A"), "B")
        assertEquals(
            "class B { B(int x); } void f(B a) { B(1); new B(2); }",
            file.text,
        )
    }

    @Test
    fun `usages and rename of a local`() {
        val file = myFixture.configureByText(
            "a.dart",
            "void f() { var count = 1; count++; print(count); }\nvar count = 0;",
        )
        val local = named(file, "count")
        assertEquals(
            2,
            ReferencesSearch.search(local).findAll().size,
        )
        myFixture.renameElement(local, "total")
        assertEquals(
            "void f() { var total = 1; total++; print(total); }\nvar count = 0;",
            file.text,
        )
    }
}

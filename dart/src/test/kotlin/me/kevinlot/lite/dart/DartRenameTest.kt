package me.kevinlot.lite.dart

import com.intellij.psi.search.searches.ReferencesSearch
import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class DartRenameTest : DartTestCase() {
    @Test
    fun `rename from the label of a literal renames the field of its type`() {
        myFixture.configureByText("main.dart", "$shape void f(P p) { p.n; final P q = (<caret>n: p.n, m: 1); }")
        myFixture.renameElementAtCaret("node")
        assertEquals(
            "class V {} typedef P = ({V node, int m}); void f(P p) { p.node; final P q = (node: p.node, m: 1); }",
            myFixture.file.text,
        )
    }

    @Test
    fun `rename of a class reaches its constructors and the other files`() {
        val shape = myFixture.addFileToProject("shape.dart", "class Shape { Shape(); Shape.unit(); factory Shape.of() => Shape(); }")
        val main = myFixture.addFileToProject("main.dart", "import 'shape.dart';\nShape f() => Shape.unit();")
        myFixture.configureFromExistingVirtualFile(shape.virtualFile)
        myFixture.renameElement(named(shape, "Shape"), "Form")
        assertEquals("class Form { Form(); Form.unit(); factory Form.of() => Form(); }", shape.text)
        assertEquals("import 'shape.dart';\nForm f() => Form.unit();", main.text)
    }

    @Test
    fun `rename of a field reaches named arguments and field parameters`() {
        val file = myFixture.configureByText("a.dart", "class A { final int size; A({required this.size}); }\nint f() => A(size: 1).size;")
        myFixture.renameElement(named(file, "size"), "width")
        assertEquals("class A { final int width; A({required this.width}); }\nint f() => A(width: 1).width;", file.text)
    }

    @Test
    fun `rename of a file updates its imports`() {
        val shape = myFixture.addFileToProject("src/shape.dart", "class Shape {}")
        val main = myFixture.addFileToProject("main.dart", "import 'src/shape.dart';\nShape? s;")
        myFixture.renameElement(shape, "form.dart")
        assertEquals("import 'src/form.dart';\nShape? s;", main.text)
    }

    @Test
    fun `rename of a message renames every locale and its getter`() {
        targets(TestFile("lib/main.dart", "$use<ref>buttonCancel; }"), *bundles)
        val main = myFixture.file
        val arb = myFixture.configureFromTempProjectFile("lib/l10n/app_en.arb")
        myFixture.renameElement(checkNotNull(arb.findElementAt(arb.text.indexOf("Button_Cancel"))?.parent), "Button_Close")
        assertTrue(main.text, "AppLocalizations.of(c).buttonClose;" in main.text)
        assertTrue(arb.text, "\"Button_Close\": \"Cancel\"" in arb.text)
        val other = checkNotNull(psiManager.findFile(myFixture.findFileInTempDir("lib/l10n/app_fr.arb")))
        assertTrue(other.text, "\"Button_Close\": \"Annuler\"" in other.text)
    }

    @Test
    fun `rename of a record field`() {
        val file = myFixture.configureByText("main.dart", fields)
        myFixture.renameElement(named(file, "n"), "node")
        assertEquals(
            "class V {} typedef P = ({V node, int m}); void f(P p) { p.node; final P q = (node: p.node, m: 1); if (p case (node: final "
            + "x, m: _)) {} }",
            file.text,
        )
    }

    @Test
    fun `rename of an extension`() {
        val file = myFixture.configureByText("main.dart", "class V {} extension Ext on V { void go() {} } void f(V a) { Ext(a).go(); }")
        myFixture.renameElement(named(file, "Ext"), "Moves")
        assertEquals("class V {} extension Moves on V { void go() {} } void f(V a) { Moves(a).go(); }", file.text)
    }

    @Test
    fun `rename of the field of a record literal`() {
        myFixture.configureByText("main.dart", "void f() { final r = (<caret>n: 1, 2); print(r.n); }")
        myFixture.renameElementAtCaret("node")
        assertEquals("void f() { final r = (node: 1, 2); print(r.node); }", myFixture.file.text)
    }

    @Test
    fun `usages and rename of a class reach its constructor calls`() {
        val file = myFixture.configureByText("main.dart", "class A { A(int x); } void f(A a) { A(1); new A(2); }")
        assertEquals(3, myFixture.findUsages(named(file, "A")).size)
        myFixture.renameElement(named(file, "A"), "B")
        assertEquals("class B { B(int x); } void f(B a) { B(1); new B(2); }", file.text)
    }

    @Test
    fun `usages and rename of a local`() {
        val file = myFixture.configureByText("a.dart", "void f() { var count = 1; count++; print(count); }\nvar count = 0;")
        val local = named(file, "count")
        assertEquals(2, ReferencesSearch.search(local).findAll().size)
        myFixture.renameElement(local, "total")
        assertEquals("void f() { var total = 1; total++; print(total); }\nvar count = 0;", file.text)
    }
}

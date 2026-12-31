package me.kevinlot.lite.rust

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.rust.ide.RsNamesValidator
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class RsRenameTest : BasePlatformTestCase() {
    @Test
    fun `raw names`() {
        val validator = RsNamesValidator()
        listOf("size", "r#type", "r#size").forEach { assertTrue(it, validator.isIdentifier(it, project)) }
        listOf(
            "type",
            "r#self",
            "r#Self",
            "r#super",
            "r#crate",
            "r#_",
            "r#",
        )
            .forEach { assertFalse(it, validator.isIdentifier(it, project)) }
    }

    @Test
    fun `rename across files`() {
        myFixture.checkRename(
            "helper",
            "assist",
            TestFile(
                "src/util.rs",
                "pub fn <caret>helper() {}",
            ),
            TestFile(
                "src/lib.rs",
                "mod util; use util::<ref>helper; fn f() { <ref>helper(); }",
            ),
        )
    }

    @Test
    fun `rename field through method access`() {
        myFixture.checkRename(
            "val",
            "value",
            TestFile(
                "lib.rs",
                "struct S { <caret>val: i32 } impl S { fn get(&self) -> i32 { self.<ref>val } } fn f(s: S) { S { "
                + "<ref>val: 1 }; "
                + "s.<ref>val; }",
            ),
        )
    }

    @Test
    fun `rename file updates its module`() {
        val shape = myFixture.addFileToProject("src/shape.rs", "pub fn a() {}")
        val use = myFixture.addFileToProject(
            "src/lib.rs",
            "mod shape;\nfn g() { shape::a(); }",
        )
        myFixture.renameElement(shape, "form.rs")
        assertEquals(
            "mod form;\nfn g() { form::a(); }",
            use.text,
        )
    }

    @Test
    fun `rename function to a raw name`() {
        myFixture.checkRename(
            "run",
            "r#type",
            TestFile(
                "lib.rs",
                "fn <caret>run() {}\nfn g() { <ref>run(); }",
            ),
        )
    }

    @Test
    fun `rename function updates calls`() {
        myFixture.checkRename(
            "foo",
            "bar",
            TestFile(
                "lib.rs",
                "fn <caret>foo() {} fn main() { <ref>foo(); self::<ref>foo(); }",
            ),
        )
    }

    @Test
    fun `rename local keeps other bindings`() {
        myFixture.checkRename(
            "x",
            "z",
            TestFile(
                "lib.rs",
                "fn f() { let <caret>x = 1; let y = <ref>x + 1; { let x = 2; x; } }",
            ),
        )
    }
}

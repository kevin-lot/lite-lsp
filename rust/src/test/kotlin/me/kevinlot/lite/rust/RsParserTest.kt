package me.kevinlot.lite.rust

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPath
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class RsParserTest : BasePlatformTestCase() {
    /**
     * The code of the macro can be all sorts of tokens: what is not a list of expressions is no error, and has no node.
     */
    @Test
    fun `a macro with a syntax of its own has no error`() {
        listOf(
            "a!(b => c)",
            "a!(b c)",
            "a!(b, => c)",
            "a![b; c]",
            "a!(fn)",
            "a! { b }",
            "a!(,)",
            "a!({ \"b\": c })",
        ).forEach { code ->
            val file = myFixture.configureByText("a.rs", "fn f() { $code; }")
            assertFalse(code, PsiTreeUtil.hasErrorElements(file))
            assertEquals(
                code,
                listOf("a"),
                PsiTreeUtil.findChildrenOfType(file, RsPath::class.java).map { it.text },
            )
        }
    }

    @Test
    fun `broken code does not hide the next items`() {
        listOf(
            "fn a( { }",
            "fn a() { let x = ; }",
            "fn a() { x. }",
            "fn a() { for<'a> x }",
            "fn a() { match x { 1 = 2 } }",
            "struct a { x: , }",
            "enum a { 1 }",
            "enum a { B(, }",
            "struct a(",
            "fn a() ->",
            "const A:",
            "type A = unsafe",
            "impl a { fn }",
            "use a::;",
            "@ a",
            "pub ;",
            "type a = Vec<;",
        ).forEach { broken ->
            val file = myFixture.configureByText("a.rs", "$broken\nfn after() {}")
            assertTrue(
                broken,
                PsiTreeUtil.hasErrorElements(file),
            )
            assertTrue(
                broken,
                PsiTreeUtil.getChildrenOfTypeAsList(file, RsNamedElement::class.java).any { it.name == "after" },
            )
        }
    }

    @Test
    fun `file type is registered for rs`() {
        val psi = myFixture.configureByText("main.rs", "fn main() {}")
        assertEquals(RsFileType, psi.fileType)
    }

    @Test
    fun `the examples parse without errors`() {
        val files = File("src/test/testData/parser")
            .listFiles { f -> f.extension == "rs" }
            .orEmpty()
            .sortedBy { it.name }
        assertTrue(files.isNotEmpty())
        val failures = files.mapNotNull { f ->
            val psi = myFixture.configureByText(f.name, f.readText())
            val err = PsiTreeUtil.findChildOfType(psi, PsiErrorElement::class.java) ?: return@mapNotNull null
            val line = psi.text.substring(0, err.textOffset).count { it == '\n' } + 1
            "${f.name}:$line ${err.errorDescription}"
        }
        assertEquals("", failures.joinToString("\n"))
    }
}

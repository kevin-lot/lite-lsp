package me.kevinlot.lite.typescript

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class TsRenameTest : TsTestCase() {
    @Test
    fun `commonjs renamed export`() {
        check(
            TestFile(
                "impl.js",
                "function internal() {}\nmodule.exports = { <def>api: internal };",
            ),
            TestFile(
                "main.js",
                "const { api } = require('./impl');\n<ref>api();",
            ),
        )
    }

    @Test
    fun `rename a file keeps a shorthand that names its namespace`() {
        val shape = myFixture.addFileToProject("shape.ts", "export const a = 1;\n")
        val code = "import * as shape from './shape';\nconst o = { shape };\n"
        val use = myFixture.addFileToProject("use.ts", code)
        myFixture.renameElement(shape, "form.ts")
        assertEquals(code, use.text)
    }

    @Test
    fun `rename a quoted member keeps its quotes`() {
        myFixture.addFileToProject(
            "main.ts",
            "import { a } from './a';\na.size;\n",
        )
        val file = myFixture.addFileToProject(
            "a.ts",
            "export const a = { 'size': 1 };\n",
        )
        val member = PsiTreeUtil
            .findChildrenOfType(file, TsNamedDecl::class.java)
            .first { it.name == "size" }
        myFixture.renameElement(member, "area")
        assertEquals(
            "export const a = { 'area': 1 };\n",
            file.text,
        )
    }

    @Test
    fun `rename a variable keeps the default value of a shorthand`() {
        myFixture.configureByText(
            "a.ts",
            "let <caret>x = 1;\n({ x = 2 } = o);\n",
        )
        myFixture.renameElementAtCaret("y")
        myFixture.checkResult("let y = 1;\n({ x: y = 2 } = o);\n")
    }

    @Test
    fun `rename a variable keeps the property of a shorthand`() {
        myFixture.configureByText(
            "a.ts",
            "const <caret>x = 1;\nconst o = { x };\no.x;\n",
        )
        myFixture.renameElementAtCaret("y")
        myFixture.checkResult("const y = 1;\nconst o = { x: y };\no.x;\n")
    }

    @Test
    fun `rename across import`() {
        myFixture.checkRename(
            "helper",
            "tool",
            TestFile(
                "util.ts",
                "export function <caret>helper() {}\n",
            ),
            TestFile(
                "main.ts",
                "import { <ref>helper } from './util';\n<ref>helper();\n",
            ),
        )
    }

    @Test
    fun `rename an ambient module keeps the text of its imports`() {
        val code = "declare module 'shape' { export const a: number; }\n"
        val file = myFixture.addFileToProject("types.d.ts", code)
        val module = PsiTreeUtil
            .findChildrenOfType(file, TsNamedDecl::class.java)
            .first { it.name == "shape" }
        myFixture.renameElement(module, "form")
        assertEquals(code, file.text)
    }

    @Test
    fun `rename file keeps the name of its namespace`() {
        val shape = myFixture.addFileToProject("shape.ts", "export const a = 1;\n")
        val code = "import * as shape from './shape';\nshape.a;\nlet b: typeof shape;\n"
        val use = myFixture.addFileToProject("use.ts", code)
        myFixture.renameElement(shape, "form.ts")
        assertEquals(code, use.text)
    }

    @Test
    fun `rename local keeps other scopes`() {
        myFixture.checkRename(
            "x",
            "y",
            TestFile(
                "a.ts",
                "function f() {\n  const <caret>x = 1;\n  return <ref>x;\n}\nfunction g() {\n  const x = 2;\n  "
                + "return x;\n}\n",
            ),
        )
    }

    @Test
    fun `rename method follows calls`() {
        myFixture.checkRename(
            "area",
            "size",
            TestFile(
                "a.ts",
                "class A {\n  <caret>area() { return 1; }\n}\nnew A().<ref>area();\n",
            ),
        )
    }

    @Test
    fun `rename the property of a shorthand keeps its variable`() {
        myFixture.configureByText(
            "a.ts",
            "const x = 1;\nconst o = { x };\no.<caret>x;\n",
        )
        myFixture.renameElementAtCaret("y")
        myFixture.checkResult("const x = 1;\nconst o = { y: x };\no.y;\n")
    }
}

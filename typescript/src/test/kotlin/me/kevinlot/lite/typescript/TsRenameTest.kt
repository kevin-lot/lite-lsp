package me.kevinlot.lite.typescript

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class TsRenameTest : TsTestCase() {
    @Test
    fun `commonjs renamed export`() {
        check(
            TestFile("impl.js", "function internal() {}\nmodule.exports = { <def>api: internal };"),
            TestFile("main.js", "const { api } = require('./impl');\n<ref>api();"),
        )
    }

    @Test
    fun `rename across import`() {
        myFixture.checkRename(
            "helper",
            "tool",
            TestFile("util.ts", "export function <caret>helper() {}\n"),
            TestFile("main.ts", "import { <ref>helper } from './util';\n<ref>helper();\n"),
        )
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
                "function f() {\n  const <caret>x = 1;\n  return <ref>x;\n}\nfunction g() {\n  const x = 2;\n  return x;\n}\n",
            ),
        )
    }

    @Test
    fun `rename method follows calls`() {
        myFixture.checkRename("area", "size", TestFile("a.ts", "class A {\n  <caret>area() { return 1; }\n}\nnew A().<ref>area();\n"))
    }
}

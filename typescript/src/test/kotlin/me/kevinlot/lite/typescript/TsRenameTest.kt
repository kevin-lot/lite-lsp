package me.kevinlot.lite.typescript

import me.kevinlot.lite.core.TestFile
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
        myFixture.addFileToProject("util.ts", "export function helper() {}\n")
        val main = myFixture.addFileToProject("main.ts", "import { helper } from './util';\nhelper();\n")
        myFixture.configureFromTempProjectFile("util.ts")
        myFixture
            .editor
            .caretModel
            .moveToOffset(myFixture.file.text.indexOf("helper") + 1)
        myFixture.renameElementAtCaret("tool")
        assertEquals("import { tool } from './util';\ntool();\n", main.text)
    }

    @Test
    fun `rename local keeps other scopes`() {
        myFixture.configureByText(
            "a.ts",
            "function f() {\n  const x<caret> = 1;\n  return x;\n}\nfunction g() {\n  const x = 2;\n  return x;\n}\n",
        )
        myFixture.renameElementAtCaret("y")
        myFixture.checkResult("function f() {\n  const y = 1;\n  return y;\n}\nfunction g() {\n  const x = 2;\n  return x;\n}\n")
    }

    @Test
    fun `rename method follows calls`() {
        myFixture.configureByText("a.ts", "class A {\n  ar<caret>ea() { return 1; }\n}\nnew A().area();\n")
        myFixture.renameElementAtCaret("size")
        myFixture.checkResult("class A {\n  size() { return 1; }\n}\nnew A().size();\n")
    }
}

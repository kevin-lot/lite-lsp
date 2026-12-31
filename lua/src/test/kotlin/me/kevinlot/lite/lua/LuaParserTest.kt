package me.kevinlot.lite.lua

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class LuaParserTest : LuaTestCase() {
    @Test
    fun `a broken line does not hide the next ones`() {
        val file = broken(
            "local t = { a = 1,\nlocal b = f(1,\nlocal c = b.\nif x == then local d = 1 end\nfor in\nlocal e = = 2\n"
            + "x = function\nfunction g() end\nend\n) local h\n",
        )
        assertEquals("[t, a, b, c, d, e, g, h]", names(file))
    }

    @Test
    fun `a chain of operators or of branches has no limit`() {
        parses("local a = " + "b .. ".repeat(5_000) + "c ^ d")
        parses("if a then " + "elseif b then ".repeat(5_000) + "end")
    }

    @Test
    fun `a function without a parenthesis does not take the next line`() {
        val file = broken("local function f\nlocal a = 1\nfunction M.\nlocal b = 2\n")
        val locals = file
            .children
            .filterIsInstance<LuaElement>()
            .map { it.type.toString() }
        assertEquals(
            "[LOCAL_FUNCTION, LOCAL_STATEMENT, METHOD, LOCAL_STATEMENT]",
            locals.toString(),
        )
    }

    @Test
    fun `a missing comma does not end a table`() {
        assertEquals(
            "[t, a, b, c]",
            names(broken(
                "local t = { a = 1\n b = 2, c = 3 }",
            )),
        )
    }

    @Test
    fun `a return needs no value`() {
        parses("local function f() if a then return end return; end\nif b then return else return 1, 2 end")
    }

    @Test
    fun `an unfinished closure does not take the next line`() {
        val file = broken("local a = function\nprint(1)\nlocal b = 2")
        assertEquals("[a, b]", names(file))
        assertEquals(
            3,
            file.children.filterIsInstance<LuaElement>().size,
        )
    }

    @Test
    fun `deep nesting is an error, not a stack overflow`() {
        val openers = listOf(
            "(",
            "{",
            "{ a = ",
            "{ [",
            "-",
            "not ",
            "f(",
            "f{",
            "f[",
            "a ^ -",
            "a or a and a < a | a ~ a & a << a .. a + a * -a ^ (",
            "function() return ",
            "function() local a = ",
        )
        for (open in openers) {
            assertTrue(
                open,
                "after" in names(broken(
                    "x = " + open.repeat(5_000) + "\nlocal after",
                )),
            )
        }
        for (open in listOf(
            "do ",
            "while a do ",
            "if a then ",
            "repeat ",
            "function f() ",
            "for i = 1, 2 do ",
        )) {
            assertTrue(
                open,
                "after" in names(broken(
                    open.repeat(5_000) + "\nlocal after",
                )),
            )
        }
    }

    @Test
    fun `only names and fields are assignment targets`() {
        val file = parses("a, b.c, d[1], e().f = 1, 2, 3, 4\ng(h)\ni.j()")
        val targets = PsiTreeUtil
            .findChildrenOfType(file, LuaElement::class.java)
            .filter { it.type == LuaElementTypes.TARGET_LIST }
            .flatMap { it.children.toList() }
            .map { it.text }
        assertEquals(
            "[a, b.c, d[1], e().f]",
            targets.toString(),
        )
    }

    @Test
    fun `parses lua 5 4`() {
        parses(
            """
                #!/usr/bin/env lua
                local a <const>, b <close> = 1, nil
                local t = { 1, 2; x = 3, ["y"] = 4, f = function(...) return ... end }
                local s = [==[ long ]] string ]==] .. 'q\'' .. "d\"" .. [[x]]
                --[[ block
                comment ]] -- line
                for i = 1, #t, 2 do if i > 1 then goto continue elseif i < 0 then break else end ::continue:: end
                for k, v in pairs(t) do print(k, v) end
                while true do break end
                repeat local z = 1 until z == 1
                local n = 0x1p4 + 3.5e-2 + 0xFF + 1 // 2 ~ 3 << 1 & 7 | 8
                local o = obj:method "str" { tbl = 1 }
                a.b.c = not -x ^ 2
                print(("%d"):format(1))
                return t
                """
                .trimIndent(),
        )
    }

    private fun broken(code: String): PsiFile {
        val file = myFixture.configureByText("a.lua", code)
        assertNotNull(PsiTreeUtil.findChildOfType(
            file,
            PsiErrorElement::class.java,
        ))
        return file
    }

    private fun names(file: PsiFile): String {
        return PsiTreeUtil
            .findChildrenOfAnyType(
                file,
                LuaNameDecl::class.java,
                LuaTableField::class.java,
                LuaNameRef::class.java,
            )
            .filter { it !is LuaNameRef || it.isFunctionName }
            .map { (it as PsiNamedElement).name }
            .toString()
    }

    @IgnorableReturnValue
    private fun parses(code: String): PsiFile {
        return myFixture.parses("a.lua", code)
    }
}

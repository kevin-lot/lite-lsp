package me.kevinlot.lite.lua

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class LuaParserTest : LuaTestCase() {
    @Test
    fun `parses lua 5 4`() {
        val file = myFixture.configureByText(
            "a.lua",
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
        assertNull(
            PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java)?.let {
                "${it.errorDescription} at ${it.textOffset}: ${file.text.substring(it.textOffset).take(20)}"
            },
        )
    }
}

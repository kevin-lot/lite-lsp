package me.kevinlot.lite.lua

import com.intellij.openapi.actionSystem.IdeActions
import me.kevinlot.lite.core.annotated
import me.kevinlot.lite.core.lexed
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors and editor helpers (comments). */
@RunWith(JUnit4::class)
class LuaHighlightingTest : LuaTestCase() {
    @Test
    fun `comment line`() {
        myFixture.configureByText("a.lua", "print<caret>(1)\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("--print(1)\n")
    }

    @Test
    fun `declarations, calls, parameters, fields and labels are colored by kind`() {
        assertEquals(
            "size:FIELD area:FUNCTION_DECL w:PARAMETER h:PARAMETER scale:FUNCTION_DECL n:PARAMETER "
            + "show:FUNCTION_DECL "
            + "print:FUNCTION_CALL "
            + "self:SELF size:FIELD scale:FUNCTION_CALL area:FUNCTION_CALL done:LABEL done:LABEL",
            annotated(
                "local M = { size = 1 }\nlocal function area(w, h) return w * h end\nfunction M.scale(n) return n "
                + "end\n"
                + "function M:show() print(self.size) end\nM.scale(area(1, 2))\ngoto done\n::done::\n",
            ),
        )
    }

    @Test
    fun `tokens are colored`() {
        assertEquals(
            "-- note:COMMENT local:KEYWORD =:OPERATOR {:BRACES 1:NUMBER 'a':STRING [[long]]:STRING }:BRACES "
            + "if:KEYWORD #:OPERATOR >=:OPERATOR "
            + "2:NUMBER and:KEYWORD [:BRACKETS 1:NUMBER ]:BRACKETS ~=:OPERATOR nil:KEYWORD then:KEYWORD goto:KEYWORD "
            + "end:KEYWORD :::LABEL "
            + ":::LABEL",
            lexed("-- note\nlocal t = { 1, 'a', [[long]] }\nif #t >= 2 and t[1] ~= nil then goto done end\n::done::\n"),
        )
    }

    private fun annotated(code: String): String {
        return myFixture.annotated("a.lua", code, "LUA_")
    }

    private fun lexed(code: String): String {
        return lexed(LuaSyntaxHighlighter(), code, "LUA_")
    }
}

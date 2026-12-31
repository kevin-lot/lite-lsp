package me.kevinlot.lite.lua

import com.intellij.testFramework.UsefulTestCase
import me.kevinlot.lite.core.assertRestartsAtState0
import me.kevinlot.lite.core.lex
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The tokens: comments, strings, numbers, names, and the restart points of the editor. */
@RunWith(JUnit4::class)
class LuaLexerTest : UsefulTestCase() {
    @Test
    fun `a long bracket needs its two brackets`() {
        assertEquals("ID [ ID ] [ = ID", types("a[b][=c"))
        assertEquals("ID STRING", types("f[==[ ]] ]=] ]==]"))
        assertEquals("ID STRING", types("f[[a\nb"))
    }

    @Test
    fun `a shebang is only at the start of the file`() {
        assertEquals(
            "SHEBANG ID",
            types("#!/usr/bin/lua -- a\nb"),
        )
        assertEquals("ID # BAD_CHARACTER ID", types("a #!b"))
    }

    @Test
    fun `an open string ends with its line`() {
        assertEquals("STRING ID", types("'a\nb"))
        assertEquals("STRING ID", types("\"a\\\"\nb"))
        assertEquals("STRING", types("'a\\\nb'"))
        assertEquals("STRING", types("'a\\z \n\n  b'"))
        assertEquals("STRING", types("'a\\"))
    }

    @Test
    fun `comments`() {
        assertEquals("COMMENT ID", types("-- a\nb"))
        assertEquals(
            "COMMENT ID",
            types("--[==[ a ]]\n ]==] b"),
        )
        assertEquals("COMMENT", types("--[[ a\nb"))
        assertEquals("COMMENT ID", types("--[= a\nb"))
        assertEquals(
            "DOC_COMMENT DOC_COMMENT ID",
            types("--- a\n---@type B\nc"),
        )
        assertEquals(
            "COMMENT COMMENT",
            types("--region a\n--endregion"),
        )
    }

    @Test
    fun `names`() {
        assertEquals(
            "ID ID END_KEYWORD ID",
            types("_a1 été end ending"),
        )
        assertEquals("ID ID ID", types("☃ e\u0301 a😀b"))
        assertEquals("ID ID", types("a\u00A0b"))
    }

    @Test
    fun `numbers`() {
        listOf(
            "0",
            "3.",
            "3.14",
            ".5",
            "1e10",
            "1.5E-3",
            "0xFF",
            "0xA.8p-1",
            "0x1p4",
            "0x.1",
            "42ULL",
            "0xffLL",
            "2i",
        ).forEach { assertEquals(it, "NUMBER", types(it)) }
        assertEquals("NUMBER .. NUMBER", types("1..2"))
        assertEquals("NUMBER + NUMBER", types("0xe+1"))
        assertEquals("NUMBER ID", types("1em"))
    }

    @Test
    fun `operators, the longest first`() {
        val all = "# % & ( ) * + , - . .. ... / // : :: ; < << <= = == > >= >> [ ] ^ { | } ~ ~="
        assertEquals(all, types(all))
        assertEquals("ID ... .. ID", types("a.....b"))
        assertEquals("ID << = ID", types("a<<=b"))
        assertEquals("ID ..", types("a.."))
        assertEquals("ID BAD_CHARACTER = ID", types("a!=b"))
    }

    @Test
    fun `the editor restarts at each token`() {
        assertRestartsAtState0(
            "#!/usr/bin/lua\n--- doc\nlocal a <const> = [=[ b\n]] ]=] .. 'c\\\nd' -- e\n--[[ f\n]] g::h(1..2, 0x1p4 "
            + "// 3)\n",
        ) { LuaLexer() }
    }

    private fun types(code: String): String {
        return lex(LuaLexer(), code)
            .map { it.type.toString() }
            .filter { it != "WHITE_SPACE" }
            .joinToString(" ")
    }
}

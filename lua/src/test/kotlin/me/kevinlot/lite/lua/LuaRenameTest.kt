package me.kevinlot.lite.lua

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class LuaRenameTest : LuaTestCase() {
    @Test
    fun `rename annotated field and class`() {
        myFixture.configureByText(
            "a.lua",
            "---@class Foo\n---@field name string\n\n---@param p Foo\nlocal function f(p) return p.na<caret>me end\n",
        )
        myFixture.renameElementAtCaret("label")
        myFixture.checkResult("---@class Foo\n---@field label string\n\n---@param p Foo\nlocal function f(p) return p.label end\n")
        myFixture
            .editor
            .caretModel
            .moveToOffset(myFixture.file.text.indexOf("p Foo") + 3)
        myFixture.renameElementAtCaret("Thing")
        myFixture.checkResult("---@class Thing\n---@field label string\n\n---@param p Thing\nlocal function f(p) return p.label end\n")
    }

    @Test
    fun `rename file required with a long string`() {
        val main = myFixture.addFileToProject("main.lua", "local u = require [==[lib.util]==]\n")
        val util = myFixture.addFileToProject("lib/util.lua", "return {}")
        myFixture.renameElement(util, "helpers.lua")
        assertEquals("local u = require [==[lib.helpers]==]\n", main.text)
    }

    @Test
    fun `rename local`() {
        myFixture.configureByText("a.lua", "local co<caret>unt = 0\ncount = count + 1\nprint(count)\n")
        myFixture.renameElementAtCaret("total")
        myFixture.checkResult("local total = 0\ntotal = total + 1\nprint(total)\n")
    }

    @Test
    fun `rename module function across files`() {
        val main = myFixture.addFileToProject("main.lua", "local u = require('util')\nu.trim('x')\n")
        myFixture.configureByText("util.lua", "local M = {}\nfunction M.tr<caret>im(s) return s end\nreturn M\n")
        myFixture.renameElementAtCaret("strip")
        myFixture.checkResult("local M = {}\nfunction M.strip(s) return s end\nreturn M\n")
        assertEquals("local u = require('util')\nu.strip('x')\n", main.text)
    }

    @Test
    fun `rename required file`() {
        val main = myFixture.addFileToProject("main.lua", "local u = require('lib.util')\n")
        val util = myFixture.addFileToProject("lib/util.lua", "return {}")
        myFixture.renameElement(util, "helpers.lua")
        assertEquals("local u = require('lib.helpers')\n", main.text)
    }

    @Test
    fun `rename string key`() {
        myFixture.configureByText("a.lua", "local t = { [\"name\"] = 1 }\nt['name'] = 2\nprint(t.na<caret>me, t[\"name\"])\n")
        myFixture.renameElementAtCaret("label")
        myFixture.checkResult("local t = { [\"label\"] = 1 }\nt['label'] = 2\nprint(t.label, t[\"label\"])\n")
    }
}

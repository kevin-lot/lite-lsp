package me.kevinlot.lite.lua

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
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
        val main = myFixture.addFileToProject(
            "main.lua",
            "local u = require [==[lib.util]==]\n",
        )
        val util = myFixture.addFileToProject("lib/util.lua", "return {}")
        myFixture.renameElement(util, "helpers.lua")
        assertEquals(
            "local u = require [==[lib.helpers]==]\n",
            main.text,
        )
    }

    @Test
    fun `rename loaded file`() {
        val main = myFixture.addFileToProject(
            "main.lua",
            "dofile('lib/util.lua')\ndofile([[lib/util.lua]])\n",
        )
        val util = myFixture.addFileToProject("lib/util.lua", "return {}")
        myFixture.renameElement(util, "helpers.lua")
        assertEquals(
            "dofile('lib/helpers.lua')\ndofile([[lib/helpers.lua]])\n",
            main.text,
        )
    }

    @Test
    fun `rename local`() {
        myFixture.checkRename(
            "count",
            "total",
            TestFile(
                "a.lua",
                "local <caret>count = 0\n<ref>count = <ref>count + 1\nprint(<ref>count)\n",
            ),
        )
    }

    @Test
    fun `rename module function across files`() {
        myFixture.checkRename(
            "trim",
            "strip",
            TestFile(
                "main.lua",
                "local u = require('util')\nu.<ref>trim('x')\n",
            ),
            TestFile(
                "util.lua",
                "local M = {}\nfunction M.<caret>trim(s) return s end\nreturn M\n",
            ),
        )
    }

    @Test
    fun `rename required file`() {
        val main = myFixture.addFileToProject(
            "main.lua",
            "local u = require('lib.util')\n",
        )
        val util = myFixture.addFileToProject("lib/util.lua", "return {}")
        myFixture.renameElement(util, "helpers.lua")
        assertEquals(
            "local u = require('lib.helpers')\n",
            main.text,
        )
    }

    @Test
    fun `rename string key`() {
        myFixture.checkRename(
            "name",
            "label",
            TestFile(
                "a.lua",
                "local t = { [\"<ref>name\"] = 1 }\nt['<ref>name'] = 2\nprint(t.<caret>name, t[\"<ref>name\"])\n",
            ),
        )
    }
}

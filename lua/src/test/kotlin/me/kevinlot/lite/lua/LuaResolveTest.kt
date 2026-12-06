package me.kevinlot.lite.lua

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.util.PsiTreeUtil

/** Ctrl/Cmd+Click: what each reference resolves to. */
class LuaResolveTest : LuaTestCase() {
    fun `test _G field is the global`() = one("<def>DEBUG = false\nprint(_G.<ref>DEBUG)")

    fun `test a local named _G is a plain table`() = one("local _G = {}\n_G.<def>x = 1\nx = 2\nprint(_G.<ref>x)")

    fun `test annotated field through self`() = one(foo + "function Foo:show() print(self.<ref>name) end")

    fun `test annotated type is a reference to its class`() {
        one("--- A thing.\n---@class <def>Foo\nlocal Foo = {}\n---@param p <ref>Foo\nlocal function f(p) end")
    }

    fun `test annotation is not read across a blank line`() {
        one("---@class Foo\nlocal Foo = {}\n---@type Foo\n\nlocal x = {}\nx.<def>name = 1\nFoo.name = 2\nprint(x.<ref>name)")
    }

    fun `test class of another file`() = check(
        "foo.lua" to "---@class <def>Foo\nlocal Foo = {}",
        "main.lua" to "---@type <ref>Foo|nil\nlocal x = make()",
    )

    fun `test class owns the fields of its table`() {
        one("---@class Foo\nlocal Foo = { <def>size = 1 }\n---@param p Foo\nlocal function f(p) return p.<ref>size end")
    }

    fun `test class owns the methods of its table`() {
        one("---@class Foo\nlocal Foo = {}\nfunction Foo:<def>show() end\n---@type Foo\nlocal x = make()\nx:<ref>show()")
    }

    fun `test constructor field wins over a later assignment`() = one("local M = { <def>n = 1 }\nM.n = 2\nprint(M.<ref>n)")

    fun `test field assigned later`() = one("local M = {}\nM.<def>version = '1'\nprint(M.<ref>version)")

    fun `test field of a global defined through _G`() = one("_G.App = {}\nfunction App.<def>start() end\n_G.App.<ref>start()")

    fun `test field of a local assigned later`() = one("local M\nM = {}\nfunction M.<def>new() end\nM.<ref>new()")

    fun `test field of a local of unknown value`() = one("local obj = unknown()\nobj.<def>x = 1\nprint(obj.<ref>x)")

    fun `test field of a module returning a table`() = check(
        "conf.lua" to "return {\n  <def>port = 8080,\n}",
        "main.lua" to "local conf = require('conf')\nprint(conf.<ref>port)",
    )

    fun `test field of a parameter`() = one("local function f(opts)\n  opts.<def>x = 1\n  print(opts.<ref>x)\nend")

    fun `test field of a parent class`() = one(
        "---@class Base\n---@field <def>id number\n\n---@class Foo : Base\nlocal Foo = {}\n---@type Foo\nlocal x = make()\nprint(x.<ref>id)",
    )

    fun `test field of a required module`() = check(
        "lua/app/util.lua" to "local M = {}\nfunction M.<def>trim(s) return s end\nreturn M",
        "init.lua" to "local util = require('app.util')\nutil.<ref>trim(' x ')",
    )

    fun `test field of an annotated global`() = one(foo + "---@type Foo\ncurrent = make()\nprint(current.<ref>name)")

    fun `test field of an annotated local`() = one(foo + "---@type Foo\nlocal x = make()\nprint(x.<ref>name)")

    fun `test field of an annotated method parameter`() {
        one(foo + "local M = {}\n---@param p? Foo[]\nfunction M.f(p) return p.<ref>name end")
    }

    fun `test field of an annotated parameter`() {
        one(foo + "---@param n number\n---@param p Foo the thing\nlocal function f(n, p) return p.<ref>name end")
    }

    fun `test field of an annotated return`() {
        one(foo + "--- Builds one.\n---@return Foo\nlocal function make() return build() end\nprint(make().<ref>name)")
    }

    fun `test field set on self`() {
        one("local Dog = {}\nfunction Dog:init()\n  self.<def>name = 'rex'\nend\nfunction Dog:show()\n  print(self.<ref>name)\nend")
    }

    fun `test field typed by a class`() = one(
        "---@class Bar\n---@field <def>n number\n\n---@class Foo\n---@field bar Bar\n\n---@param p Foo\nlocal function f(p) return p.bar.<ref>n end",
    )

    fun `test fields of two parameters are apart`() = one("local function f(a, b)\n  a.x = 1\n  b.<def>x = 2\n  print(b.<ref>x)\nend")

    fun `test function alias keeps the return type`() = one(
        "local M = {}\nfunction M.new() return { <def>field = 1 } end\nlocal new = M.new\nlocal create = new\nprint(create().<ref>field)",
    )

    fun `test generic for`() = one("for k, <def>v in pairs({}) do print(<ref>v) end")

    fun `test global across files`() = check("util.lua" to "function <def>helper() end", "main.lua" to "<ref>helper()")

    fun `test global assignment`() = one("<def>DEBUG = false\nif <ref>DEBUG then end")

    fun `test global defined through _G`() = check("util.lua" to "_G.<def>helper = function() end", "main.lua" to "<ref>helper()")

    fun `test global function defined through _ENV`() = one("function _ENV.<def>setup() end\n<ref>setup()")

    fun `test global of another file after that file changes`() {
        val util = myFixture.addFileToProject("util.lua", "function helper() end\n")
        val main = myFixture.configureByText("main.lua", "helper()\nrenamed()\n")
        val refs = PsiTreeUtil.findChildrenOfType(main, LuaNameRef::class.java).associateBy { it.name }
        assertEquals(util, LuaResolve.resolveName(refs.getValue("helper")).single().containingFile)
        assertEmpty(LuaResolve.resolveName(refs.getValue("renamed")))
        val documents = PsiDocumentManager.getInstance(project)
        val document = documents.getDocument(util) ?: error("no document")
        WriteCommandAction.runWriteCommandAction(
            project,
        ) {
            document.setText("function renamed() end\n")
            documents.commitDocument(document)
        }
        assertEmpty(LuaResolve.resolveName(refs.getValue("helper")))
        assertEquals(util, LuaResolve.resolveName(refs.getValue("renamed")).single().containingFile)
    }

    fun `test global table`() = check("app.lua" to "App = {}\nfunction App.<def>start() end", "main.lua" to "App.<ref>start()")

    fun `test goto label`() = one("for i = 1, 3 do\n  if i == 2 then goto <ref>continue end\n  ::<def>continue::\nend")

    fun `test local`() = one("local <def>x = 1\nprint(<ref>x)")

    fun `test local declared after the use is not visible`() = one("<def>x = 1\nlocal function f() return <ref>x end\nlocal x = 2")

    fun `test local function is visible in its body`() {
        one("local function <def>fact(n)\n  return n <= 1 and 1 or n * <ref>fact(n - 1)\nend")
    }

    fun `test local is not visible in its own initializer`() = one("local <def>x = 1\nlocal x = <ref>x + 1")

    fun `test method through self`() {
        one("local Dog = {}\nDog.__index = Dog\nfunction Dog:<def>bark() end\nfunction Dog:run()\n  self:<ref>bark()\nend")
    }

    fun `test nested table`() = one("local M = { sub = { <def>x = 1 } }\nprint(M.sub.<ref>x)")

    fun `test numeric for`() = one("for <def>i = 1, 10 do print(<ref>i) end")

    fun `test object through a constructor`() = one(
        "local Dog = {}\nDog.__index = Dog\nfunction Dog.new()\n  return setmetatable({}, Dog)\nend\nfunction Dog:<def>bark() end\nlocal d = Dog.new()\nd:<ref>bark()",
    )

    fun `test or default table`() = one("local M = M or {}\nM.<def>x = 1\nprint(M.<ref>x)")

    fun `test parameter`() = one("local function f(<def>a, b)\n  return <ref>a + b\nend")

    fun `test parent class is a reference`() = one("---@class <def>Base\n\n---@class Foo : <ref>Base\nlocal Foo = {}")

    fun `test repeat until sees the block locals`() = one("repeat\n  local <def>done = true\nuntil <ref>done")

    fun `test require`() = resolve.toFile(
        "lua/app/util.lua",
        "lua/app/util.lua" to "return {}",
        "init.lua" to "local u = require('<ref>app.util')",
    )

    fun `test require init lua`() = resolve.toFile(
        "app/init.lua",
        "app/init.lua" to "return {}",
        "main.lua" to "local app = require \"<ref>app\"",
    )

    fun `test shadowing in a nested block`() = one("local x = 1\ndo\n  local <def>x = 2\n  print(<ref>x)\nend")

    fun `test string key assignment`() = one("local t = {}\nt[<def>'name'] = 1\nprint(t.<ref>name)")

    fun `test string key chain`() = one("local t = { sub = { <def>x = 1 } }\nprint(t['sub'].<ref>x)")

    fun `test string key in a constructor`() = one("local t = { [<def>\"name\"] = 1 }\nprint(t.<ref>name)")

    fun `test string key read`() = one("local t = { <def>name = 1 }\nprint(t[\"<ref>name\"])")

    fun `test table field under an annotation`() = one(
        "local M = {\n  virt = { -- state\n    ---@type X\n    <def>last = { {} }, ---@type Y\n    idx = { mode = 1 },\n  },\n}\nprint(M.virt.<ref>last, M.virt.idx)",
    )
}

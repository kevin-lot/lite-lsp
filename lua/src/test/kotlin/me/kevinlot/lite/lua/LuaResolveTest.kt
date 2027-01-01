package me.kevinlot.lite.lua

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.withExcluded
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Ctrl/Cmd+Click: what each reference resolves to. */
@RunWith(JUnit4::class)
class LuaResolveTest : LuaTestCase() {
    @Test
    fun `_G field is the global`() {
        one("<def>DEBUG = false\nprint(_G.<ref>DEBUG)")
    }

    @Test
    fun `a local named _G is a plain table`() {
        one("local _G = {}\n_G.<def>x = 1\nx = 2\nprint(_G.<ref>x)")
    }

    @Test
    fun `annotated field through self`() {
        one(foo + "function Foo:show() print(self.<ref>name) end")
    }

    @Test
    fun `annotated type is a reference to its class`() {
        one("--- A thing.\n---@class <def>Foo\nlocal Foo = {}\n---@param p <ref>Foo\nlocal function f(p) end")
    }

    @Test
    fun `annotation is not read across a blank line`() {
        one(
            "---@class Foo\nlocal Foo = {}\n---@type Foo\n\nlocal x = {}\nx.<def>name = 1\nFoo.name = 2\n"
            + "print(x.<ref>name)",
        )
    }

    @Test
    fun `class of another file`() {
        check(
            TestFile(
                "foo.lua",
                "---@class <def>Foo\nlocal Foo = {}",
            ),
            TestFile(
                "main.lua",
                "---@type <ref>Foo|nil\nlocal x = make()",
            ),
        )
    }

    @Test
    fun `class owns the fields of its table`() {
        one(
            "---@class Foo\nlocal Foo = { <def>size = 1 }\n---@param p Foo\nlocal function f(p) return p.<ref>size "
            + "end",
        )
    }

    @Test
    fun `class owns the methods of its table`() {
        one(
            "---@class Foo\nlocal Foo = {}\nfunction Foo:<def>show() end\n---@type Foo\nlocal x = make()\n"
            + "x:<ref>show()",
        )
    }

    @Test
    fun `constructor field wins over a later assignment`() {
        one("local M = { <def>n = 1 }\nM.n = 2\nprint(M.<ref>n)")
    }

    @Test
    fun `field assigned later`() {
        one("local M = {}\nM.<def>version = '1'\nprint(M.<ref>version)")
    }

    @Test
    fun `field of a global defined through _G`() {
        one("_G.App = {}\nfunction App.<def>start() end\n_G.App.<ref>start()")
    }

    @Test
    fun `field of a local assigned later`() {
        one("local M\nM = {}\nfunction M.<def>new() end\nM.<ref>new()")
    }

    @Test
    fun `field of a local of unknown value`() {
        one("local obj = unknown()\nobj.<def>x = 1\nprint(obj.<ref>x)")
    }

    @Test
    fun `field of a module required from an excluded folder`() {
        myFixture.withExcluded(
            "build",
        ) {
            check(
                TestFile(
                    "src/util.lua",
                    "local M = {}\nfunction M.<def>trim(s) return s end\nreturn M",
                ),
                TestFile(
                    "build/main.lua",
                    "local util = require('util')\nutil.<ref>trim(' x ')",
                ),
            )
        }
    }

    @Test
    fun `field of a module returning a table`() {
        check(
            TestFile(
                "conf.lua",
                "return {\n  <def>port = 8080,\n}",
            ),
            TestFile(
                "main.lua",
                "local conf = require('conf')\nprint(conf.<ref>port)",
            ),
        )
    }

    @Test
    fun `field of a parameter`() {
        one("local function f(opts)\n  opts.<def>x = 1\n  print(opts.<ref>x)\nend")
    }

    @Test
    fun `field of a parent class`() {
        one(
            "---@class Base\n---@field <def>id number\n\n---@class Foo : Base\nlocal Foo = {}\n---@type Foo\nlocal "
            + "x = make()\n"
            + "print(x.<ref>id)",
        )
    }

    @Test
    fun `field of a required module`() {
        check(
            TestFile(
                "lua/app/util.lua",
                "local M = {}\nfunction M.<def>trim(s) return s end\nreturn M",
            ),
            TestFile(
                "init.lua",
                "local util = require('app.util')\nutil.<ref>trim(' x ')",
            ),
        )
    }

    @Test
    fun `field of an annotated global`() {
        one(foo + "---@type Foo\ncurrent = make()\nprint(current.<ref>name)")
    }

    @Test
    fun `field of an annotated local`() {
        one(foo + "---@type Foo\nlocal x = make()\nprint(x.<ref>name)")
    }

    @Test
    fun `field of an annotated method parameter`() {
        one(foo + "local M = {}\n---@param p? Foo[]\nfunction M.f(p) return p.<ref>name end")
    }

    @Test
    fun `field of an annotated parameter`() {
        one(foo + "---@param n number\n---@param p Foo the thing\nlocal function f(n, p) return p.<ref>name end")
    }

    @Test
    fun `field of an annotated return`() {
        one(foo + "--- Builds one.\n---@return Foo\nlocal function make() return build() end\nprint(make().<ref>name)")
    }

    @Test
    fun `field set on self`() {
        one(
            "local Dog = {}\nfunction Dog:init()\n  self.<def>name = 'rex'\nend\nfunction Dog:show()\n  "
            + "print(self.<ref>name)\nend",
        )
    }

    @Test
    fun `field typed by a class`() {
        one(
            "---@class Bar\n---@field <def>n number\n\n---@class Foo\n---@field bar Bar\n\n---@param p Foo\nlocal "
            + "function f(p) return "
            + "p.bar.<ref>n end",
        )
    }

    @Test
    fun `fields of two parameters are apart`() {
        one("local function f(a, b)\n  a.x = 1\n  b.<def>x = 2\n  print(b.<ref>x)\nend")
    }

    @Test
    fun `function alias keeps the return type`() {
        one(
            "local M = {}\nfunction M.new() return { <def>field = 1 } end\nlocal new = M.new\nlocal create = new\n"
            + "print(create().<ref>field)",
        )
    }

    @Test
    fun `generic for`() {
        one("for k, <def>v in pairs({}) do print(<ref>v) end")
    }

    @Test
    fun `global across files`() {
        check(
            TestFile("util.lua", "function <def>helper() end"),
            TestFile("main.lua", "<ref>helper()"),
        )
    }

    @Test
    fun `global assignment`() {
        one("<def>DEBUG = false\nif <ref>DEBUG then end")
    }

    @Test
    fun `global defined through _G`() {
        check(
            TestFile(
                "util.lua",
                "_G.<def>helper = function() end",
            ),
            TestFile("main.lua", "<ref>helper()"),
        )
    }

    @Test
    fun `global function defined through _ENV`() {
        one("function _ENV.<def>setup() end\n<ref>setup()")
    }

    @Test
    fun `global of another file after that file changes`() {
        val util = myFixture.addFileToProject("util.lua", "function helper() end\n")
        val main = myFixture.configureByText("main.lua", "helper()\nrenamed()\n")
        val refs = PsiTreeUtil
            .findChildrenOfType(main, LuaNameRef::class.java)
            .associateBy { it.name }
        assertEquals(
            util,
            LuaResolve.resolveName(refs.getValue("helper")).single().containingFile,
        )
        assertEmpty(LuaResolve.resolveName(
            refs.getValue("renamed"),
        ))
        val documents = PsiDocumentManager.getInstance(project)
        val document = documents.getDocument(util) ?: error("no document")
        WriteCommandAction.runWriteCommandAction(
            project,
        ) {
            document.setText("function renamed() end\n")
            documents.commitDocument(document)
        }
        assertEmpty(LuaResolve.resolveName(
            refs.getValue("helper"),
        ))
        assertEquals(
            util,
            LuaResolve.resolveName(refs.getValue("renamed")).single().containingFile,
        )
    }

    @Test
    fun `global of files that require each other`() {
        check(
            TestFile("a.lua", "function helper() end"),
            TestFile(
                "far.lua",
                "require('near')\nfunction <def>helper() end",
            ),
            TestFile("near.lua", "require('far')"),
            TestFile(
                "main.lua",
                "require('near')\n<ref>helper()",
            ),
        )
    }

    @Test
    fun `global of the nearest required file`() {
        check(
            TestFile("a.lua", "function helper() end"),
            TestFile(
                "far.lua",
                "require('main')\nfunction helper() end",
            ),
            TestFile("first.lua", "require('far')"),
            TestFile(
                "second.lua",
                "function <def>helper() end",
            ),
            TestFile(
                "main.lua",
                "require('first')\nrequire('second')\n<ref>helper()",
            ),
        )
    }

    @Test
    fun `global table`() {
        check(
            TestFile(
                "app.lua",
                "App = {}\nfunction App.<def>start() end",
            ),
            TestFile("main.lua", "App.<ref>start()"),
        )
    }

    @Test
    fun `goto label`() {
        one("for i = 1, 3 do\n  if i == 2 then goto <ref>continue end\n  ::<def>continue::\nend")
    }

    @Test
    fun `local`() {
        one("local <def>x = 1\nprint(<ref>x)")
    }

    @Test
    fun `local declared after the use is not visible`() {
        one("<def>x = 1\nlocal function f() return <ref>x end\nlocal x = 2")
    }

    @Test
    fun `local function is visible in its body`() {
        one("local function <def>fact(n)\n  return n <= 1 and 1 or n * <ref>fact(n - 1)\nend")
    }

    @Test
    fun `local is not visible in its own initializer`() {
        one("local <def>x = 1\nlocal x = <ref>x + 1")
    }

    @Test
    fun `method through self`() {
        one(
            "local Dog = {}\nDog.__index = Dog\nfunction Dog:<def>bark() end\nfunction Dog:run()\n  "
            + "self:<ref>bark()\nend",
        )
    }

    @Test
    fun `nested table`() {
        one("local M = { sub = { <def>x = 1 } }\nprint(M.sub.<ref>x)")
    }

    @Test
    fun `numeric for`() {
        one("for <def>i = 1, 10 do print(<ref>i) end")
    }

    @Test
    fun `object through a constructor`() {
        one(
            "local Dog = {}\nDog.__index = Dog\nfunction Dog.new()\n  return setmetatable({}, Dog)\nend\nfunction "
            + "Dog:<def>bark() end\n"
            + "local d = Dog.new()\nd:<ref>bark()",
        )
    }

    @Test
    fun `or default table`() {
        one("local M = M or {}\nM.<def>x = 1\nprint(M.<ref>x)")
    }

    @Test
    fun `parameter`() {
        one("local function f(<def>a, b)\n  return <ref>a + b\nend")
    }

    @Test
    fun `parent class is a reference`() {
        one("---@class <def>Base\n\n---@class Foo : <ref>Base\nlocal Foo = {}")
    }

    @Test
    fun `repeat until sees the block locals`() {
        one("repeat\n  local <def>done = true\nuntil <ref>done")
    }

    @Test
    fun `require`() {
        resolve.toFile(
            "lua/app/util.lua",
            TestFile("lua/app/util.lua", "return {}"),
            TestFile(
                "init.lua",
                "local u = require('<ref>app.util')",
            ),
        )
    }

    @Test
    fun `require init lua`() {
        resolve.toFile(
            "app/init.lua",
            TestFile("app/init.lua", "return {}"),
            TestFile(
                "main.lua",
                "local app = require \"<ref>app\"",
            ),
        )
    }

    @Test
    fun `shadowing in a nested block`() {
        one("local x = 1\ndo\n  local <def>x = 2\n  print(<ref>x)\nend")
    }

    @Test
    fun `string key assignment`() {
        one("local t = {}\nt[<def>'name'] = 1\nprint(t.<ref>name)")
    }

    @Test
    fun `string key chain`() {
        one("local t = { sub = { <def>x = 1 } }\nprint(t['sub'].<ref>x)")
    }

    @Test
    fun `string key in a constructor`() {
        one("local t = { [<def>\"name\"] = 1 }\nprint(t.<ref>name)")
    }

    @Test
    fun `string key read`() {
        one("local t = { <def>name = 1 }\nprint(t[\"<ref>name\"])")
    }

    @Test
    fun `table field under an annotation`() {
        one(
            "local M = {\n  virt = { -- state\n    ---@type X\n    <def>last = { {} }, ---@type Y\n    idx = { mode "
            + "= 1 },\n  },\n}\n"
            + "print(M.virt.<ref>last, M.virt.idx)",
        )
    }
}

package me.kevinlot.lite.lua


/** Colors and editor helpers (comments, rainbow brackets). */
class LuaHighlightingTest : LuaTestCase() {
    fun `test table field under an annotation`() = one(
        "local M = {\n  virt = { -- state\n    ---@type X\n    <def>last = { {} }, ---@type Y\n    idx = { mode = 1 },\n  },\n}\nprint(M.virt.<ref>last, M.virt.idx)",
    )

    fun `test annotated type is a reference to its class`() = one("--- A thing.\n---@class <def>Foo\nlocal Foo = {}\n---@param p <ref>Foo\nlocal function f(p) end")

    fun `test field of an annotated parameter`() = one(foo + "---@param n number\n---@param p Foo the thing\nlocal function f(n, p) return p.<ref>name end")

    fun `test field of an annotated method parameter`() = one(foo + "local M = {}\n---@param p? Foo[]\nfunction M.f(p) return p.<ref>name end")

    fun `test field of an annotated local`() = one(foo + "---@type Foo\nlocal x = make()\nprint(x.<ref>name)")

    fun `test field of an annotated global`() = one(foo + "---@type Foo\ncurrent = make()\nprint(current.<ref>name)")

    fun `test field of an annotated return`() = one(foo + "--- Builds one.\n---@return Foo\nlocal function make() return build() end\nprint(make().<ref>name)")

    fun `test annotated field through self`() = one(foo + "function Foo:show() print(self.<ref>name) end")

    fun `test annotation is not read across a blank line`() = one("---@class Foo\nlocal Foo = {}\n---@type Foo\n\nlocal x = {}\nx.<def>name = 1\nFoo.name = 2\nprint(x.<ref>name)")
}

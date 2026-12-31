package me.kevinlot.lite.lua

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class LuaTestCase : BasePlatformTestCase() {
    protected val foo = "---@class Foo\n---@field id number\n---@field <def>name string\nlocal Foo = {}\n"

    protected val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture, parses = true, single = true)
        }

    protected fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    protected fun one(code: String) {
        check(TestFile("main.lua", code))
    }
}

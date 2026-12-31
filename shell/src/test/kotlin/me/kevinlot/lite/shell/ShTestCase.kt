package me.kevinlot.lite.shell

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.parses

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class ShTestCase : BasePlatformTestCase() {
    protected val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture, parses = true)
        }

    protected fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    protected fun one(code: String) {
        check(TestFile("main.sh", code))
    }

    protected fun parses(code: String) {
        myFixture.parses("a.sh", code)
    }
}

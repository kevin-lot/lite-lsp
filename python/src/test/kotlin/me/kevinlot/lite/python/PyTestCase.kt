package me.kevinlot.lite.python

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.python.psi.PyNamedDecl
import me.kevinlot.lite.python.resolve.PyEnvironments

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class PyTestCase : BasePlatformTestCase() {
    protected val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture)
        }

    override fun tearDown() {
        try {
            PyEnvironments
                .getInstance(project)
                .clearForTests()
        } finally {
            super.tearDown()
        }
    }

    protected fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    protected fun declarations(code: String): List<PyNamedDecl> {
        return PsiTreeUtil
            .findChildrenOfType(
                myFixture.configureByText("a.py", code),
                PyNamedDecl::class.java,
            )
            .toList()
    }

    protected fun one(code: String) {
        check(TestFile("main.py", code))
    }

    protected fun unresolved(code: String) {
        resolve.none(TestFile("main.py", code))
    }
}

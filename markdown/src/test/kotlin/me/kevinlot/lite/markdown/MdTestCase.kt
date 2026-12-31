package me.kevinlot.lite.markdown

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.lex

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class MdTestCase : BasePlatformTestCase() {
    protected val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture)
        }

    protected fun tokens(text: String): List<FoundToken> {
        return lex(MdLexer(), text).map { FoundToken(it.type.toString(), it.text) }
    }
}

data class FoundToken(
    val type: String,
    val text: String,
)

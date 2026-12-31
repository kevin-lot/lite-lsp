package me.kevinlot.lite.groovy

import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.LexedToken
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.lex
import me.kevinlot.lite.core.parses

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class GroovyTestCase : BasePlatformTestCase() {
    protected companion object {
        const val TOLERATED_ERROR_RATE = 0.02
    }

    protected val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture, parses = true, single = true)
        }

    protected fun category(type: IElementType): String? {
        val hasCategory = type in GroovyTokens.COMMENTS || type in GroovyTokens.STRINGS || type == GroovyTokens.IDENT
        return type
            .toString()
            .takeIf { hasCategory || type == GroovyTokens.NUMBER }
    }

    protected fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    protected fun firstError(file: PsiFile): String? {
        return LiteCorpus.firstError(file)
    }

    /** The tokens of [text] without blanks, a name, a literal or a comment shown with its category: `IDENT<x>`. */
    protected fun lex(text: String): String {
        return tokens(text)
            .filter { it.type != TokenType.WHITE_SPACE }
            .joinToString(
                " ",
            ) { (type, token) -> category(type)?.let { "$it<$token>" } ?: token }
    }

    protected fun one(code: String) {
        check(TestFile("main.groovy", code))
    }

    @IgnorableReturnValue
    protected fun parses(
        name: String,
        code: String,
    ): PsiFile {
        return myFixture.parses(name, code)
    }

    protected fun tokens(text: String): List<LexedToken> {
        return lex(GroovyLexer(), text)
    }
}

package me.kevinlot.lite.scala

import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.LexedToken
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.lex
import me.kevinlot.lite.core.parses

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class ScalaTestCase : BasePlatformTestCase() {
    protected val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture, parses = true, single = true)
        }

    protected fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    /** Names declared by the file, in source order. */
    protected fun declared(file: PsiFile): List<String?> {
        return PsiTreeUtil
            .findChildrenOfType(file, ScalaNamed::class.java)
            .map { it.name }
    }

    protected fun firstError(file: PsiFile): String? {
        return LiteCorpus.firstError(file)
    }

    protected fun lex(text: String): String {
        return tokens(text)
            .filter { it.type.toString() != "WHITE_SPACE" }
            .joinToString(
                " ",
            ) { (type, token) ->
                when (type.toString()) {
                    "IDENT",
                    "OP",
                    "NUMBER",
                    "CHAR",
                    "SYMBOL",
                    "STRING",
                    "INTERPOLATOR",
                    "ISTRING_BEGIN",
                    "ISTRING_TEXT",
                    "ISTRING_END",
                    "LINE_COMMENT",
                    "BLOCK_COMMENT",
                    "DOC_COMMENT",
                    "SHEBANG",
                    "BAD_CHARACTER" -> "$type<$token>"
                    else -> token
                }
            }
    }

    protected fun one(code: String) {
        check(TestFile("Main.scala", code))
    }

    @IgnorableReturnValue
    protected fun parses(code: String): PsiFile {
        return parses("Main.scala", code)
    }

    @IgnorableReturnValue
    protected fun parses(
        name: String,
        code: String,
    ): PsiFile {
        return myFixture.parses(name, code)
    }

    protected fun tokens(text: String): List<LexedToken> {
        return lex(ScalaLexer(), text)
    }
}

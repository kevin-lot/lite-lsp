package me.kevinlot.lite.groovy

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.lex
import me.kevinlot.lite.core.parses
import me.kevinlot.lite.groovy.upstream.lexer.GroovyLexer
import me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes as G

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class GroovyTestCase : BasePlatformTestCase() {
    protected companion object {
        const val TOLERATED_ERROR_RATE = 0.02
    }

    protected val resolve get() = MarkedResolve(myFixture, parses = true, single = true)

    protected fun category(type: IElementType): String? = when (type) {
        G.IDENTIFIER -> "IDENT"
        in GroovyTokens.NUMBERS -> "NUMBER"
        in GroovyTokens.STRINGS, GroovyTokenTypes.mREGEX_LITERAL, GroovyTokenTypes.mDOLLAR_SLASH_REGEX_LITERAL -> "STRING"
        G.GSTRING_BEGIN, G.SLASHY_BEGIN, G.DOLLAR_SLASHY_BEGIN -> "GSTRING_BEGIN"
        G.GSTRING_CONTENT, G.SLASHY_CONTENT, G.DOLLAR_SLASHY_CONTENT -> "GSTRING_TEXT"
        G.GSTRING_END, G.SLASHY_END, G.DOLLAR_SLASHY_END -> "GSTRING_END"
        G.SL_COMMENT -> "LINE_COMMENT"
        G.ML_COMMENT -> "BLOCK_COMMENT"
        GroovyTokenTypes.mDOC_COMMENT -> "DOC_COMMENT"
        G.SH_COMMENT -> "SHEBANG"
        else -> null
    }

    protected fun check(vararg files: Pair<String, String>) = resolve.check(*files)

    protected fun firstError(file: PsiFile) = LiteCorpus.firstError(file)

    /** The tokens of [text] without blanks, a name, a literal or a comment shown with its category: `IDENT<x>`. */
    protected fun lex(text: String): String {
        return tokens(text)
            .filter { it.type != TokenType.WHITE_SPACE && it.type != G.NL }
            .joinToString(" ") { (type, token) -> category(type)?.let { "$it<$token>" } ?: token }
    }

    protected fun named(
        file: PsiFile,
        name: String,
    ): PsiElement {
        return PsiTreeUtil.findChildrenOfType(file, PsiNameIdentifierOwner::class.java).first {
            it.name == name && it.nameIdentifier != null
        }
    }

    protected fun one(code: String) = check("main.groovy" to code)

    protected fun parses(
        name: String,
        code: String,
    ) = myFixture.parses(name, code)

    protected fun tokens(text: String) = lex(GroovyLexer(), text)
}

package me.kevinlot.lite.python.parser

import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.python.lexer.PyTokens as T
import me.kevinlot.lite.python.parser.PyElementTypes as E

/** The patterns of `case`: a name alone is a declaration, a class or a dotted name is a reference. */
abstract class PyPatternParser : PyExpressionParser() {
    private companion object {
        val NUMBER_STARTS = TokenSet.orSet(SIGNS, CONSTANTS)
    }

    /** `a, b`: a sequence without brackets. */
    protected fun patterns() {
        val m = mark()
        do {
            required { pattern() }
        } while (eat(T.COMMA) && !at(T.COLON) && !ended())
        m.done(E.PATTERN)
    }

    /** `Point`, `Point(x, y=0)`, `Color.RED`. */
    private fun classOrValue() {
        dottedName()
        if (at(T.LPAR)) bracketed(T.RPAR) { keywordPattern() }
    }

    private fun keywordPattern(): Boolean {
        if (at(T.IDENTIFIER) && la(1) == T.EQ) {
            advance()
            advance()
        }
        return pattern()
    }

    /** `"key": pattern` or `**rest` */
    private fun mappingItem(): Boolean {
        val found = pattern()
        if (eat(T.COLON)) required { pattern() }
        return found
    }

    /** `a | b as c` */
    private fun pattern(): Boolean {
        nested {
            val m = mark()
            if (!simple()) {
                m.drop()
                return false
            }
            while (eat(T.op("|"))) required { simple() }
            if (eat(T.kw("as"))) required { target() }
            m.done(E.PATTERN)
        }
        return true
    }

    private fun simple(): Boolean {
        when {
            atAny(STARS) -> {
                advance()
                required { simple() }
            }
            at(T.IDENTIFIER) && (la(1) == T.DOT || la(1) == T.LPAR) -> classOrValue()
            atWord("_") -> advance()
            at(T.IDENTIFIER) -> leaf(E.TARGET_EXPRESSION)
            atAny(NUMBER_STARTS) -> return binary(SUM)
            at(T.LPAR) -> bracketed(T.RPAR) { pattern() }
            at(T.LBRACKET) -> bracketed(T.RBRACKET) { pattern() }
            at(T.LBRACE) -> bracketed(T.RBRACE) { mappingItem() }
            else -> return strings()
        }
        return true
    }
}

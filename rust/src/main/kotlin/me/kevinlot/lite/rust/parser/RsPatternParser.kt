package me.kevinlot.lite.rust.parser

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E

/** The patterns of `let`, `match`, `for` and the parameters. */
abstract class RsPatternParser : RsTypeParser() {
    protected companion object {
        val MODES = TokenSet.create(T.kw("mut"), T.kw("ref"))
        val RANGES = TokenSet.create(T.op(".."), T.op("..."), T.op("..="))

        /** After a name, they show a path, a macro or a range: not a new variable. */
        val AFTER_PATH = TokenSet.orSet(
            RANGES,
            TokenSet.create(
                T.COLON_COLON,
                T.EXCLAMATION,
                T.LBRACE,
                T.LPAREN,
                T.LT,
            ),
        )
        val FIELD_NAMES = TokenSet.create(T.IDENT, T.INTEGER)

        /** The start of a limit of `1..=2`. */
        val LIMIT_STARTS = TokenSet.orSet(
            T.LITERALS,
            PATH_STARTS,
            TokenSet.create(T.kw("const"), T.op("-")),
        )
    }

    /** `{ … }` */
    protected abstract fun block()

    override fun pattern() {
        nested {
            val m = mark()
            when {
                at(T.LPAREN) -> {
                    patterns(T.RPAREN)
                    m.done(E.PAT)
                }
                at(T.LBRACK) -> {
                    patterns(T.RBRACK)
                    m.done(E.PAT)
                }
                at(T.AND) -> {
                    advance()
                    eat(T.kw("mut"))
                    pattern()
                    m.done(E.PAT)
                }
                eat(T.kw("box")) -> {
                    pattern()
                    m.done(E.PAT)
                }
                eat(T.UNDERSCORE) -> m.done(E.PAT)
                atAny(RANGES) -> {
                    advance()
                    if (atAny(LIMIT_STARTS)) limit()
                    m.done(E.PAT)
                }
                atAny(MODES) || (at(T.IDENT) && !isIn(after(here()), AFTER_PATH)) -> {
                    binding()
                    if (eat(T.AT)) pattern()
                    m.done(E.PAT_IDENT)
                }
                atPath() -> pathPattern(m)
                atAny(LIMIT_STARTS) -> {
                    limit()
                    rangeEnd(m)
                }
                else -> {
                    b.error("Pattern expected")
                    m.drop()
                }
            }
        }
    }

    /** `| A | B` */
    protected fun alternatives() {
        val m = mark()
        var isChoice = eat(T.OR)
        pattern()
        while (eat(T.OR)) {
            isChoice = true
            pattern()
        }
        when {
            isChoice -> m.done(E.PAT)
            else -> m.drop()
        }
    }

    protected fun literal() {
        leaf(E.LIT_EXPR)
    }

    /** `ref mut a` */
    private fun binding() {
        val m = mark()
        if (atAny(MODES)) {
            val mode = mark()
            eat(T.kw("ref"))
            eat(T.kw("mut"))
            mode.done(E.BINDING_MODE)
        }
        expect(T.IDENT, "Name")
        m.done(E.PAT_BINDING)
    }

    /** `a: b`, `ref a` or `..` */
    private fun fieldPattern() {
        attributes()
        when {
            eat(T.op("..")) -> {}
            atAny(FIELD_NAMES) && b.rawLookup(after(here())) == T.COLON -> {
                advance()
                advance()
                alternatives()
            }
            else -> {
                eat(T.kw("box"))
                binding()
            }
        }
    }

    /** `1`, `-1`, `A::B` or `const { 1 }` */
    private fun limit() {
        val m = mark()
        when {
            eat(T.op("-")) -> {
                if (atAny(T.LITERALS)) literal()
                m.done(E.UNARY_EXPR)
            }
            eat(T.kw("const")) -> {
                block()
                m.done(E.BLOCK_EXPR)
            }
            atPath() -> {
                path(PathArguments.VALUE)
                m.done(E.PATH_EXPR)
            }
            else -> {
                m.drop()
                literal()
            }
        }
    }

    /** The pattern at [m] that starts with a path: `A::B`, `A(b)`, `A { b }`, `a!()` or `A..=B`. */
    private fun pathPattern(m: PsiBuilder.Marker) {
        val value = mark()
        path(PathArguments.VALUE)
        when {
            at(T.LPAREN) -> {
                value.drop()
                patterns(T.RPAREN)
                m.done(E.PAT_TUPLE_STRUCT)
            }
            eat(T.LBRACE) -> {
                value.drop()
                commaSeparated(T.RBRACE, T.COMMA) { fieldPattern() }
                expect(T.RBRACE, "'}'")
                m.done(E.PAT_STRUCT)
            }
            isMacroCall() -> {
                macroCall(value).drop()
                m.done(E.PAT)
            }
            else -> {
                value.done(E.PATH_EXPR)
                rangeEnd(m)
            }
        }
    }

    /** The patterns up to [close], with the brackets around them. */
    private fun patterns(close: IElementType) {
        advance()
        commaSeparated(
            close,
            T.COMMA,
        ) {
            attributes()
            alternatives()
        }
        expect(close, "'$close'")
    }

    /** `..=b`, after the first limit of the pattern at [m]. */
    private fun rangeEnd(m: PsiBuilder.Marker) {
        if (atAny(RANGES)) {
            advance()
            if (atAny(LIMIT_STARTS)) limit()
        }
        m.done(E.PAT)
    }
}

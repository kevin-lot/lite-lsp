package me.kevinlot.lite.rust.parser

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E

/**
 * The paths and the types, with their parameters, arguments and bounds.
 * A choice reads the raw tokens ahead, and never parses the same code two times.
 */
abstract class RsTypeParser : LiteParser(
    brackets = mapOf(
        T.RBRACE to T.LBRACE,
        T.RBRACK to T.LBRACK,
        T.RPAREN to T.LPAREN,
    ),
    comments = T.COMMENTS,
    name = T.IDENT,
    softKeyword = T.SOFT_KEYWORD,
) {
    protected companion object {
        /** Bounds the search of the `:` of a parameter. */
        const val MAX_PATTERN_TOKENS = 100

        val FUNCTION_TYPE_STARTS = TokenSet.create(
            T.kw("extern"),
            T.kw("fn"),
            T.kw("unsafe"),
        )
        val NAMES = TokenSet.create(T.IDENT, T.UNDERSCORE)
        val SEGMENTS = TokenSet.create(
            T.IDENT,
            T.kw("Self"),
            T.kw("crate"),
            T.kw("self"),
            T.kw("super"),
        )

        /** What can start a value in type arguments: `A<1>`, `A<-1>`, `A<{ B }>`. */
        val CONSTANT_STARTS = TokenSet.orSet(
            T.LITERALS,
            TokenSet.create(T.LBRACE, T.op("-")),
        )

        /** After `<`, they show parameters, not the type of `<A>::b`. */
        val PARAMETER_STARTS = TokenSet.create(T.GT, T.HASH, T.kw("const"))
        val AFTER_PARAMETER = TokenSet.create(T.ASSIGN, T.COLON, T.COMMA, T.GT)
        val PATH_STARTS = TokenSet.orSet(
            SEGMENTS,
            TokenSet.create(T.COLON_COLON, T.LT),
        )

        /** After `dyn`, they show that it is a keyword. */
        val AFTER_DYN = TokenSet.orSet(
            SEGMENTS,
            TokenSet.create(
                T.COLON_COLON,
                T.LBRACK,
                T.LIFETIME,
                T.LPAREN,
                T.QUESTION,
                T.kw("for"),
                T.op("~"),
            ),
        )
        val BOUND_STARTS = TokenSet.orSet(
            AFTER_DYN,
            TokenSet.create(T.kw("const"), T.kw("use")),
        )
        val WHERE_ENDS = TokenSet.create(T.ASSIGN, T.LBRACE, T.SEMI)
    }

    /** The attributes `#[…]` here, also the inner ones `#![…]`. */
    protected abstract fun attributes()

    /** Reads the macro call after its path, and ends the node at [m]. */
    protected abstract fun macroCall(m: PsiBuilder.Marker): PsiBuilder.Marker

    /** The pattern of a parameter, without alternatives. */
    protected abstract fun pattern()

    /** A value in type arguments, or the length of an array. */
    protected abstract fun value()

    /** A value without a binary operator, before a `>`. */
    protected abstract fun valueBeforeAngle()

    /** At `dyn A`, not at a type with the name `dyn`. */
    protected fun atDyn(): Boolean {
        return atWord("dyn") && isIn(after(here()), AFTER_DYN)
    }

    protected fun atPath(): Boolean {
        return atAny(PATH_STARTS)
    }

    /** `A + 'a + ?B` */
    protected fun bounds() {
        while (atAny(BOUND_STARTS) || at(T.LT)) {
            polybound()
            if (!eat(T.PLUS)) break
        }
    }

    /** `: A + B` */
    protected fun boundsAfterColon() {
        if (!at(T.COLON)) return
        val m = mark()
        advance()
        bounds()
        m.done(E.TYPE_PARAM_BOUNDS)
    }

    /** `extern "C"` */
    protected fun externAbi() {
        if (eat(T.kw("extern"))) eat(T.STRING)
    }

    /** `for<'a>` */
    protected fun forLifetimes() {
        if (!at(T.kw("for"))) return
        advance()
        genericParameters()
    }

    protected fun genericParameters() {
        if (!at(T.LT)) return
        val m = mark()
        advance()
        commaSeparated(
            T.GT,
            T.COMMA,
        ) { nested { genericParameter() } }
        expect(T.GT, "'>'")
        m.done(E.TYPE_PARAMETER_LIST)
    }

    /** At `<` of parameters, not of `<A as B>::C`. */
    protected fun isGenericParameters(): Boolean {
        val first = after(here())
        return at(T.LT) && (
            isIn(first, PARAMETER_STARTS)
            || (isIn(
                first,
                TokenSet.create(T.IDENT, T.LIFETIME),
            ) && isIn(after(first), AFTER_PARAMETER))
        )
    }

    /** A macro call `a!(…)`: the `!` is before a bracket, or before a name and a bracket. */
    protected fun isMacroCall(): Boolean {
        if (!at(T.EXCLAMATION)) return false
        val next = after(here())
        return isIn(next, T.OPENINGS) || (b.rawLookup(next) == T.IDENT && isIn(after(next), T.OPENINGS))
    }

    protected fun parameter() {
        val m = mark()
        attributes()
        if (hasPattern()) {
            pattern()
            expect(T.COLON, "':'")
        }
        if (!eat(T.op("..."))) type()
        m.done(E.VALUE_PARAMETER)
    }

    /** `(a: A, B, ...)`: the parameters of a function, of a type `fn` or of `Fn(A)`. */
    protected fun parameters() {
        val m = mark()
        if (expect(T.LPAREN, "'('")) {
            commaSeparated(T.RPAREN, T.COMMA) { parameter() }
            expect(T.RPAREN, "')'")
        }
        m.done(E.VALUE_PARAMETER_LIST)
    }

    /** `a::b::<C>::d`: a node for each segment, with the ones before it. */
    protected fun path(arguments: PathArguments) {
        var m = mark()
        if (at(T.LT)) typeQualifier()
        eat(T.COLON_COLON)
        segment(arguments)
        while (at(T.COLON_COLON) && isIn(after(here()), SEGMENTS)) {
            m = finish(m, E.PATH)
            advance()
            segment(arguments)
        }
        m.done(E.PATH)
    }

    /** `-> A` */
    protected fun returnType() {
        if (!at(T.op("->"))) return
        val m = mark()
        advance()
        type(hasBounds = false)
        m.done(E.RET_TYPE)
    }

    /** With [hasBounds], `A + B` is one type. */
    protected fun type(hasBounds: Boolean = true): Unit {
        nested {
            val m = mark()
            when {
                at(T.LPAREN) -> tupleType(m)
                at(T.LBRACK) -> {
                    advance()
                    type()
                    if (eat(T.SEMI)) value()
                    expect(T.RBRACK, "']'")
                    m.done(E.ARRAY_TYPE)
                }
                at(T.AND) || at(T.STAR) -> {
                    advance()
                    eat(T.LIFETIME)
                    if (!eat(T.kw("mut"))) eat(T.kw("const"))
                    type(hasBounds)
                    m.done(E.REF_LIKE_TYPE)
                }
                eat(T.EXCLAMATION) || eat(T.UNDERSCORE) -> m.done(E.TYPE)
                at(T.kw("for")) -> {
                    val isFunction = isIn(afterLifetimes(), FUNCTION_TYPE_STARTS)
                    if (isFunction) {
                        forLifetimes()
                        functionType(m)
                    } else {
                        bounds()
                        m.done(E.TRAIT_TYPE)
                    }
                }
                atFunctionType() -> functionType(m)
                at(T.kw("impl")) || atDyn() -> {
                    if (!eat(T.kw("impl"))) soft()
                    bounds()
                    m.done(E.TRAIT_TYPE)
                }
                atPath() -> {
                    path(PathArguments.TYPE)
                    typeOfPath(m, hasBounds)
                }
                else -> {
                    b.error("Type expected")
                    m.drop()
                }
            }
        }
    }

    /** `<A, 'a, 3, Item = B>`, after `::` in an expression. */
    protected fun typeArguments() {
        val m = mark()
        eat(T.COLON_COLON)
        advance()
        commaSeparated(
            T.GT,
            T.COMMA,
        ) { nested { typeArgument() } }
        expect(T.GT, "'>'")
        m.done(E.TYPE_ARGUMENT_LIST)
    }

    /** The type at [m] that starts with a path, already read: `A`, `A + B` or `a!()`. */
    protected fun typeOfPath(
        m: PsiBuilder.Marker,
        hasBounds: Boolean,
    ) {
        if (isMacroCall()) {
            macroCall(m).done(E.TYPE)
            return
        }
        if (!hasBounds || !at(T.PLUS)) {
            m.done(E.PATH_TYPE)
            return
        }
        val bound = finish(m, E.TRAIT_REF)
        val polybound = finish(bound, E.BOUND)
        val type = finish(polybound, E.POLYBOUND)
        advance()
        bounds()
        type.done(E.TRAIT_TYPE)
    }

    protected fun whereClause() {
        if (!at(T.kw("where"))) return
        val m = mark()
        advance()
        while (!atAny(WHERE_ENDS) && !b.eof()) {
            val predicate = mark()
            attributes()
            forLifetimes()
            if (!eat(T.LIFETIME)) type(hasBounds = false)
            boundsAfterColon()
            predicate.done(E.WHERE_PRED)
            if (!eat(T.COMMA)) break
        }
        m.done(E.WHERE_CLAUSE)
    }

    /** The step after `for<'a, 'b>`: only lifetimes are there. */
    private fun afterLifetimes(): Int {
        var step = after(after(here()))
        while (isIn(
            step,
            TokenSet.create(T.COMMA, T.LIFETIME),
        )) step = after(step)
        return after(step)
    }

    /** At `fn(`, after `unsafe extern "C"`. A `fn` before a name starts the next item: the type is not written yet. */
    private fun atFunctionType(): Boolean {
        var step = here()
        for (type in listOf(T.kw("unsafe"), T.kw("extern"), T.STRING)) if (b.rawLookup(step) == type) step = after(step)
        return b.rawLookup(step) == T.kw("fn") && b.rawLookup(after(step)) == T.LPAREN
    }

    /** `unsafe extern "C" fn(a: A) -> B`, in the node at [m]. */
    private fun functionType(m: PsiBuilder.Marker) {
        eat(T.kw("unsafe"))
        externAbi()
        expect(T.kw("fn"), "'fn'")
        parameters()
        returnType()
        m.done(E.TYPE)
    }

    private fun genericParameter() {
        val m = mark()
        attributes()
        if (eat(T.LIFETIME)) {
            if (eat(T.COLON)) bounds()
            m.drop()
            return
        }
        val isConstant = eat(T.kw("const"))
        expect(T.IDENT, "Name")
        if (isConstant) {
            if (eat(T.COLON)) type()
            if (eat(T.ASSIGN)) valueBeforeAngle()
            m.done(E.CONST_PARAMETER)
            return
        }
        boundsAfterColon()
        if (eat(T.ASSIGN)) type()
        m.done(E.TYPE_PARAMETER)
    }

    /** Whether a `:` comes before the end of the parameter here: `a: A`, not `A`. */
    private fun hasPattern(): Boolean {
        var step = here()
        repeat(
            MAX_PATTERN_TOKENS,
        ) {
            when (b.rawLookup(step)) {
                null,
                T.COMMA,
                T.RPAREN -> return false
                T.COLON -> return true
            }
            step = after(closing(step) ?: step)
        }
        return false
    }

    /** A bound: `A`, `'a`, `for<'a> A<'a>`, `?A`, `~const A`, `[const] A`, `(A)` or `use<'a, A>`. */
    private fun polybound() {
        val m = mark()
        val hasParentheses = eat(T.LPAREN)
        forLifetimes()
        if (!eat(T.QUESTION)) {
            val isBracket = eat(T.LBRACK)
            eat(T.op("~"))
            eat(T.kw("const"))
            if (isBracket) expect(T.RBRACK, "']'")
        }
        if (atWord("async") && isIn(after(here()), PATH_STARTS)) soft()
        val bound = mark()
        when {
            eat(T.LIFETIME) -> {}
            eat(T.kw("use")) -> if (at(T.LT)) typeArguments()
            atPath() -> {
                val trait = mark()
                path(PathArguments.TYPE)
                trait.done(E.TRAIT_REF)
            }
            else -> b.error("Trait expected")
        }
        bound.done(E.BOUND)
        if (hasParentheses) expect(T.RPAREN, "')'")
        m.done(E.POLYBOUND)
    }

    private fun segment(arguments: PathArguments) {
        if (!atAny(SEGMENTS)) {
            b.error("Name expected")
            return
        }
        advance()
        val hasColons = at(T.COLON_COLON)
        val open = if (hasColons) after(here()) else here()
        val next = b.rawLookup(open)
        when (arguments) {
            PathArguments.NONE -> {}
            PathArguments.TYPE -> {
                // `a as A <= b`
                if (next == T.LT && b.rawLookup(open + 1) != T.ASSIGN) typeArguments()
                if (next == T.LPAREN) {
                    eat(T.COLON_COLON)
                    parameters()
                    returnType()
                }
            }
            PathArguments.VALUE -> if (hasColons && next == T.LT) typeArguments()
        }
    }

    /** `()`, `(A)` or `(A, B)` */
    private fun tupleType(m: PsiBuilder.Marker) {
        advance()
        if (eat(T.RPAREN)) {
            m.done(E.UNIT_TYPE)
            return
        }
        type()
        val isTuple = eat(T.COMMA)
        if (isTuple) commaSeparated(T.RPAREN, T.COMMA) { type() }
        expect(T.RPAREN, "')'")
        m.done(if (isTuple) E.TUPLE_TYPE else E.PAREN_TYPE)
    }

    private fun typeArgument() {
        when {
            eat(T.LIFETIME) -> {}
            atAny(CONSTANT_STARTS) -> valueBeforeAngle()
            !at(T.IDENT) || atDyn() -> type()
            else -> {
                val m = mark()
                path(PathArguments.TYPE)
                when {
                    eat(T.ASSIGN) -> {
                        when {
                            atAny(CONSTANT_STARTS) -> valueBeforeAngle()
                            else -> type()
                        }
                        m.done(E.ASSOC_TYPE_BINDING)
                    }
                    eat(T.COLON) -> {
                        bounds()
                        m.done(E.ASSOC_TYPE_BINDING)
                    }
                    else -> typeOfPath(m, hasBounds = true)
                }
            }
        }
    }

    /** `<A as B>`, and the `::` after it. */
    private fun typeQualifier() {
        val m = mark()
        advance()
        type()
        if (eat(T.kw("as"))) {
            val trait = mark()
            nested { path(PathArguments.TYPE) }
            trait.done(E.TRAIT_REF)
        }
        expect(T.GT, "'>'")
        expect(T.COLON_COLON, "'::'")
        m.done(E.TYPE_QUAL)
    }

    /** The arguments that the segments of a path can have. */
    protected enum class PathArguments {
        /** `a::b`, in an import or an attribute. */
        NONE,

        /** `A<B>` or `Fn(A) -> B` */
        TYPE,

        /** `a::<B>`: without the `::`, `<` is an operator. */
        VALUE,
    }
}

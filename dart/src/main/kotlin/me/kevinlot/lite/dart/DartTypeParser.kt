package me.kevinlot.lite.dart

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

/**
 * The types, with what is around them: annotations, type parameters and parameters.
 * A choice reads the raw tokens ahead, and never parses the same code two times.
 */
abstract class DartTypeParser : LiteParser(
    brackets = mapOf(
        T.RBRACE to T.LBRACE,
        T.RBRACK to T.LBRACK,
        T.RPAREN to T.LPAREN,
    ),
    comments = T.COMMENTS,
    name = T.IDENT,
) {
    protected companion object {
        /** Bounds the lookahead in types inside types. */
        const val MAX_TYPE_LEVEL = 50

        /** Bounds the search of the end of `<A, B>`. */
        const val MAX_TYPE_TOKENS = 200

        val PARAMETER_WORDS = setOf("covariant", "late", "required")

        /** What follows the `?` of a type in an expression: `a is A? && b`, but not `a is A ? b : c`. */
        val AFTER_NULLABLE = TokenSet.create(
            T.ASSIGN,
            T.COLON,
            T.COMMA,
            T.QUESTION,
            T.RBRACE,
            T.RBRACK,
            T.RPAREN,
            T.SEMI,
            *listOf("!=", "&&", "..", "==", "=>", "??", "||").map(T::op).toTypedArray(),
        )
        val PARAMETER_KEYWORDS = TokenSet.create(
            T.kw("const"),
            T.kw("final"),
            T.kw("var"),
        )
        val PARAMETER_NAMES = TokenSet.create(T.IDENT, T.kw("super"), T.kw("this"))
        val PARAMETER_STARTS = TokenSet.orSet(
            PARAMETER_KEYWORDS,
            PARAMETER_NAMES,
            TokenSet.create(T.AT, T.kw("void")),
        )
        val TYPE_ARGUMENT_TOKENS = TokenSet.create(
            T.COMMA,
            T.DOT,
            T.IDENT,
            T.QUESTION,
            T.kw("extends"),
            T.kw("void"),
        )
    }

    protected var context = Context()

    protected abstract fun arguments()

    protected abstract fun expression()

    /** After the `<…>` at [from], or null when it cannot be one. */
    protected fun afterAngles(
        from: Int,
        level: Int = 0,
    ): Int? {
        if (b.rawLookup(from) != T.LT || level > MAX_TYPE_LEVEL) return null
        var open = 0
        var step = from
        repeat(
            MAX_TYPE_TOKENS,
        ) {
            val isParameters = isFunctionType(step)
            when (b.rawLookup(step)) {
                T.AT,
                T.LPAREN -> Unit
                T.GT -> open--
                T.LT -> open++
                else -> if (!isIn(step, TYPE_ARGUMENT_TOKENS)) return null
            }
            step = when {
                isParameters -> afterFunctionType(step, level) ?: return null
                b.rawLookup(step) == T.AT -> afterAnnotation(step, level) ?: return null
                b.rawLookup(step) == T.LPAREN -> afterRecord(step, level + 1) ?: return null
                else -> after(step)
            }
            if (open == 0) return step
        }
        return null
    }

    /** After the annotations at [from]. */
    protected fun afterMetadata(from: Int): Int {
        var step = from
        while (b.rawLookup(step) == T.AT) step = afterAnnotation(step) ?: return afterPath(after(step))
        return step
    }

    /** After the name `a.b.c` at [from]. */
    protected fun afterPath(from: Int): Int {
        var step = after(from)
        while (b.rawLookup(step) == T.DOT && b.rawLookup(after(step)) == T.IDENT) step = after(after(step))
        return step
    }

    /** After the type at [from], or null when there is no type. */
    protected fun afterType(
        from: Int,
        level: Int = 0,
    ): Int? {
        var step = when {
            isFunctionType(from) -> from
            b.rawLookup(from) == T.kw("void") -> after(from)
            b.rawLookup(from) == T.LPAREN -> afterRecord(from, level + 1) ?: return null
            b.rawLookup(from) == T.IDENT -> afterPath(from).let {
                if (b.rawLookup(it) == T.LT) afterAngles(it, level) else it
            }
            else -> null
        } ?: return null
        while (true) {
            if (b.rawLookup(step) == T.QUESTION) step = after(step)
            if (!isFunctionType(step)) return step
            step = afterFunctionType(step, level) ?: return null
        }
    }

    protected fun componentName() {
        name(E.COMPONENT_NAME)
    }

    /** Reads the soft keyword [word], when the current token is this one. */
    @IgnorableReturnValue
    protected fun eatSoft(word: String): Boolean {
        if (!atWord(word)) return false
        softWord()
        return true
    }

    /** `(A a, {required B b, C c = d})` */
    protected fun formalParameters() {
        val m = mark()
        if (expect(T.LPAREN, "'('")) {
            within(
                Context(),
            ) { formalParametersTo(T.RPAREN) }
            expect(T.RPAREN, "')'")
        }
        m.done(E.FORMAL_PARAMETER_LIST)
    }

    /** `= a` */
    protected fun initializer(type: IElementType = T.ASSIGN) {
        if (!at(type)) return
        val m = mark()
        advance()
        expression()
        m.done(E.VAR_INIT)
    }

    protected fun isFunctionType(step: Int): Boolean {
        return isWord(step, "Function") && isIn(
            after(step),
            TokenSet.create(T.LPAREN, T.LT),
        )
    }

    /** The name after a `.`, also `new`. */
    protected fun member() {
        if (!eat(T.kw("new"))) name()
    }

    /** `@a.B<C>.d(e)`: a space before `(` ends the annotation, as in `@a (int, int) f()`. */
    protected fun metadata() {
        while (at(T.AT)) {
            val m = mark()
            advance()
            path()
            if (afterAngles(here()) != null) typeArguments()
            if (eat(T.DOT)) member()
            if (at(T.LPAREN) && !isTrivia(-1)) arguments()
            m.done(E.METADATA)
        }
    }

    protected fun name(type: IElementType = E.REFERENCE_EXPRESSION) {
        if (at(T.IDENT)) {
            leaf(type)
            return
        }
        b.error("Name expected")
    }

    /** `a.b.c`: a reference around two for each dot. */
    protected fun path() {
        var m = mark()
        name()
        while (at(T.DOT) && b.rawLookup(after(here())) == T.IDENT) {
            advance()
            name()
            m = finish(m, E.REFERENCE_EXPRESSION)
        }
        m.drop()
    }

    /** Reads the current name as the keyword it is at this place. */
    protected fun softWord() {
        soft(T.SOFT_KEYWORDS[b.tokenText])
    }

    /** With [inExpression], a `?` can start `? a : b`. */
    protected fun type(inExpression: Boolean = false) {
        nested {
            val m = mark()
            typeParts(inExpression)
            m.done(E.TYPE)
        }
    }

    /** `<A, B>` */
    protected fun typeArguments() {
        val m = mark()
        advance()
        commaSeparated(T.GT, T.COMMA) { type() }
        expect(T.GT, "'>'")
        m.done(E.TYPE_ARGUMENTS)
    }

    /** `<A, B extends C>` */
    protected fun typeParameters() {
        if (!at(T.LT)) return
        val m = mark()
        advance()
        commaSeparated(
            T.GT,
            T.COMMA,
        ) {
            val parameter = mark()
            metadata()
            componentName()
            if (eat(T.kw("extends"))) type()
            parameter.done(E.TYPE_PARAMETER)
        }
        expect(T.GT, "'>'")
        m.done(E.TYPE_PARAMETERS)
    }

    protected inline fun within(
        inner: Context,
        parse: () -> Unit,
    ) {
        val outer = context
        context = inner
        try {
            parse()
        } finally {
            context = outer
        }
    }

    /** A keyword, or a name that is a keyword at this place. */
    protected fun word() {
        if (at(T.IDENT)) {
            softWord()
            return
        }
        advance()
    }

    /** After the annotation at [step], or null when its type arguments have no end. */
    private fun afterAnnotation(
        step: Int,
        level: Int = 0,
    ): Int? {
        val path = after(step)
        if (b.rawLookup(path) != T.IDENT) return path
        val end = afterPath(path).let { if (b.rawLookup(it) == T.LT) afterAngles(it, level + 1) else it } ?: return null
        val next = if (b.rawLookup(end) == T.DOT) after(after(end)) else end
        val hasArguments = b.rawLookup(next) == T.LPAREN && !isTrivia(next - 1)
        return closing(next)
            ?.takeIf { hasArguments }
            ?.let(::after)
            ?: next
    }

    /** After `Function<T>(A a)` at [step]. */
    private fun afterFunctionType(
        step: Int,
        level: Int,
    ): Int? {
        val next = after(step)
        val parameters = if (b.rawLookup(next) == T.LT) afterAngles(next, level + 1) else next
        return parameters
            ?.let(::closing)
            ?.let(::after)
    }

    /** After the record type `(A, B b, {C c})` at [from]. `(A)` is not one. */
    private fun afterRecord(
        from: Int,
        level: Int,
    ): Int? {
        val close = closing(from) ?: return null
        if (level > MAX_TYPE_LEVEL) return null
        var step = after(from)
        var isRecord = step == close
        while (step < close) {
            if (b.rawLookup(step) == T.LBRACE) return after(close).takeIf { closing(step)?.let(::after) == close }
            step = afterType(afterMetadata(step), level) ?: return null
            if (b.rawLookup(step) == T.IDENT) step = after(step)
            if (step == close) break
            if (b.rawLookup(step) != T.COMMA) return null
            isRecord = true
            step = after(step)
        }
        return after(close).takeIf { isRecord }
    }

    /** `A a = b`, `A a(B b)`, `this.a` or `super.a`, with its modifiers. */
    private fun formalParameter() {
        val m = mark()
        metadata()
        while (atAny(PARAMETER_KEYWORDS) || isParameterModifier()) word()
        val start = here()
        val name = afterType(start)?.takeIf { isIn(it, PARAMETER_NAMES) } ?: start
        val isFunction = b.rawLookup(name) == T.IDENT && isIn(
            after(name),
            TokenSet.create(T.LPAREN, T.LT),
        )
        if (name != start) {
            val result = mark()
            type()
            if (isFunction) result.done(E.RETURN_TYPE)
            if (!isFunction) result.drop()
        }
        val isField = !at(T.IDENT) && atAny(PARAMETER_NAMES)
        if (isField) {
            advance()
            expect(T.DOT, "'.'")
            name()
        }
        if (!isField) componentName()
        typeParameters()
        if (at(T.LPAREN)) formalParameters()
        eat(T.QUESTION)
        initializer(if (at(T.COLON)) T.COLON else T.ASSIGN)
        m.done(
            when {
                isField -> E.FIELD_FORMAL_PARAMETER
                isFunction -> E.FUNCTION_FORMAL_PARAMETER
                else -> E.SIMPLE_FORMAL_PARAMETER
            },
        )
    }

    private fun formalParametersTo(close: IElementType) {
        nested {
            commaSeparated(
                close,
                T.COMMA,
            ) {
                val inner = optionalClose()
                if (inner == null) {
                    formalParameter()
                    return@commaSeparated
                }
                advance()
                formalParametersTo(inner)
                expect(inner, "'$inner'")
            }
        }
    }

    private fun isParameterModifier(): Boolean {
        if (!atWord(PARAMETER_WORDS)) return false
        val next = after(here())
        if (isIn(next, PARAMETER_STARTS)) return true
        return b.rawLookup(next) == T.LPAREN && afterType(next)?.let { isIn(it, PARAMETER_NAMES) } == true
    }

    private fun nullable(inExpression: Boolean) {
        val next = after(here())
        if (!inExpression || b.rawLookup(next) == null || isIn(next, AFTER_NULLABLE) || isFunctionType(next)) {
            eat(T.QUESTION)
        }
    }

    /** What closes the optional parameters or the named fields that start here. */
    private fun optionalClose(): IElementType? {
        return when (b.tokenType) {
            T.LBRACE -> T.RBRACE
            T.LBRACK -> T.RBRACK
            else -> null
        }
    }

    /** A type without its `Function(…)`: the node it gives, or null for `void`. */
    private fun plainType(): IElementType? {
        if (eat(T.kw("void"))) return null
        if (at(T.LPAREN)) {
            typedNames(
                T.RPAREN,
                E.RECORD_TYPE_FIELD,
                E.RECORD_TYPE_NAMED_FIELD,
            )
            return E.RECORD_TYPE
        }
        if (!at(T.IDENT)) {
            b.error("Type expected")
            return null
        }
        path()
        if (at(T.LT)) typeArguments()
        return E.SIMPLE_TYPE
    }

    private fun typedName(item: IElementType) {
        val m = mark()
        metadata()
        if (isParameterModifier()) softWord()
        type()
        val isLabel = item == E.RECORD_TYPE_NAMED_FIELD
        if (isLabel && at(T.IDENT)) leaf(E.LABEL)
        if (!isLabel) eat(T.IDENT)
        m.done(item)
    }

    /** `(A a, B, {C c})`: each one is an [item], or [named] between braces. */
    private fun typedNames(
        close: IElementType,
        item: IElementType,
        named: IElementType,
    ) {
        nested {
            advance()
            commaSeparated(
                close,
                T.COMMA,
            ) {
                val inner = optionalClose()
                if (inner == null) {
                    typedName(item)
                    return@commaSeparated
                }
                typedNames(
                    inner,
                    if (inner == T.RBRACE) named else item,
                    named,
                )
            }
            expect(close, "'$close'")
        }
    }

    private fun typeParts(inExpression: Boolean) {
        var m = mark()
        if (!isFunctionType(here())) {
            val type = plainType()
            nullable(inExpression)
            if (type != null) m = finish(m, type)
        }
        while (isFunctionType(here())) {
            advance()
            typeParameters()
            val parameters = mark()
            typedNames(
                T.RPAREN,
                E.PARAMETER_TYPE,
                E.PARAMETER_TYPE_NAMED,
            )
            parameters.done(E.PARAMETER_TYPE_LIST)
            nullable(inExpression)
            m = finish(m, E.FUNCTION_TYPE)
        }
        m.drop()
    }

    /** What the code around allows. */
    protected data class Context(
        val cascades: Boolean = true,
        val closures: Boolean = true,
        val declares: Boolean = false, // the names of a pattern are variables
        val isAsync: Boolean = false,
    )
}

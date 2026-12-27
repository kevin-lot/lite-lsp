package me.kevinlot.lite.kotlin.parser

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.parser.KtElementTypes as E

/**
 * The types, with what is around them: annotations, modifiers and parameters.
 * A choice reads the raw tokens ahead, and never parses the same code two times. A `step` is a raw token after the current one.
 */
abstract class KtTypeParser : LiteParser(
    comments = T.COMMENTS,
    name = T.IDENT,
) {
    protected companion object {
        /** Bounds the search of the end of `<A, B>`. */
        const val MAX_TYPE_TOKENS = 200

        val CLOSERS: Map<IElementType, IElementType> = mapOf(T.RBRACE to T.LBRACE, T.RBRACK to T.LBRACK, T.RPAREN to T.LPAREN)

        /** `in` is a keyword, and `out` a name. */
        val PROJECTION_WORDS = setOf("out")
        val TYPE_ARGUMENT_TOKENS = TokenSet.create(T.AND, T.COMMA, T.DOT, T.IDENT, T.QUESTION, T.STAR, T.kw("in"))

        val AFTER_ENUM_ENTRY = TokenSet.create(T.COMMA, T.LBRACE, T.LPAREN, T.RBRACE, T.SEMI)
        val AFTER_PARAMETER_NAME = TokenSet.create(T.ASSIGN, T.COLON, T.COMMA, T.RBRACK, T.RPAREN)
        val AFTER_TYPE_PARAMETER = TokenSet.create(T.COLON, T.COMMA, T.GT)
        val PATH_STARTS = TokenSet.create(T.IDENT, T.LBRACK)
    }

    /** For each open bracket that closes, the index of its end. One pass, so that a lookahead can skip a group at no cost. */
    private var closings: Map<Int, Int> = emptyMap()

    protected var context = Context()

    /** The index of the last `.` of the receiver in `A.B.name`: it does not continue the type. */
    private var receiverDot = -1

    protected abstract fun argumentList()

    protected abstract fun expression()

    protected fun after(step: Int): Int {
        var next = step + 1
        while (isTrivia(next)) next++
        return next
    }

    /** After the annotation at [step]: `@A`, `@get:a.B<C>(d)` or `@[A B]`. */
    protected fun afterAnnotation(step: Int): Int {
        var next = after(step)
        if (b.rawLookup(next) == T.IDENT && b.rawLookup(after(next)) == T.COLON) next = after(after(next))
        if (b.rawLookup(next) == T.LBRACK) return closing(next)?.let(::after) ?: after(next)
        if (b.rawLookup(next) != T.IDENT) return next
        next = after(next)
        while (b.rawLookup(next) == T.DOT && b.rawLookup(after(next)) == T.IDENT) next = after(after(next))
        next = afterTypeArguments(next) ?: next
        if (!isAnnotationArguments(next)) return next
        return closing(next)?.let(::after) ?: next
    }

    /** After the annotations and the modifiers at [from]. A word before one of [notBefore] is a name. */
    protected fun afterModifiers(
        from: Int = here(),
        notBefore: TokenSet = TokenSet.EMPTY,
    ): Int {
        var step = from
        while (true) {
            step = when {
                b.rawLookup(step) == T.AT -> afterAnnotation(step)
                isContext(step) -> closing(after(step))?.let(::after) ?: return step
                isModifier(step, T.MODIFIER_WORDS, notBefore) -> after(step)
                else -> return step
            }
        }
    }

    /** After the type at [from], or null when there is no type. */
    protected fun afterType(from: Int): Int? {
        var step = from
        while (true) {
            while (b.rawLookup(step) == T.AT) step = afterAnnotation(step)
            if (isContext(step)) step = after(closing(after(step)) ?: return null)
            if (isSuspend(step)) step = after(step)
            val isGroup = b.rawLookup(step) == T.LPAREN
            step = when {
                isGroup -> after(closing(step) ?: return null)
                b.rawLookup(step) == T.IDENT -> after(step)
                else -> return null
            }
            if (b.rawLookup(step) == T.LT) step = afterTypeArguments(step) ?: return null
            while (b.rawLookup(step) == T.QUESTION) step = after(step)
            val isLinked = isIn(step, TokenSet.create(T.AND, T.DOT)) || (isGroup && b.rawLookup(step) == T.ARROW)
            if (!isLinked) return step
            step = after(step)
        }
    }

    /** After the `<…>` at [from], or null when it cannot be one. */
    protected fun afterTypeArguments(from: Int): Int? {
        if (b.rawLookup(from) != T.LT) return null
        var level = 0
        var groups = 0
        var previous: IElementType? = null
        var step = from
        repeat(
            MAX_TYPE_TOKENS,
        ) {
            when (b.rawLookup(step)) {
                T.ARROW -> if (previous != T.RPAREN) return null
                T.COLON -> if (groups == 0) return null
                T.GT -> level--
                T.LPAREN -> groups++
                T.LT -> level++
                T.RPAREN -> groups--
                else -> if (b.rawLookup(step) != T.AT && !isIn(step, TYPE_ARGUMENT_TOKENS)) return null
            }
            if (groups < 0) return null
            previous = b.rawLookup(step)
            step = if (b.rawLookup(step) == T.AT) afterAnnotation(step) else after(step)
            if (level == 0) return step.takeIf { groups == 0 }
        }
        return null
    }

    /** `@A(b)`, `@get:A`, or `@[A B]` */
    protected fun annotation() {
        if (!isIn(annotationName(), PATH_STARTS)) {
            advance()
            b.error("Name expected")
            return
        }
        val m = mark()
        advance()
        if (la(1) == T.COLON) {
            softWord()
            advance()
        }
        if (!at(T.LBRACK)) {
            annotationCall(m)
            return
        }
        advance()
        within(Context(newLines = false)) { repeated({ at(T.RBRACK) }) { if (at(T.IDENT)) annotationCall(mark()) } }
        expect(T.RBRACK, "']'")
        m.drop()
    }

    protected fun annotations() {
        while (at(T.AT)) annotation()
    }

    /** Whether a line break comes just before the token at [step]. */
    protected fun breaksBefore(step: Int): Boolean = generateSequence(step - 1) { it - 1 }.takeWhile(::isTrivia).any(::breaksLine)

    protected fun closing(step: Int): Int? {
        val current = b.rawTokenIndex()
        return closings[current + step]?.minus(current)
    }

    protected fun expectName() {
        expect(T.IDENT, "Name")
    }

    /** Ends the node at [m], and gives the start of a node around it. */
    protected fun finish(
        m: PsiBuilder.Marker,
        type: IElementType,
    ): PsiBuilder.Marker {
        m.done(type)
        return m.precede()
    }

    /** The step of the current token. */
    protected fun here(): Int {
        b.tokenType // skips the trivia
        return 0
    }

    /** At the parameters `context(a: A)`. */
    protected fun isContext(step: Int): Boolean = isWord(step, "context") && b.rawLookup(after(step)) == T.LPAREN

    protected fun isIn(
        step: Int,
        types: TokenSet,
    ): Boolean = b.rawLookup(step).let { it != null && it in types }

    protected fun isWord(
        step: Int,
        word: String,
    ): Boolean = b.rawLookup(step) == T.IDENT && rawText(step) == word

    protected fun matchBrackets() {
        val found = HashMap<Int, Int>()
        val open = CLOSERS
            .values
            .associateWith { ArrayDeque<Int>() }
        var index = 0
        while (true) {
            val type = b.rawLookup(index) ?: break
            open[type]?.addLast(index)
            val start = CLOSERS[type]
                ?.let(open::get)
                ?.removeLastOrNull()
            if (start != null) {
                found[start] = index
                // a bracket opened after the start does not close
                open
                    .values
                    .forEach { starts -> while (starts.isNotEmpty() && starts.last() > start) starts.removeLast() }
            }
            index++
        }
        closings = found
    }

    /** Reads the annotations and the modifiers. A word before one of [notBefore] is a name. */
    protected fun modifiers(
        notBefore: TokenSet = TokenSet.EMPTY,
        words: Set<String> = T.MODIFIER_WORDS,
    ) {
        if (!atModifier(words, notBefore)) return
        val m = mark()
        while (atModifier(words, notBefore)) {
            when {
                at(T.AT) -> annotation()
                isContext(here()) -> {
                    softWord()
                    parameterTypes()
                }
                atAny(T.KEYWORD_SET) -> advance()
                else -> softWord()
            }
        }
        m.done(E.MODIFIER_LIST)
    }

    /** `val a: B = c`, or the `a: B` of a function. */
    protected fun parameter() {
        val m = mark()
        modifiers(AFTER_PARAMETER_NAME)
        if (atAny(T.VAL_VAR)) advance()
        expectName()
        if (eat(T.COLON)) type()
        if (eat(T.ASSIGN)) expression()
        m.done(E.VALUE_PARAMETER)
    }

    protected fun parameterList() = parameterList(::parameter)

    /** The receiver of `fun A.B.name()`, before the name. */
    protected fun receiver() {
        val dot = receiverEnd() ?: return
        receiverDot = b.rawTokenIndex() + dot
        type()
        receiverDot = -1
        expect(T.DOT, "'.'")
    }

    /** Reads the current name as the keyword it is at this place. */
    protected fun softWord() = soft(T.SOFT_KEYWORDS[b.tokenText])

    protected fun type() = nested { typeReference() }

    /** `<A, in B, *>` */
    protected fun typeArguments() {
        val m = mark()
        advance()
        within(Context(newLines = false)) { commaSeparated(T.GT, T.COMMA) { projection() } }
        expect(T.GT, "'>'")
        m.done(E.TYPE_ARGUMENT_LIST)
    }

    /** `where T : A, T : B` */
    protected fun typeConstraints() {
        if (!atWord("where")) return
        val m = mark()
        softWord()
        do {
            annotations()
            if (at(T.IDENT)) leaf(E.REFERENCE_EXPRESSION)
            expect(T.COLON, "':'")
            type()
        } while (eat(T.COMMA))
        m.done(E.TYPE)
    }

    protected fun typeParameters() {
        if (!at(T.LT)) return
        val m = mark()
        advance()
        within(Context(newLines = false)) { commaSeparated(T.GT, T.COMMA) { typeParameter() } }
        expect(T.GT, "'>'")
        m.done(E.TYPE_PARAMETER_LIST)
    }

    protected inline fun within(
        inner: Context,
        parse: () -> Unit,
    ) {
        val outer = context
        context = inner
        parse()
        context = outer
    }

    /** From the `@` or the name at [m]. */
    private fun annotationCall(m: PsiBuilder.Marker) {
        val callee = mark()
        val reference = mark()
        userType()
        reference.done(E.TYPE_REFERENCE)
        callee.done(E.CONSTRUCTOR_CALLEE)
        if (isAnnotationArguments(here())) argumentList()
        m.done(E.ANNOTATION_ENTRY)
    }

    /** The step of what follows the `@` and its target. */
    private fun annotationName(): Int {
        val next = after(here())
        return if (b.rawLookup(next) == T.IDENT && b.rawLookup(after(next)) == T.COLON) after(after(next)) else next
    }

    private fun atModifier(
        words: Set<String>,
        notBefore: TokenSet,
    ): Boolean = at(T.AT) || isContext(here()) || isModifier(here(), words, notBefore)

    /** `(A, b: B) -> C`, from the receiver or the parentheses at [m]. */
    private fun functionType(m: PsiBuilder.Marker) {
        parameterTypes()
        expect(T.ARROW, "'->'")
        type()
        m.done(E.FUNCTION_TYPE)
    }

    /** The `(` after an annotation, not the start of a property `(val a) = b` or of a type `@A (B) -> C`. */
    private fun isAnnotationArguments(step: Int): Boolean {
        if (b.rawLookup(step) != T.LPAREN || isIn(after(step), T.VAL_VAR)) return false
        // without its `)`, many nested annotations take a quadratic time
        val close = closing(step) ?: return false
        return !isTrivia(step - 1) || b.rawLookup(after(close)) != T.ARROW
    }

    private fun isModifier(
        step: Int,
        words: Set<String>,
        notBefore: TokenSet,
    ): Boolean {
        val next = after(step)
        return when (b.rawLookup(step)) {
            T.IDENT -> rawText(step) in words && b.rawLookup(next) != null && !isIn(next, notBefore)
            T.kw("fun") -> b.rawLookup(next) == T.kw("interface")
            else -> false
        }
    }

    /** At `suspend () -> A` or `suspend A.() -> B`. */
    private fun isSuspend(step: Int): Boolean {
        return isWord(step, "suspend") && isIn(after(step), TokenSet.create(T.AT, T.IDENT, T.LPAREN))
    }

    private inline fun parameterList(item: () -> Unit) {
        val m = mark()
        if (!expect(T.LPAREN, "'('")) {
            m.drop()
            return
        }
        within(Context(newLines = false)) { commaSeparated(T.RPAREN, T.COMMA) { item() } }
        expect(T.RPAREN, "')'")
        m.done(E.VALUE_PARAMETER_LIST)
    }

    /** The parameters of a function type: their name is optional. */
    private fun parameterTypes() {
        parameterList {
            val name = afterModifiers(notBefore = AFTER_PARAMETER_NAME)
            if (b.rawLookup(name) == T.IDENT && b.rawLookup(after(name)) == T.COLON) {
                parameter()
                return@parameterList
            }
            val m = mark()
            type()
            m.done(E.VALUE_PARAMETER)
        }
    }

    private fun projection() {
        val m = mark()
        val hasVariance = at(T.kw("in")) || isModifier(here(), PROJECTION_WORDS, AFTER_TYPE_PARAMETER)
        if (hasVariance) {
            val variance = mark()
            if (!eat(T.kw("in"))) softWord()
            variance.done(E.MODIFIER_LIST)
        }
        if (!eat(T.STAR)) type()
        m.done(E.TYPE_PROJECTION)
    }

    /** The step of the last `.` before the name of a declaration, or null without a receiver. */
    private fun receiverEnd(): Int? {
        var dot: Int? = null
        var step = here()
        while (b.rawLookup(step) == T.AT) step = afterAnnotation(step)
        while (true) {
            val isGroup = b.rawLookup(step) == T.LPAREN
            step = when {
                isGroup && dot == null -> after(closing(step) ?: return null)
                b.rawLookup(step) == T.IDENT -> after(step)
                else -> return dot
            }
            if (b.rawLookup(step) == T.LT) step = afterTypeArguments(step) ?: return dot
            while (b.rawLookup(step) == T.QUESTION) step = after(step)
            if (b.rawLookup(step) != T.DOT) return dot
            dot = step
            step = after(step)
        }
    }

    /** `A.B<C>`, `(A)`, `(A) -> B`, `A.(B) -> C` or `dynamic`, with its `?`. */
    private fun typeElement() {
        val start = mark()
        var m = mark()
        when {
            atWord("dynamic") && !isIn(after(here()), TokenSet.create(T.DOT, T.LT)) -> {
                val dynamic = mark()
                softWord()
                dynamic.done(E.DYNAMIC_TYPE)
            }
            at(T.IDENT) -> userType()
            !at(T.LPAREN) -> {
                b.error("Type expected")
                m.drop()
                start.drop()
                return
            }
            closing(here())?.let { b.rawLookup(after(it)) } == T.ARROW -> {
                m.drop()
                functionType(start)
                return
            }
            else -> {
                advance()
                within(Context(newLines = false)) { typeLinks() }
                expect(T.RPAREN, "')'")
            }
        }
        while (at(T.QUESTION) && b.rawLookup(1) != T.COLON) {
            advance()
            m = finish(m, E.NULLABLE_TYPE)
        }
        if (!at(T.DOT) || la(1) != T.LPAREN || b.rawTokenIndex() == receiverDot) {
            m.drop()
            start.drop()
            return
        }
        m.done(E.TYPE_REFERENCE)
        val receiver = m.precede()
        receiver.done(E.TYPE)
        advance()
        functionType(start)
    }

    /** A type, or an intersection `A & B`. */
    private fun typeLinks() = nested {
        modifiers(words = setOf("suspend"))
        val m = mark()
        typeElement()
        if (!at(T.AND)) {
            m.drop()
            return
        }
        m.done(E.TYPE_REFERENCE)
        val intersection = m.precede()
        while (eat(T.AND)) type()
        intersection.done(E.TYPE)
    }

    private fun typeParameter() {
        val m = mark()
        modifiers(AFTER_TYPE_PARAMETER)
        if (at(T.kw("in"))) {
            val variance = mark()
            advance()
            variance.done(E.MODIFIER_LIST)
        }
        expectName()
        if (eat(T.COLON)) type()
        m.done(E.TYPE_PARAMETER)
    }

    private fun typeReference() {
        val m = mark()
        typeLinks()
        m.done(E.TYPE_REFERENCE)
    }

    private fun userType() {
        var m = mark()
        while (true) {
            if (!at(T.IDENT)) {
                b.error("Name expected")
                break
            }
            leaf(E.REFERENCE_EXPRESSION)
            if (at(T.LT)) typeArguments()
            if (!at(T.DOT) || la(1) == T.LPAREN || b.rawTokenIndex() == receiverDot) break
            m = finish(m, E.USER_TYPE)
            advance()
        }
        m.done(E.USER_TYPE)
    }

    /** Where the code is. [newLines]: a line break ends a statement. [lambdas]: `a { }` is a call, not the body of a class after `by a`. */
    protected data class Context(
        val lambdas: Boolean = true,
        val newLines: Boolean = true,
    )
}

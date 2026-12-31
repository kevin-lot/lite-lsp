package me.kevinlot.lite.python.parser

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.python.lexer.PyTokens as T
import me.kevinlot.lite.python.parser.PyElementTypes as E

/**
 * The expressions and the assignment targets. A function that can find no expression returns false and reads nothing.
 */
abstract class PyExpressionParser : LiteParser(
    comments = T.TRIVIA,
    lineJoin = T.LINE_JOIN,
    maxDepth = 400, // two levels for each bracket, and Python accepts 200 brackets: more can overflow the stack
    name = T.IDENTIFIER,
    softKeyword = T.SOFT_KEYWORD,
) {
    protected companion object {
        const val COMPARISON = 4
        const val DISJUNCTION = 1
        const val NEGATION = 3
        const val POWER = 12
        const val SUM = 9

        /** Unary operators bind less than `**` on their right, and more than all the other operators. */
        const val UNARY = 11

        val PRECEDENCE: Map<IElementType, Int> = buildMap {
            put(T.kw("or"), DISJUNCTION)
            put(T.kw("and"), 2)
            listOf("in", "is", "not").forEach { put(T.kw(it), COMPARISON) }
            listOf("!=", "<", "<=", "<>", "==", ">", ">=").forEach { put(T.op(it), COMPARISON) }
            put(T.op("|"), 5)
            put(T.op("^"), 6)
            put(T.op("&"), 7)
            listOf("<<", ">>").forEach { put(T.op(it), 8) }
            listOf("+", "-").forEach { put(T.op(it), SUM) }
            listOf("*", "/", "//", "%", "@").forEach { put(T.op(it), 10) }
            put(T.DOUBLE_STAR, POWER)
        }

        val CONSTANTS = TokenSet.create(
            T.NUMBER,
            T.kw("None"),
            T.kw("True"),
            T.kw("False"),
            T.kw("__debug__"),
        )
        val SIGNS = T.operators("+", "-", "~")
        val STARS = TokenSet.create(T.STAR, T.DOUBLE_STAR)
        val STRING_STARTS = TokenSet.create(T.STRING, T.DOCSTRING, T.FSTRING_BEGIN)
        val TRAILERS = TokenSet.create(T.DOT, T.LPAR, T.LBRACKET)
    }

    /** The open brackets around the current token: a line break ends the statement only outside them. */
    private var openBrackets = 0

    /** The first token of the statement is on a new line, and does not end it. */
    private var statementStart = 0

    /** A token on the next line is not a part of this statement. */
    @IgnorableReturnValue
    final override fun eat(type: IElementType): Boolean {
        return (type == T.SEMICOLON || !ended()) && super.eat(type)
    }

    /** `: T` or `-> T`. */
    protected fun annotation() {
        val m = mark()
        advance()
        required { item() }
        m.done(E.ANNOTATION)
    }

    /** `(a, *b, c=1, **d)`, also the bases of a class. */
    protected fun argumentList() {
        val m = mark()
        bracketed(T.RPAR) { argument() }
        m.done(E.ARGUMENT_LIST)
    }

    /** Operators of [precedence] or more, left to right. */
    protected fun binary(precedence: Int): Boolean {
        var m = mark()
        if (!operand(precedence)) {
            m.drop()
            return false
        }
        while (!ended()) {
            val found = PRECEDENCE[b.tokenType]?.takeIf { it >= precedence } ?: break
            if (at(T.kw("not")) && la(1) != T.kw("in")) break
            val negated = at(T.kw("not")) || (at(T.kw("is")) && la(1) == T.kw("not"))
            advance()
            if (negated) advance()
            // `2 ** -1 ** 2` is `2 ** (-(1 ** 2))`
            required { nestedBinary(if (found == POWER) UNARY else found + 1) }
            m = finish(m, E.BINARY_EXPRESSION)
        }
        m.drop()
        return true
    }

    /** An opening bracket, items with commas, and [close]. */
    @IgnorableReturnValue
    protected inline fun bracketed(
        close: IElementType,
        item: () -> Boolean,
    ): Boolean {
        return inBrackets(close) { items(close, item) }
    }

    protected fun closeBracket(outside: Int) {
        openBrackets = outside
    }

    protected fun closed(close: IElementType) {
        if (!eat(close)) b.error("'$close' expected")
    }

    @IgnorableReturnValue
    protected fun dottedName(): Boolean {
        var m = mark()
        if (!eat(T.IDENTIFIER)) {
            m.drop()
            return false
        }
        m = finish(m, E.REFERENCE_EXPRESSION)
        while (at(T.DOT) && !ended()) {
            advance()
            identifier()
            m = finish(m, E.REFERENCE_EXPRESSION)
        }
        m.drop()
        return true
    }

    /** The end of the statement. A keyword that starts a statement on a new line also ends an open bracket. */
    protected fun ended(): Boolean {
        if (b.eof()) return true
        if (openBrackets == 0 && at(T.SEMICOLON)) return true
        return (openBrackets == 0 || atAny(T.STATEMENT_KEYWORDS)) && b.currentOffset != statementStart && onNewLine()
    }

    /** `a`, `*a`, `a, b` (a tuple without brackets), `yield a`. */
    @IgnorableReturnValue
    protected fun expressionList(): Boolean {
        return if (at(T.kw("yield"))) yieldExpression() else tuple { item() }
    }

    protected fun identifier() {
        if (!eat(T.IDENTIFIER)) b.error("Identifier expected")
    }

    /** Reads the opening bracket, [content], and [close]. False when something else is before [close]. */
    @IgnorableReturnValue
    protected inline fun inBrackets(
        close: IElementType,
        content: () -> Unit,
    ): Boolean {
        advance()
        val outside = openBracket()
        content()
        val isComplete = at(close)
        if (!isComplete) skipTo(close)
        closed(close)
        closeBracket(outside)
        return isComplete
    }

    /** `*a`, `**a` or [test]. */
    protected fun item(): Boolean {
        if (!atAny(STARS)) return test()
        starred { required { binary(COMPARISON + 1) } }
        return true
    }

    /** Items with commas up to [close]. */
    protected inline fun items(
        close: IElementType,
        item: () -> Boolean,
    ) {
        while (!at(close) && !ended()) {
            required(item)
            if (!eat(T.COMMA)) break
        }
    }

    protected fun openBracket(): Int {
        return openBrackets++
    }

    protected fun parameterList(
        close: IElementType,
        annotated: Boolean,
    ) {
        while (!at(close) && !ended()) {
            parameter(annotated)
            if (!eat(T.COMMA)) break
        }
    }

    protected inline fun required(expression: () -> Boolean) {
        if (ended() || !expression()) b.error("Expression expected")
    }

    /** What cannot be read, up to [close] or the end of the statement, is one error. */
    protected fun skipTo(close: IElementType? = null) {
        if (ended()) return
        val m = mark()
        val outside = openBrackets
        while (!ended() && (openBrackets > outside || b.tokenType != close)) {
            if (atAny(T.OPENERS)) openBrackets++
            if (atAny(T.CLOSERS) && openBrackets > outside) openBrackets--
            advance()
        }
        openBrackets = outside
        m.error("Unexpected text")
    }

    protected inline fun starred(content: () -> Unit) {
        val m = mark()
        advance()
        content()
        m.done(E.STAR_EXPRESSION)
    }

    protected fun startStatement() {
        b.tokenType // skips the trivia
        statementStart = b.currentOffset
    }

    protected fun strings(): Boolean {
        if (!atAny(STRING_STARTS)) return false
        val m = mark()
        do {
            when {
                at(T.FSTRING_BEGIN) -> fstring()
                else -> advance()
            }
        } while (atAny(STRING_STARTS) && !ended())
        m.done(E.STRING_LITERAL_EXPRESSION)
        return true
    }

    /** One target of an assignment, a `for`, a `with` or an `as`. Its last name is a declaration. */
    protected fun target(): Boolean {
        if (!at(T.STAR)) return postfix(true)
        starred { required { postfix(true) } }
        return true
    }

    protected fun targets(): Boolean {
        return tuple { target() }
    }

    /** An expression without commas: `lambda`, `a := b`, `a if b else c`. */
    @IgnorableReturnValue
    protected fun test(): Boolean {
        nested {
            val m = mark()
            if (!disjunction()) {
                m.drop()
                return false
            }
            if (ended() || !at(T.kw("if"))) {
                m.drop()
                return true
            }
            advance()
            required { disjunction() }
            when {
                eat(T.kw("else")) -> required { test() }
                else -> b.error("'else' expected")
            }
            m.done(E.CONDITIONAL_EXPRESSION)
        }
        return true
    }

    /** Items with commas and no bracket: with one comma at least, they are a tuple. */
    protected inline fun tuple(item: () -> Boolean): Boolean {
        val m = mark()
        if (!item()) {
            m.drop()
            return false
        }
        if (ended() || !at(T.COMMA)) {
            m.drop()
            return true
        }
        while (eat(T.COMMA)) {
            if (ended() || !item()) break
        }
        m.done(E.TUPLE_EXPRESSION)
        return true
    }

    private fun argument(): Boolean {
        val m = mark()
        if (at(T.IDENTIFIER) && la(1) == T.EQ) {
            advance()
            advance()
            required { test() }
            m.done(E.KEYWORD_ARGUMENT)
            return true
        }
        val found = if (atAny(STARS)) starredArgument() else item()
        if (!found || !atComprehension()) {
            m.drop()
            return found
        }
        comprehension()
        m.done(E.GENERATOR_EXPRESSION)
        return true
    }

    private fun atComprehension(): Boolean {
        return at(T.kw("for")) || (at(T.kw("async")) && la(1) == T.kw("for"))
    }

    /** `{}`, `{a: 1, **b}`, `{a, b}`, `{a: b for …}`, `{a for …}`. */
    private fun braces() {
        val m = mark()
        var isDict = la(1) == T.RBRACE || la(1) == T.DOUBLE_STAR
        var isComprehension = false
        bracketed(
            T.RBRACE,
        ) {
            val entry = mark()
            val found = item()
            when {
                found && eat(T.COLON) -> {
                    isDict = true
                    required { item() }
                    entry.done(E.KEY_VALUE)
                }
                else -> entry.drop()
            }
            if (atComprehension()) {
                isComprehension = true
                comprehension()
            }
            found
        }
        m.done(
            when {
                isDict && isComprehension -> E.DICT_COMP_EXPRESSION
                isDict -> E.DICT_LITERAL_EXPRESSION
                isComprehension -> E.SET_COMP_EXPRESSION
                else -> E.SET_LITERAL_EXPRESSION
            },
        )
    }

    /** `for x in xs if a for y in ys` */
    private fun comprehension() {
        while (atComprehension() && !ended()) {
            eat(T.kw("async"))
            advance()
            required { targets() }
            expect(T.kw("in"), "'in'")
            required { disjunction() }
            while (eat(T.kw("if"))) required { disjunction() }
        }
    }

    /** An expression without `if … else`, as in the condition of a comprehension. */
    private fun disjunction(): Boolean {
        if (at(T.kw("lambda"))) return lambda()
        if (!at(T.IDENTIFIER) || la(1) != T.op(":=")) return binary(DISJUNCTION)
        val m = mark()
        leaf(E.TARGET_EXPRESSION)
        advance()
        required { test() }
        m.done(E.ASSIGNMENT_EXPRESSION)
        return true
    }

    private fun fstring() {
        val m = mark()
        advance()
        fstringContent()
        expect(T.FSTRING_END, "End of the string")
        m.done(E.FSTRING)
    }

    private fun fstringContent() {
        while (at(T.FSTRING_TEXT) || at(T.FSTRING_LBRACE)) {
            if (!eat(T.FSTRING_TEXT)) fstringFragment()
        }
    }

    /** `{value}`, `{value=}`, `{value!r}`, `{value:format}` */
    private fun fstringFragment() {
        val m = mark()
        nested {
            inBrackets(
                T.FSTRING_RBRACE,
            ) {
                required { expressionList() }
                eat(T.EQ)
                eat(T.FSTRING_CONVERSION)
                if (eat(T.FSTRING_FORMAT)) fstringContent()
            }
        }
        m.done(E.FSTRING_FRAGMENT)
    }

    /** `a`, `a:b`, `::c`, `*a` */
    private fun indexItem(): Boolean {
        val m = mark()
        val found = item()
        if (!at(T.COLON)) {
            m.drop()
            return found
        }
        while (eat(T.COLON)) test()
        m.done(E.SLICE)
        return true
    }

    private fun lambda(): Boolean {
        val m = mark()
        advance()
        val list = mark()
        parameterList(T.COLON, annotated = false)
        list.done(E.PARAMETER_LIST)
        expect(T.COLON, "':'")
        required { test() }
        m.done(E.LAMBDA_EXPRESSION)
        return true
    }

    private fun list(isTarget: Boolean) {
        val m = mark()
        var type = E.LIST_LITERAL_EXPRESSION
        bracketed(
            T.RBRACKET,
        ) {
            val found = if (isTarget) target() else item()
            if (atComprehension()) {
                comprehension()
                type = E.LIST_COMP_EXPRESSION
            }
            found
        }
        m.done(type)
    }

    private fun name(isTarget: Boolean) {
        val m = mark()
        advance()
        m.done(nameType(isTarget))
    }

    private fun nameType(isTarget: Boolean): IElementType {
        val isLast = ended() || !atAny(TRAILERS)
        return if (isTarget && isLast) E.TARGET_EXPRESSION else E.REFERENCE_EXPRESSION
    }

    private fun nestedBinary(precedence: Int): Boolean {
        nested { return binary(precedence) }
        return true
    }

    private fun operand(precedence: Int): Boolean {
        val isNot = at(T.kw("not"))
        if (!isNot && !atAny(SIGNS)) return power()
        val m = mark()
        advance()
        required { nestedBinary(if (isNot) NEGATION else maxOf(precedence, POWER)) }
        m.done(E.PREFIX_EXPRESSION)
        return true
    }

    private fun parameter(annotated: Boolean) {
        if ((at(T.STAR) && la(1) != T.IDENTIFIER) || at(T.op("/"))) return advance()
        val m = mark()
        if (atAny(STARS)) advance()
        if (!eat(T.IDENTIFIER)) {
            m.drop()
            b.error("Parameter expected")
            return
        }
        if (annotated && at(T.COLON)) annotation()
        if (eat(T.EQ)) required { test() }
        m.done(E.NAMED_PARAMETER)
    }

    /** `()`, `(a)`, `(a, b)`, `(yield a)`, `(a for a in b)` */
    private fun parentheses(isTarget: Boolean) {
        val m = mark()
        var type = if (la(1) == T.RPAR) E.TUPLE_EXPRESSION else E.PARENTHESIZED_EXPRESSION
        inBrackets(
            T.RPAR,
        ) {
            if (type == E.PARENTHESIZED_EXPRESSION) {
                required { if (isTarget) targets() else expressionList() }
                if (atComprehension()) {
                    comprehension()
                    type = E.GENERATOR_EXPRESSION
                }
            }
        }
        m.done(type)
    }

    /** A value and what follows it: `a.b(c)[d]`. */
    private fun postfix(isTarget: Boolean): Boolean {
        val hasBracket = atAny(T.OPENERS)
        var m = mark()
        if (!primary(isTarget)) {
            m.drop()
            return false
        }
        if (isTarget && hasBracket && !ended() && atAny(TRAILERS)) {
            // `(a or b).c = 1` declares only `c`: read the brackets again as a value
            rollback(m)
            m = mark()
            primary(false)
        }
        var declares = isTarget
        while (!ended() && atAny(TRAILERS)) {
            when (b.tokenType) {
                T.DOT -> {
                    advance()
                    identifier()
                    m = finish(m, nameType(declares))
                }
                T.LPAR -> {
                    nested { argumentList() }
                    m = finish(m, E.CALL_EXPRESSION)
                }
                else -> {
                    nested { subscript() }
                    m = finish(m, E.SUBSCRIPTION_EXPRESSION)
                    declares = false // `a[0].b = 1` changes an element, whose class is not known
                }
            }
        }
        m.drop()
        return true
    }

    private fun power(): Boolean {
        if (!at(T.kw("await"))) return postfix(false)
        val m = mark()
        advance()
        required {
            nested { return@required power() }
            true
        }
        m.done(E.PREFIX_EXPRESSION)
        return true
    }

    @IgnorableReturnValue
    private fun primary(isTarget: Boolean): Boolean {
        when {
            at(T.IDENTIFIER) -> name(isTarget)
            atAny(CONSTANTS) -> leaf(E.LITERAL)
            at(T.LPAR) -> nested { parentheses(isTarget) }
            at(T.LBRACKET) -> nested { list(isTarget) }
            at(T.LBRACE) -> nested { braces() }
            at(T.DOT) && la(1) == T.DOT && la(2) == T.DOT -> {
                val m = mark()
                repeat(3) { advance() }
                m.done(E.LITERAL)
            }
            else -> return strings()
        }
        return true
    }

    /** `*a or b`: in a call, the star applies to a full expression. */
    private fun starredArgument(): Boolean {
        starred { required { test() } }
        return true
    }

    private fun subscript() {
        inBrackets(
            T.RBRACKET,
        ) { required { tuple { indexItem() } } }
    }

    /** `yield`, `yield a, b`, `yield from a` */
    private fun yieldExpression(): Boolean {
        val m = mark()
        advance()
        when {
            ended() -> {}
            eat(T.kw("from")) -> required { test() }
            else -> expressionList()
        }
        m.done(E.YIELD_EXPRESSION)
        return true
    }
}

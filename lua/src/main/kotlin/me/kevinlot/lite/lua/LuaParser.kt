package me.kevinlot.lite.lua

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.lua.LuaElementTypes as E
import me.kevinlot.lite.lua.LuaTokens as T

/** Lua parser, after the reference manual. A function that can find no expression returns false and reads nothing. */
class LuaParser : LiteParser(
    comments = T.COMMENTS,
) {
    private companion object {
        /** A unary operator binds less than `^` on its right, and more than all the other operators. */
        const val UNARY = 11

        val PRECEDENCE: Map<IElementType, Int> = buildMap {
            put(T.kw("or"), 1)
            put(T.kw("and"), 2)
            listOf("<", "<=", "==", ">", ">=", "~=").forEach { put(T.op(it), 3) }
            put(T.op("|"), 4)
            put(T.op("~"), 5)
            put(T.op("&"), 6)
            listOf("<<", ">>").forEach { put(T.op(it), 7) }
            put(T.op(".."), 8)
            listOf("+", "-").forEach { put(T.op(it), 9) }
            listOf("%", "*", "/", "//").forEach { put(T.op(it), 10) }
            put(T.op("^"), 12)
        }

        val ASSIGNABLE = TokenSet.create(E.INDEX_EXPRESSION, E.NAME_EXPRESSION)
        val BLOCK_ENDS = TokenSet.create(
            T.kw("else"),
            T.kw("elseif"),
            T.kw("end"),
            T.kw("until"),
        )
        val LITERALS = TokenSet.create(
            T.ELLIPSIS,
            T.NUMBER,
            T.STRING,
            T.kw("false"),
            T.kw("nil"),
            T.kw("true"),
        )
        val NAME_LINKS = TokenSet.create(T.COLON, T.DOT)
        val UNARY_OPERATORS = TokenSet.create(
            T.kw("not"),
            T.op("#"),
            T.op("-"),
            T.op("~"),
        )
    }

    override fun file() {
        repeated({ false }) { statement() }
    }

    /** `(a, b)`, or the table or the string of `f{…}` and `f"…"`. */
    private fun arguments() {
        val m = mark()
        when {
            at(T.LCURLY) -> table()
            at(T.STRING) -> leaf(E.LITERAL)
            else -> {
                advance()
                if (!at(T.RPAREN)) expressions()
                expect(T.RPAREN, "')'")
            }
        }
        m.done(E.ARGUMENTS)
    }

    /**
     * Operators of [precedence] or more. All go left to right, also `..` and `^`: navigation does not read their order,
     * and a long chain of `..` needs no recursion.
     */
    private fun binary(precedence: Int): Boolean {
        var m = mark()
        if (!operand()) {
            m.drop()
            return false
        }
        while (true) {
            val found = PRECEDENCE[b.tokenType]?.takeIf { it >= precedence } ?: break
            advance()
            required(binary(found + 1))
            m = finish(m, E.BINARY_EXPRESSION)
        }
        m.drop()
        return true
    }

    private fun block() {
        val m = mark()
        nestedContent { repeated({ atAny(BLOCK_ENDS) }) { statement() } }
        m.done(E.BLOCK)
    }

    private fun blockAndEnd() {
        block()
        expect(T.kw("end"), "'end'")
    }

    private fun expression(precedence: Int = 1): Boolean {
        var found = false
        nestedContent { found = binary(precedence) }
        return found
    }

    private fun expressionList() {
        val m = mark()
        expressions()
        m.done(E.EXPRESSION_LIST)
    }

    private fun expressions() {
        do required(expression()) while (eat(T.COMMA))
    }

    /** `[a] = b`, `a = b` or `b`. */
    private fun field(): Boolean {
        val m = mark()
        when {
            at(T.LBRACK) -> {
                index()
                expect(T.ASSIGN, "'='")
                required(expression())
            }
            at(T.ID) && la(1) == T.ASSIGN -> {
                advance()
                advance()
                required(expression())
            }
            !expression() -> {
                m.drop()
                return false
            }
        }
        m.done(E.TABLE_FIELD)
        return true
    }

    private fun forStatement(): IElementType {
        do name(E.PARAMETER) while (eat(T.COMMA))
        if (!eat(T.kw("in"))) expect(T.ASSIGN, "'=' or 'in'")
        expressionList()
        expect(T.kw("do"), "'do'")
        blockAndEnd()
        return E.FOR_STATEMENT
    }

    /** `(a, ...) … end`. Without its parenthesis, the function does not take the next statements. */
    private fun functionBody() {
        if (!at(T.LPAREN)) {
            b.error("'(' expected")
            return
        }
        val m = mark()
        advance()
        commaSeparated(
            T.RPAREN,
            T.COMMA,
        ) { if (!eat(T.ELLIPSIS)) name(E.PARAMETER) }
        expect(T.RPAREN, "')'")
        blockAndEnd()
        m.done(E.FUNCTION_BODY)
    }

    private fun functionStatement(): IElementType {
        val type = when {
            !at(T.ID) -> E.STATEMENT
            la(1).let { it != null && it in NAME_LINKS } -> E.METHOD
            else -> E.FUNCTION
        }
        when (type) {
            E.METHOD -> methodName()
            else -> expect(T.ID, "Name")
        }
        functionBody()
        return type
    }

    private fun ifStatement() {
        do {
            required(expression())
            expect(T.kw("then"), "'then'")
            block()
        } while (eat(T.kw("elseif")))
        if (eat(T.kw("else"))) block()
        expect(T.kw("end"), "'end'")
    }

    /** `[a]` */
    private fun index() {
        advance()
        required(expression())
        expect(T.RBRACK, "']'")
    }

    private fun localStatement(): IElementType {
        if (eat(T.kw("function"))) {
            expect(T.ID, "Name")
            functionBody()
            return E.LOCAL_FUNCTION
        }
        val names = mark()
        do {
            name(E.LOCAL_NAME)
            if (eat(T.op("<"))) { // `<const>`
                expect(T.ID, "Attribute")
                expect(T.op(">"), "'>'")
            }
        } while (eat(T.COMMA))
        names.done(E.NAME_LIST)
        if (eat(T.ASSIGN)) expressionList()
        return E.LOCAL_STATEMENT
    }

    /** `a.b.c:d`: the last link is the name of the function. */
    private fun methodName() {
        var m = mark()
        advance()
        m = finish(m, E.NAME_EXPRESSION)
        while (atAny(NAME_LINKS)) {
            advance()
            expect(T.ID, "Name")
            m = finish(
                m,
                if (atAny(NAME_LINKS)) E.INDEX_EXPRESSION else E.METHOD_NAME,
            )
        }
        m.drop()
    }

    private fun name(type: IElementType) {
        if (at(T.ID)) {
            leaf(type)
            return
        }
        b.error("Name expected")
    }

    private fun operand(): Boolean {
        val m = mark()
        when {
            atAny(UNARY_OPERATORS) -> {
                advance()
                required(expression(UNARY))
                m.done(E.UNARY_EXPRESSION)
            }
            // with a name on its line, it is the next statement
            at(T.kw("function")) && (la(1) != T.ID || lineEndsAfter(0)) -> {
                advance()
                functionBody()
                m.done(E.CLOSURE_EXPRESSION)
            }
            atAny(LITERALS) -> {
                advance()
                m.done(E.LITERAL)
            }
            else -> {
                m.drop()
                if (!at(T.LCURLY)) return suffixed()
                table()
            }
        }
        return true
    }

    /** `a = b`, `a, b.c = d, e` or a call. Another expression is accepted: an example in a document can be one. */
    private fun otherStatement(): IElementType? {
        val targets = mark()
        if (!expression()) {
            targets.drop()
            return null
        }
        val isAssignable = b
            .latestDoneMarker
            ?.tokenType
            .let { it != null && it in ASSIGNABLE }
        if (!isAssignable || !(at(T.COMMA) || at(T.ASSIGN))) {
            targets.drop()
            return E.STATEMENT
        }
        while (eat(T.COMMA)) required(expression())
        targets.done(E.TARGET_LIST)
        if (expect(T.ASSIGN, "'='")) expressionList()
        return E.ASSIGNMENT
    }

    /** A statement that navigation does not read, or an expression. */
    private fun plainStatement(): IElementType? {
        when {
            eat(T.kw("if")) -> ifStatement()
            eat(T.kw("while")) -> {
                required(expression())
                expect(T.kw("do"), "'do'")
                blockAndEnd()
            }
            eat(T.kw("do")) -> blockAndEnd()
            eat(T.kw("break")) || at(T.SEMI) -> {}
            else -> return otherStatement()
        }
        return E.STATEMENT
    }

    private fun required(found: Boolean) {
        if (!found) b.error("Expression expected")
    }

    /** The values of a `return`, if any. */
    private fun returned() {
        val m = mark()
        if (!expression()) {
            m.drop()
            return
        }
        while (eat(T.COMMA)) required(expression())
        m.done(E.EXPRESSION_LIST)
    }

    private fun statement() {
        val m = mark()
        val type = when {
            eat(T.kw("local")) -> localStatement()
            eat(T.kw("function")) -> functionStatement()
            eat(T.kw("for")) -> forStatement()
            eat(T.kw("return")) -> {
                returned()
                E.RETURN_STATEMENT
            }
            eat(T.kw("goto")) -> {
                expect(T.ID, "Label")
                E.GOTO_STATEMENT
            }
            eat(T.DOUBLE_COLON) -> {
                expect(T.ID, "Label")
                expect(T.DOUBLE_COLON, "'::'")
                E.LABEL_STATEMENT
            }
            eat(T.kw("repeat")) -> {
                block()
                expect(T.kw("until"), "'until'")
                required(expression())
                E.REPEAT_STATEMENT
            }
            else -> plainStatement()
        }
        if (type == null) {
            m.drop()
            return
        }
        eat(T.SEMI)
        m.done(type)
    }

    /** A name or `(…)`, then its fields and calls: `a.b[c]:d(e)`. */
    private fun suffixed(): Boolean {
        var m = mark()
        when {
            eat(T.ID) -> m = finish(m, E.NAME_EXPRESSION)
            eat(T.LPAREN) -> {
                required(expression())
                expect(T.RPAREN, "')'")
                m = finish(m, E.PARENTHESIZED_EXPRESSION)
            }
            else -> {
                m.drop()
                return false
            }
        }
        while (true) {
            when {
                atAny(NAME_LINKS) -> {
                    advance()
                    expect(T.ID, "Name")
                    m = finish(m, E.INDEX_EXPRESSION)
                }
                at(T.LBRACK) -> {
                    index()
                    m = finish(m, E.INDEX_EXPRESSION)
                }
                at(T.LPAREN) || at(T.LCURLY) || at(T.STRING) -> {
                    arguments()
                    m = finish(m, E.CALL_EXPRESSION)
                }
                else -> {
                    m.drop()
                    return true
                }
            }
        }
    }

    private fun table() {
        val m = mark()
        advance()
        while (!at(T.RCURLY) && field()) {
            if (!eat(T.COMMA) && !eat(T.SEMI) && !at(T.RCURLY)) b.error("',' expected")
        }
        expect(T.RCURLY, "'}'")
        m.done(E.TABLE)
    }
}

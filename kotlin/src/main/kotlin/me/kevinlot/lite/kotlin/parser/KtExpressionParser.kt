package me.kevinlot.lite.kotlin.parser

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.parser.KtElementTypes as E

/** The expressions, and the statements that are also expressions in Kotlin: `if`, `when`, `try`, `for`, `return`… */
abstract class KtExpressionParser : KtTypeParser() {
    private companion object {
        const val ASSIGNMENT = 11

        /** The precedence of the operators: a smaller number binds more. */
        const val CAST = 0

        const val CHECK = 6
        const val ELVIS = 5
        const val INFIX = 4

        val PRECEDENCE: Map<IElementType, Int> = buildMap {
            listOf("as", "as?").forEach { put(T.kw(it), CAST) }
            listOf("%", "*", "/").forEach { put(T.op(it), 1) }
            listOf("+", "-").forEach { put(T.op(it), 2) }
            listOf("..", "..<").forEach { put(T.op(it), 3) }
            put(T.IDENT, INFIX)
            listOf("!in", "!is", "in", "is").forEach { put(T.kw(it), CHECK) }
            listOf("<", "<=", ">", ">=").forEach { put(T.op(it), 7) }
            listOf("!=", "!==", "==", "===").forEach { put(T.op(it), 8) }
            put(T.op("&&"), 9)
            put(T.op("||"), 10)
            listOf("%=", "*=", "+=", "-=", "/=", "=").forEach { put(T.op(it), ASSIGNMENT) }
        }

        val CASTS = TokenSet.create(T.kw("as"), T.kw("as?"))
        val CHECKS = TokenSet.create(T.kw("!is"), T.kw("is"))

        val CONSTANTS: Map<IElementType, IElementType> = mapOf(
            T.CHARACTER to E.CHARACTER_CONSTANT,
            T.FLOAT to E.FLOAT_CONSTANT,
            T.INTEGER to E.INTEGER_CONSTANT,
            T.kw("false") to E.BOOLEAN_CONSTANT,
            T.kw("null") to E.EXPRESSION,
            T.kw("true") to E.BOOLEAN_CONSTANT,
        )

        /** What starts a declaration: it is also an expression, as in `val f = fun() {}`. */
        val DECLARATION_WORDS = TokenSet.create(
            T.kw("class"),
            T.kw("fun"),
            T.kw("interface"),
            T.kw("typealias"),
            T.kw("val"),
            T.kw("var"),
        )

        val INCREMENTS = TokenSet.create(T.op("++"), T.op("--"))

        /** On a new line, they continue the expression. */
        val LINE_CONTINUES = TokenSet.orSet(
            CASTS,
            TokenSet.create(T.COLON, T.DOT, T.op("&&"), T.op("||")),
        )

        val PREFIX = TokenSet.orSet(
            INCREMENTS,
            TokenSet.create(T.EXCLAMATION, T.op("+"), T.op("-")),
        )

        val STARTS = TokenSet.orSet(
            DECLARATION_WORDS,
            PREFIX,
            TokenSet.create(*CONSTANTS.keys.toTypedArray()),
            TokenSet.create(
                T.AT,
                T.COLON_COLON,
                T.IDENT,
                T.LBRACE,
                T.LBRACK,
                T.LPAREN,
                T.STRING_BEGIN,
            ),
            TokenSet.create(
                *listOf(
                    "break",
                    "continue",
                    "do",
                    "for",
                    "if",
                    "object",
                    "return",
                    "super",
                    "this",
                    "throw",
                    "try",
                    "when",
                    "while",
                )
                    .map(T::kw)
                    .toTypedArray(),
            ),
        )

        /** What starts an operand, so that `a < b, c > 1` has no type arguments. `f<A>(b)` and `f<A> { }` have some. */
        val OPERANDS = TokenSet.andNot(
            STARTS,
            TokenSet.create(
                T.AT,
                T.COLON_COLON,
                T.IDENT,
                T.LBRACE,
                T.LBRACK,
                T.LPAREN,
            ),
        )

        val STRING_PARTS = TokenSet.create(T.ESCAPE, T.STRING_TEXT)
        val VARIABLE_ENDS = TokenSet.create(
            T.ARROW,
            T.COLON,
            T.COMMA,
            T.RPAREN,
            T.kw("in"),
        )
    }

    /** At `a@`, without a space. */
    private val atLabel: Boolean
        get() {
            return at(T.IDENT) && b.rawLookup(1) == T.AT
        }

    /** At `?.`, which is two tokens. */
    private val atSafeDot: Boolean
        get() {
            return at(T.QUESTION) && b.rawLookup(1) == T.DOT
        }

    /** Reads the declaration at the current token of a block. */
    protected abstract fun localDeclaration()

    /** `(a, b = c, *d)` */
    override fun argumentList() {
        val m = mark()
        if (expect(T.LPAREN, "'('")) {
            within(
                Context(newLines = false),
            ) { commaSeparated(T.RPAREN, T.COMMA) { argument() } }
            expect(T.RPAREN, "')'")
        }
        m.done(E.VALUE_ARGUMENT_LIST)
    }

    final override fun expression() {
        nested { binary(ASSIGNMENT) }
    }

    /**
     * At a declaration of a block, not at an expression: `data class A`, `val a`, but not `data = 1` or `object : A
     * {}`.
     */
    protected fun atLocalDeclaration(): Boolean {
        if (isContext(here()) && !atContextParameters()) return false
        val step = afterModifiers()
        val next = after(step)
        return when (b.rawLookup(step)) {
            T.kw("object") -> !isIn(next, TokenSet.create(T.COLON, T.LBRACE))
            T.LBRACK,
            T.LPAREN -> isIn(next, T.VAL_VAR)
            else -> isIn(step, DECLARATION_WORDS)
        }
    }

    protected fun block() {
        val m = mark()
        if (expect(T.LBRACE, "'{'")) {
            within(
                Context(),
            ) { statements { at(T.RBRACE) } }
            expect(T.RBRACE, "'}'")
        }
        m.done(E.BLOCK)
    }

    /** `a: A` or `(a, b)` */
    protected fun destructuring() {
        val m = mark()
        destructuringEntries()
        m.done(E.DESTRUCTURING_DECLARATION)
    }

    /** `(a, b: B)`, `[a, b]` or `(val a = b)` */
    protected fun destructuringEntries() {
        val close = brackets
            .keys
            .first { brackets[it] == b.tokenType }
        advance()
        within(
            Context(newLines = false),
        ) {
            commaSeparated(
                close,
                T.COMMA,
            ) {
                val m = mark()
                modifiers(AFTER_PARAMETER_NAME)
                if (atAny(T.VAL_VAR)) advance()
                expectName()
                if (eat(T.COLON)) type()
                if (eat(T.ASSIGN)) name()
                m.done(E.DESTRUCTURING_DECLARATION_ENTRY)
            }
        }
        expect(close, "'$close'")
    }

    /** A line break that ends the statement is before the current token. */
    protected fun endsLine(): Boolean {
        return context.newLines && onNewLine()
    }

    protected fun name() {
        if (at(T.IDENT)) {
            leaf(E.REFERENCE_EXPRESSION)
            return
        }
        b.error("Name expected")
    }

    protected fun statement() {
        nested {
            if (atLocalDeclaration()) {
                localDeclaration()
                return
            }
            lineExpression()
        }
    }

    protected inline fun statements(
        isScript: Boolean = false,
        stop: () -> Boolean,
    ) {
        repeated(
            stop,
        ) {
            if (eat(T.SEMI)) return@repeated
            statement()
            val isEnd = isScript || b.eof() || at(T.SEMI) || at(T.RBRACE) || onNewLine()
            if (!isEnd) b.error("';' or new line expected")
        }
    }

    /** After the name and the `@` of a label at [step]. */
    private fun afterLabel(step: Int): Int {
        return if (b.rawLookup(step) == T.IDENT && b.rawLookup(step + 1) == T.AT) after(step + 1) else step
    }

    private fun argument() {
        val m = mark()
        if (at(T.IDENT) && la(1) == T.ASSIGN) {
            val name = mark()
            name()
            name.done(E.VALUE_ARGUMENT_NAME)
            advance()
        }
        eat(T.STAR)
        expression()
        m.done(E.VALUE_ARGUMENT)
    }

    /** `[a, b]` */
    private fun arrayItems() {
        val m = mark()
        advance()
        within(
            Context(newLines = false),
        ) { commaSeparated(T.RBRACK, T.COMMA) { expression() } }
        expect(T.RBRACK, "']'")
        m.done(E.EXPRESSION)
    }

    /** At `context(a: A)`. Without a type, as in `context(a)`, it is a call. */
    private fun atContextParameters(): Boolean {
        val name = after(after(here()))
        return isContext(here()) && b.rawLookup(name) == T.IDENT && b.rawLookup(after(name)) == T.COLON
    }

    /** At the lambda of a call, with its annotations and its label. */
    private fun atLambda(): Boolean {
        if (!context.lambdas) return false
        if (at(T.LBRACE)) return true
        if (!at(T.AT) && !atLabel) return false
        return b.rawLookup(beforeBrace()) == T.LBRACE
    }

    /** Reads an expression without its operators and its suffixes. */
    private fun atom() {
        val constant = CONSTANTS[b.tokenType]
        when {
            constant != null -> leaf(constant)
            at(T.IDENT) -> name()
            atAny(DECLARATION_WORDS) -> localDeclaration()
            at(T.LBRACE) -> lambda()
            at(T.LBRACK) -> arrayItems()
            at(T.LPAREN) -> parentheses()
            at(T.STRING_BEGIN) -> string()
            at(T.kw("break")) -> jump(E.BREAK)
            at(T.kw("continue")) -> jump(E.CONTINUE)
            at(T.kw("do")) -> doWhile()
            at(T.kw("for")) -> forLoop()
            at(T.kw("if")) -> ifElse()
            at(T.kw("object")) -> objectLiteral()
            at(T.kw("return")) -> returnValue()
            at(T.kw("super")) -> superObject()
            at(T.kw("this")) -> jump(E.THIS_EXPRESSION)
            at(T.kw("throw")) -> {
                val m = mark()
                advance()
                expression()
                m.done(E.THROW)
            }
            at(T.kw("try")) -> tryCatch()
            at(T.kw("when")) -> whenEntries()
            at(T.kw("while")) -> {
                val m = mark()
                advance()
                condition()
                loopBody()
                m.done(E.STATEMENT)
            }
            else -> b.error("Expression expected")
        }
    }

    /** At `::a`, also after the `?` of a type: `A?::b`. */
    private fun atReference(): Boolean {
        if (!at(T.QUESTION)) return at(T.COLON_COLON)
        var step = here()
        while (b.rawLookup(step) == T.QUESTION) step = after(step)
        return b.rawLookup(step) == T.COLON_COLON
    }

    /** The step of the `{` after the annotations and the label, when there is one. */
    private fun beforeBrace(): Int {
        var step = here()
        while (b.rawLookup(step) == T.AT) step = afterAnnotation(step)
        return afterLabel(step)
    }

    /**
     * Reads the operators up to the precedence [loosest]. Gives the precedence of the last one: a tighter one cannot
     * follow it.
     */
    @IgnorableReturnValue
    private fun binary(loosest: Int): Int {
        var m = mark()
        var tightest = CAST
        operand()
        while (true) {
            val precedence = operatorPrecedence()
            if (precedence == null || precedence !in tightest..loosest) break
            val operator = b.tokenType
            operatorSign(if (precedence == ELVIS) 2 else 1)
            if (operator in CASTS || operator in CHECKS) type()
            m = when (operator) {
                in CASTS -> {
                    tightest = CAST
                    finish(m, E.BINARY_WITH_TYPE)
                }
                in CHECKS -> {
                    tightest = CHECK
                    finish(m, E.IS_EXPRESSION)
                }
                else -> {
                    tightest = binary(precedence - 1)
                    finish(m, E.BINARY_EXPRESSION)
                }
            }
        }
        m.drop()
        return tightest
    }

    /** The code of a branch: `{ … }` is a block there, except with parameters. */
    private fun body() {
        if (!at(T.LBRACE) && b.rawLookup(beforeBrace()) != T.LBRACE) {
            lineExpression()
            return
        }
        labeled {
            when {
                isLambdaHeader() -> lambda()
                else -> block()
            }
        }
    }

    /** Reads `(a)`, `<A>(a)` and the lambdas of a call. Gives false when there is no call. */
    private fun call(): Boolean {
        when {
            atLambda() -> Unit
            at(T.LPAREN) -> argumentList()
            afterTypeArguments(here())?.let { isIn(it, OPERANDS) } == false -> {
                typeArguments()
                if (at(T.LPAREN) && !endsLine()) argumentList()
            }
            else -> return false
        }
        while (atLambda()) {
            val m = mark()
            labeled(::lambda)
            m.done(E.LAMBDA_ARGUMENT)
        }
        return true
    }

    /** `(a)` after `if` or `while` */
    private fun condition() {
        if (!expect(T.LPAREN, "'('")) return
        within(
            Context(newLines = false),
        ) {
            val m = mark()
            expression()
            m.done(E.CONDITION)
        }
        expect(T.RPAREN, "')'")
    }

    private fun doWhile() {
        val m = mark()
        advance()
        if (!at(T.kw("while"))) loopBody()
        if (expect(T.kw("while"), "'while'")) condition()
        m.done(E.STATEMENT)
    }

    private fun finishIf(
        isNode: Boolean,
        m: PsiBuilder.Marker,
        type: IElementType,
    ) {
        if (isNode) {
            m.done(type)
            return
        }
        m.drop()
    }

    private fun forLoop() {
        val m = mark()
        advance()
        if (expect(T.LPAREN, "'('")) {
            within(
                Context(newLines = false),
            ) {
                variable()
                expect(T.kw("in"), "'in'")
                val range = mark()
                expression()
                range.done(E.LOOP_RANGE)
            }
            expect(T.RPAREN, "')'")
        }
        loopBody()
        m.done(E.FOR)
    }

    private fun ifElse() {
        val m = mark()
        advance()
        condition()
        val then = mark()
        if (!at(T.kw("else")) && !at(T.SEMI)) body()
        then.done(E.THEN)
        if (at(T.SEMI) && la(1) == T.kw("else")) advance()
        // `else ->` is an entry of the `when` around
        if (at(T.kw("else")) && la(1) != T.ARROW) {
            advance()
            val otherwise = mark()
            if (!at(T.SEMI)) body()
            otherwise.done(E.ELSE)
        }
        m.done(E.IF)
    }

    /** At the parameters of a lambda and their arrow, after the brace. */
    private fun isLambdaHeader(): Boolean {
        var step = after(here())
        while (b.rawLookup(step) != T.ARROW) {
            step = when (b.rawLookup(step)) {
                T.IDENT -> after(step)
                T.LBRACK,
                T.LPAREN -> after(closing(step) ?: return false)
                else -> return false
            }
            if (b.rawLookup(step) == T.COLON) step = afterType(after(step)) ?: return false
            if (b.rawLookup(step) == T.ARROW) return true
            if (b.rawLookup(step) != T.COMMA) return false
            step = after(step)
        }
        return true
    }

    /** `break@a`, `continue@a` or `this@a` */
    private fun jump(type: IElementType) {
        val m = mark()
        advance()
        labelName()
        m.done(type)
    }

    private fun labelDefinition() {
        val m = mark()
        repeat(2) { advance() }
        m.done(E.LABEL)
    }

    /** Reads the annotations and the label `a@`, then [parse]. */
    private inline fun labeled(parse: () -> Unit) {
        val annotated = mark()
        val hasAnnotations = at(T.AT)
        annotations()
        val m = mark()
        val hasLabel = atLabel
        if (hasLabel) labelDefinition()
        parse()
        finishIf(hasLabel, m, E.LABELED_EXPRESSION)
        finishIf(
            hasAnnotations,
            annotated,
            E.ANNOTATED_EXPRESSION,
        )
    }

    /** The `@a` just after `return`, `this`… */
    private fun labelName() {
        if (!at(T.AT) || isTrivia(-1) || b.rawLookup(1) != T.IDENT) return
        labelDefinition()
    }

    /** `{ a, (b, c) -> d }` */
    private fun lambda() {
        val m = mark()
        val literal = mark()
        val hasHeader = isLambdaHeader()
        advance()
        within(
            Context(),
        ) {
            if (hasHeader) lambdaHeader()
            val body = mark()
            statements { at(T.RBRACE) }
            body.done(E.BLOCK)
        }
        expect(T.RBRACE, "'}'")
        literal.done(E.FUNCTION_LITERAL)
        m.done(E.LAMBDA_EXPRESSION)
    }

    private fun lambdaHeader() {
        val m = mark()
        commaSeparated(T.ARROW, T.COMMA) { variable() }
        m.done(E.VALUE_PARAMETER_LIST)
        expect(T.ARROW, "'->'")
    }

    /**
     * An expression at the start of a line: annotations on their own line are on all of it, not on its first operand.
     */
    private fun lineExpression() {
        var step = here()
        while (b.rawLookup(step) == T.AT) step = afterAnnotation(step)
        if (step == 0 || !breaksBefore(step)) {
            expression()
            return
        }
        val m = mark()
        annotations()
        lineExpression()
        m.done(E.ANNOTATED_EXPRESSION)
    }

    private fun loopBody() {
        val m = mark()
        if (!at(T.SEMI)) body()
        m.done(E.BODY)
    }

    private fun objectLiteral() {
        val m = mark()
        localDeclaration()
        m.done(E.EXPRESSION)
    }

    /** An expression without binary operator. */
    private fun operand() {
        when {
            (at(T.AT) || atContextParameters()) && atLocalDeclaration() -> localDeclaration()
            at(T.AT) || atLabel -> nested { labeled(::operand) }
            atAny(PREFIX) -> nested {
                val m = mark()
                operatorSign()
                operand()
                m.done(E.PREFIX_EXPRESSION)
            }
            else -> suffixes()
        }
    }

    private fun operatorPrecedence(): Int? {
        val isElvis = at(T.QUESTION) && b.rawLookup(1) == T.COLON
        if (isElvis) return ELVIS
        if (!atAny(LINE_CONTINUES) && endsLine()) return null
        return PRECEDENCE[b.tokenType]
    }

    private fun operatorSign(tokens: Int = 1) {
        val m = mark()
        repeat(tokens) { advance() }
        m.done(E.OPERATION_REFERENCE)
    }

    private fun parentheses() {
        val m = mark()
        advance()
        within(
            Context(newLines = false),
        ) { expression() }
        expect(T.RPAREN, "')'")
        m.done(E.PARENTHESIZED)
    }

    private fun reference(m: PsiBuilder.Marker): PsiBuilder.Marker {
        while (at(T.QUESTION)) advance()
        advance()
        if (eat(T.kw("class"))) return finish(m, E.EXPRESSION)
        name()
        return finish(m, E.CALLABLE_REFERENCE_EXPRESSION)
    }

    private fun returnValue() {
        val m = mark()
        advance()
        labelName()
        if (atAny(STARTS) && !endsLine()) expression()
        m.done(E.RETURN)
    }

    /** `b` or `b(c)` after `a.` */
    private fun selector() {
        val m = mark()
        atom()
        if (!endsLine() && call()) {
            m.done(E.CALL_EXPRESSION)
            return
        }
        m.drop()
    }

    private fun string() {
        val m = mark()
        advance()
        while (true) {
            when {
                atAny(STRING_PARTS) -> advance()
                at(T.DOLLAR) -> stringCode()
                else -> break
            }
        }
        expect(T.STRING_END, "End of the string")
        m.done(E.STRING_TEMPLATE)
    }

    /** `$name`, `$this` or `${a}` */
    private fun stringCode() {
        advance()
        if (!eat(T.LBRACE)) {
            atom()
            return
        }
        expression()
        expect(T.RBRACE, "'}'")
    }

    /** The end of a node that starts at [m] and is a member of it, or null at another token. */
    private fun suffix(m: PsiBuilder.Marker): PsiBuilder.Marker? {
        if (!atAny(LINE_CONTINUES) && !atSafeDot && endsLine()) return null
        val isNotNull = at(T.EXCLAMATION) && b.rawLookup(1) == T.EXCLAMATION
        return when {
            at(T.LBRACK) -> {
                arrayItems()
                finish(m, E.ARRAY_ACCESS_EXPRESSION)
            }
            at(T.DOT) || atSafeDot -> {
                val type = if (at(T.DOT)) E.DOT_QUALIFIED_EXPRESSION else E.SAFE_ACCESS_EXPRESSION
                eat(T.QUESTION)
                advance()
                selector()
                finish(m, type)
            }
            isNotNull || atAny(INCREMENTS) -> {
                operatorSign(if (isNotNull) 2 else 1)
                finish(m, E.POSTFIX_EXPRESSION)
            }
            atReference() -> reference(m)
            call() -> finish(m, E.CALL_EXPRESSION)
            else -> null
        }
    }

    private fun suffixes() {
        var m = mark()
        when {
            // `::a` has nothing before it
            at(T.COLON_COLON) -> m = reference(m)
            else -> atom()
        }
        while (true) m = suffix(m) ?: break
        m.drop()
    }

    /** `super`, `super<A>` or `super@a` */
    private fun superObject() {
        val m = mark()
        advance()
        if (afterTypeArguments(here()) != null) {
            advance()
            type()
            expect(T.GT, "'>'")
        }
        labelName()
        m.done(E.EXPRESSION)
    }

    private fun tryCatch() {
        val m = mark()
        advance()
        block()
        while (atWord("catch")) {
            val catch = mark()
            softWord()
            parameterList()
            block()
            catch.done(E.CATCH)
        }
        if (atWord("finally")) {
            val finally = mark()
            softWord()
            block()
            finally.done(E.STATEMENT)
        }
        m.done(E.TRY)
    }

    /** The variable of a loop or of a lambda: `a: A` or `(a, b)`. */
    private fun variable() {
        val m = mark()
        modifiers(VARIABLE_ENDS)
        if (atAny(T.VAL_VAR)) advance()
        when {
            at(T.LBRACK) || at(T.LPAREN) -> destructuring()
            else -> expectName()
        }
        if (eat(T.COLON)) type()
        m.done(E.VALUE_PARAMETER)
    }

    private fun whenCondition() {
        val m = mark()
        when {
            atAny(CHECKS) -> {
                advance()
                type()
                m.done(E.WHEN_CONDITION_IS_PATTERN)
            }
            at(T.kw("!in")) || at(T.kw("in")) -> {
                operatorSign()
                expression()
                m.done(E.EXPRESSION)
            }
            else -> {
                expression()
                m.done(E.WHEN_CONDITION_EXPRESSION)
            }
        }
    }

    private fun whenEntries() {
        val m = mark()
        advance()
        if (eat(T.LPAREN)) {
            within(
                Context(newLines = false),
            ) {
                when {
                    atLocalDeclaration() -> localDeclaration()
                    else -> expression()
                }
            }
            expect(T.RPAREN, "')'")
        }
        if (expect(T.LBRACE, "'{'")) {
            within(
                Context(),
            ) { repeated({ at(T.RBRACE) }) { whenEntry() } }
            expect(T.RBRACE, "'}'")
        }
        m.done(E.WHEN)
    }

    private fun whenEntry() {
        val m = mark()
        if (!eat(T.kw("else"))) within(
            Context(newLines = false),
        ) { commaSeparated(T.ARROW, T.COMMA) { whenCondition() } }
        if (at(T.kw("if"))) {
            val guard = mark()
            advance()
            expression()
            guard.done(E.EXPRESSION)
        }
        if (expect(T.ARROW, "'->'")) body()
        m.done(E.WHEN_ENTRY)
        eat(T.SEMI)
    }
}

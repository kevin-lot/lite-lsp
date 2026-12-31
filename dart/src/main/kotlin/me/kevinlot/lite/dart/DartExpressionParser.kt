package me.kevinlot.lite.dart

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

/** The expressions, with the closures, the elements of a collection and the strings. */
abstract class DartExpressionParser : DartPatternParser() {
    protected companion object {
        const val BITWISE = 6
        const val IF_NULL = 11
        const val LOGIC = 10
        const val RELATIONAL = 7
        const val SHIFT = 3

        /** The operators with two operands, from the tightest. `>`, `>>` and `as` are read apart. */
        val LEVELS: Map<IElementType, Int> = listOf(
            "* / % ~/",
            "+ -",
            "<<",
            "&",
            "^",
            "|",
            "< <= is",
            "== !=",
            "&&",
            "||",
            "??",
        )
            .flatMapIndexed { index, signs ->
                signs
                    .split(' ')
                    .map { sign -> (if (sign == "is") T.kw(sign) else T.op(sign)) to index + 1 }
            }
            .toMap()

        /** After `a<b>`, they show that `b` is a type argument. */
        val AFTER_TYPE_ARGUMENTS = TokenSet.create(
            T.COLON,
            T.COMMA,
            T.DOT,
            T.LPAREN,
            T.RBRACE,
            T.RBRACK,
            T.RPAREN,
            T.SEMI,
            *listOf("!=", "..", "==", "?.", "?..", "??").map(T::op).toTypedArray(),
        )

        val ASSIGNMENTS = TokenSet.create(
            T.ASSIGN,
            *listOf(
                "%=",
                "&&=",
                "&=",
                "*=",
                "+=",
                "-=",
                "/=",
                "<<=",
                "??=",
                "^=",
                "|=",
                "||=",
                "~/=",
            ).map(T::op).toTypedArray(),
        )

        val BODY_STARTS = TokenSet.create(T.ARROW, T.LBRACE)
        val CASCADES = TokenSet.create(T.op(".."), T.op("?.."))
        val DOTS = TokenSet.create(T.DOT, T.op("?."))
        val LITERALS = TokenSet.create(
            T.NUMBER,
            T.kw("false"),
            T.kw("null"),
            T.kw("true"),
        )
        val OVERLOADABLE = TokenSet.create(
            *listOf(
                "%",
                "&",
                "*",
                "+",
                "-",
                "/",
                "<",
                "<<",
                "<=",
                "==",
                "^",
                "|",
                "~",
                "~/",
            ).map(T::op).toTypedArray(),
        )
        val POSTFIX = TokenSet.create(T.op("++"), T.op("--"))
        val PREFIX = TokenSet.orSet(
            POSTFIX,
            TokenSet.create(
                T.EXCLAMATION,
                T.op("+"),
                T.op("-"),
                T.op("~"),
            ),
        )
        val SPREADS = TokenSet.create(T.op("..."), T.op("...?"))

        /** In a function that is not `async`, `await` is a keyword only before one of these. */
        val AFTER_AWAIT = TokenSet.orSet(
            T.STRING_STARTS,
            TokenSet.create(
                T.IDENT,
                T.kw("new"),
                T.kw("super"),
                T.kw("this"),
            ),
        )
    }

    protected abstract fun block()

    /** What `for` has between its parentheses. */
    protected abstract fun forHeader()

    /** `(a, b: c)` */
    override fun arguments() {
        val m = mark()
        if (expect(T.LPAREN, "'('")) {
            inBrackets { commaSeparated(T.RPAREN, T.COMMA) { argument() } }
            expect(T.RPAREN, "')'")
        }
        m.done(E.ARGUMENTS)
    }

    override fun expression() {
        nested {
            var m = mark()
            conditional()
            if (context.cascades && atAny(CASCADES)) {
                while (atAny(CASCADES)) within(
                    context.copy(cascades = false),
                ) { cascade() }
                m = finish(m, E.VALUE_EXPRESSION)
            }
            val length = assignmentLength()
            if (length > 0) {
                repeat(length) { advance() }
                expression()
                m = finish(m, E.ASSIGN_EXPRESSION)
            }
            m.drop()
        }
    }

    override fun operand() {
        binary(BITWISE)
    }

    /** `(a)` or `(a case b when c)` */
    protected fun condition() {
        if (!expect(T.LPAREN, "'('")) return
        inBrackets {
            expression()
            if (at(T.kw("case"))) guardedPattern()
        }
        expect(T.RPAREN, "')'")
    }

    /** `=> a` or `{ … }`, after `async`, `async*` or `sync*`. */
    protected fun functionBody(isClosure: Boolean) {
        val m = mark()
        val isAsync = eatSoft("async") || eatSoft("sync")
        if (isAsync) eat(T.STAR)
        if (at(T.LBRACE)) {
            within(Context(isAsync = isAsync)) { block() }
            m.done(E.FUNCTION_BODY)
            return
        }
        expect(T.ARROW, "Function body")
        within(
            context.copy(isAsync = isAsync),
        ) { expression() }
        if (!isClosure) expect(T.SEMI, "';'")
        m.done(E.FUNCTION_BODY)
    }

    /** Between brackets, the code can have cascades and closures again. */
    protected inline fun inBrackets(parse: () -> Unit) {
        within(
            Context(isAsync = context.isAsync),
            parse,
        )
    }

    protected fun isAwait(): Boolean {
        return atWord("await") && (context.isAsync || isIn(after(here()), AFTER_AWAIT))
    }

    /** At `=>`, `{` or `async {`. */
    protected fun isBodyStart(step: Int): Boolean {
        if (isIn(step, BODY_STARTS)) return true
        val next = after(step)
        return (isWord(step, "async") || isWord(step, "sync"))
            && (isIn(next, BODY_STARTS) || b.rawLookup(next) == T.STAR)
    }

    /** The number of tokens of the operator at [step] that a class can declare: `[]=`, `>>`, `+`. */
    protected fun overloadableLength(step: Int): Int? {
        return when (b.rawLookup(step)) {
            T.GT -> {
                val count = greaterSigns(step)
                if (count == 1 && b.rawLookup(step + 1) == T.ASSIGN) 2 else count
            }
            T.LBRACK -> {
                val hasValue = b.rawLookup(step + 2) == T.ASSIGN
                (if (hasValue) 3 else 2).takeIf { b.rawLookup(step + 1) == T.RBRACK }
            }
            else -> 1.takeIf { isIn(step, OVERLOADABLE) }
        }
    }

    protected fun string() {
        val m = mark()
        while (atAny(T.STRING_STARTS)) {
            if (eat(T.RAW_STRING)) continue
            advance()
            while (at(T.DOLLAR) || at(T.STRING_TEXT)) {
                if (!eat(T.STRING_TEXT)) interpolation()
            }
            eat(T.STRING_END)
        }
        m.done(E.STRING_LITERAL_EXPRESSION)
    }

    /** `switch (a)`, before its `{`. */
    protected fun switchHeader() {
        advance()
        condition()
    }

    private fun argument() {
        if (!at(T.IDENT) || b.rawLookup(after(here())) != T.COLON) {
            expression()
            return
        }
        val m = mark()
        name(E.ARGUMENT_NAME)
        advance()
        expression()
        m.done(E.NAMED_ARGUMENT)
    }

    /** The number of tokens of the assignment sign here: `=`, `+=`, `>>=`; 0 when there is none. */
    private fun assignmentLength(): Int {
        if (atAny(ASSIGNMENTS)) return 1
        if (!at(T.GT)) return 0
        val count = greaterSigns(here())
        return if (count > 1 && b.rawLookup(count) == T.ASSIGN) count + 1 else 0
    }

    private fun await() {
        val m = mark()
        softWord()
        prefix()
        m.done(E.AWAIT_EXPRESSION)
    }

    /** Reads the operators up to the level [loosest]. */
    private fun binary(loosest: Int) {
        var m = mark()
        prefix()
        while (true) {
            val operator = operator()?.takeIf { it.level <= loosest } ?: break
            m = finish(m, binaryPart(operator))
        }
        m.drop()
    }

    /** Reads [operator] and what is on its right. */
    private fun binaryPart(operator: Operator): IElementType {
        if (atWord("as")) {
            softWord()
            type(inExpression = true)
            return E.AS_EXPRESSION
        }
        if (eat(T.kw("is"))) {
            eat(T.EXCLAMATION)
            type(inExpression = true)
            return E.COMPARE_EXPRESSION
        }
        val sign = mark()
        repeat(operator.length) { advance() }
        sign.done(E.OPERATOR)
        binary(operator.level - 1)
        return when {
            operator.level <= BITWISE -> E.BINARY_EXPRESSION
            operator.level <= LOGIC -> E.COMPARE_EXPRESSION
            else -> E.IF_NULL_EXPRESSION
        }
    }

    /** `..a.b(c)`, `..[a]` or `..a = b` */
    private fun cascade() {
        val m = mark()
        advance()
        var section = mark()
        val isIndex = at(T.LBRACK)
        if (isIndex) {
            index()
            section = finish(section, E.ARRAY_ACCESS_EXPRESSION)
        }
        if (!isIndex) name()
        suffixes(section)
        val length = assignmentLength()
        if (length > 0) {
            val value = mark()
            repeat(length) { advance() }
            expression()
            value.done(E.VAR_INIT)
        }
        m.done(E.CASCADE_REFERENCE_EXPRESSION)
    }

    /** `<T>(T a) => b` */
    private fun closure() {
        val m = mark()
        typeParameters()
        formalParameters()
        functionBody(isClosure = true)
        m.done(E.FUNCTION_EXPRESSION)
    }

    /** `[a, ...b]` or `{a: b}`, after `const` and the type arguments. */
    private fun collection() {
        val m = mark()
        eat(T.kw("const"))
        if (at(T.LT)) typeArguments()
        val isList = at(T.LBRACK)
        val close = if (isList) T.RBRACK else T.RBRACE
        advance()
        inBrackets { commaSeparated(close, T.COMMA) { element() } }
        expect(close, "'$close'")
        m.done(if (isList) E.LIST_LITERAL_EXPRESSION else E.SET_OR_MAP_LITERAL_EXPRESSION)
    }

    /** `a ? b : c`: the cascade after `c` is one of the full expression. */
    private fun conditional() {
        val m = mark()
        binary(IF_NULL)
        if (!eat(T.QUESTION)) {
            m.drop()
            return
        }
        within(
            context.copy(cascades = true),
        ) { expression() }
        expect(T.COLON, "':'")
        within(
            context.copy(cascades = false),
        ) { expression() }
        m.done(E.TERNARY_EXPRESSION)
    }

    /** What starts with `const` or `new`. */
    private fun creation() {
        val next = after(here())
        val group = afterAngles(next) ?: next
        when {
            at(T.kw("const")) && isIn(
                group,
                TokenSet.create(T.LBRACE, T.LBRACK),
            ) -> collection()
            at(T.kw("const")) && b.rawLookup(next) == T.LPAREN -> parentheses()
            b.rawLookup(next) == T.DOT -> {
                val m = mark()
                advance()
                shorthand()
                m.done(E.EXPRESSION)
            }
            else -> {
                val m = mark()
                advance()
                type()
                if (eat(T.DOT)) member()
                arguments()
                m.done(E.NEW_EXPRESSION)
            }
        }
    }

    /** An element of a collection: `a`, `a: b`, `...a`, `?a`, `if (a) b else c` or `for (a in b) c`. */
    private fun element() {
        nested {
            val m = mark()
            when {
                at(T.kw("if")) -> ifElement()
                at(T.kw("for")) || (atWord("await") && b.rawLookup(after(here())) == T.kw("for")) -> {
                    val loop = mark()
                    eatSoft("await")
                    advance()
                    forHeader()
                    element()
                    loop.done(E.FOR_ELEMENT)
                }
                atAny(SPREADS) -> {
                    val spread = mark()
                    advance()
                    expression()
                    spread.done(E.SPREAD_ELEMENT)
                }
                else -> entry()
            }
            m.done(E.ELEMENT)
        }
    }

    private fun entry() {
        val m = mark()
        nullAware()
        if (!eat(T.COLON)) {
            m.drop()
            return
        }
        nullAware()
        m.done(E.MAP_ENTRY)
    }

    /** The number of `>` that touch at [step], 3 at most. */
    private fun greaterSigns(step: Int): Int {
        return (1..2).takeWhile { b.rawLookup(step + it) == T.GT }.size + 1
    }

    private fun ifElement() {
        val m = mark()
        advance()
        condition()
        element()
        if (eat(T.kw("else"))) element()
        m.done(E.IF_ELEMENT)
    }

    private fun index() {
        advance()
        inBrackets { expression() }
        expect(T.RBRACK, "']'")
    }

    /** `$a` or `${a}` */
    private fun interpolation() {
        advance()
        when {
            at(T.IDENT) -> name()
            at(T.kw("this")) -> leaf(E.THIS_EXPRESSION)
            at(T.LBRACE) -> {
                val close = closing(here())?.plus(b.rawTokenIndex())
                advance()
                inBrackets { expression() }
                if (close != null) skipToIndex(close, "'}' expected")
                expect(T.RBRACE, "'}'")
            }
        }
    }

    /** At the parameters of a closure: a body follows them. */
    private fun isClosure(step: Int): Boolean {
        val end = closing(step) ?: return false
        return context.closures && b.rawLookup(step) == T.LPAREN && isBodyStart(after(end))
    }

    /** At `A<B>.c(` */
    private fun isGenericConstructor(): Boolean {
        val dot = afterAngles(here()) ?: return false
        val name = after(dot)
        return b.rawLookup(dot) == T.DOT
            && isIn(
                name,
                TokenSet.create(T.IDENT, T.kw("new")),
            )
            && b.rawLookup(after(name)) == T.LPAREN
    }

    /** `a`, or `?a` for an element that is left out when it is null. */
    private fun nullAware() {
        if (!at(T.QUESTION)) {
            expression()
            return
        }
        val m = mark()
        advance()
        expression()
        m.done(E.EXPRESSION)
    }

    private fun operator(): Operator? {
        if (at(T.GT)) {
            val count = greaterSigns(here())
            val hasAssign = b.rawLookup(count) == T.ASSIGN
            if (count > 1) return Operator(SHIFT, count).takeIf { !hasAssign }
            return Operator(RELATIONAL, if (hasAssign) 2 else 1)
        }
        if (atWord("as")) return Operator(RELATIONAL, 1)
        return LEVELS[b.tokenType]?.let { Operator(it, 1) }
    }

    /** `(a)`, or the record `(a, b: c)`. */
    private fun parentheses() {
        val m = mark()
        eat(T.kw("const"))
        advance()
        var isRecord = at(T.RPAREN)
        inBrackets {
            commaSeparated(
                T.RPAREN,
                T.COMMA,
            ) {
                val field = mark()
                if (at(T.IDENT) && b.rawLookup(after(here())) == T.COLON) {
                    leaf(E.LABEL)
                    advance()
                    isRecord = true
                }
                expression()
                if (at(T.COMMA)) isRecord = true
                if (isRecord) field.done(E.RECORD_FIELD) else field.drop()
            }
        }
        expect(T.RPAREN, "')'")
        m.done(if (isRecord) E.RECORD else E.PARENTHESIZED_EXPRESSION)
    }

    private fun prefix() {
        nested {
            when {
                atAny(PREFIX) -> {
                    val m = mark()
                    advance()
                    prefix()
                    m.done(E.PREFIX_EXPRESSION)
                }
                isAwait() -> await()
                else -> {
                    val m = mark()
                    primary()
                    suffixes(m)
                }
            }
        }
    }

    /** An expression without its operators and its suffixes. */
    private fun primary() {
        when {
            at(T.IDENT) -> name()
            atAny(T.STRING_STARTS) -> string()
            atAny(LITERALS) -> leaf(E.LITERAL_EXPRESSION)
            at(T.kw("this")) -> leaf(E.THIS_EXPRESSION)
            at(T.kw("super")) -> leaf(E.SUPER_EXPRESSION)
            at(T.LPAREN) -> if (isClosure(here())) closure() else parentheses()
            at(T.LT) && afterAngles(here())?.let(::isClosure) == true -> closure()
            at(T.LT) && afterAngles(here())?.let { isIn(it, GROUP_STARTS) } == true -> collection()
            at(T.LBRACE) || at(T.LBRACK) -> collection()
            at(T.kw("const")) || at(T.kw("new")) -> creation()
            at(T.kw("switch")) -> switchExpression()
            at(T.kw("throw")) -> {
                val m = mark()
                advance()
                expression()
                m.done(E.EXPRESSION)
            }
            at(T.DOT) -> {
                val m = mark()
                shorthand()
                m.done(E.EXPRESSION)
            }
            at(T.op("#")) -> symbol()
            else -> {
                b.error("Expression expected")
                // all at once: one error for each `@A` of a long run is slow
                metadata()
            }
        }
    }

    /** `.a`: a member of the type that the place expects. */
    private fun shorthand() {
        advance()
        member()
        if (at(T.LPAREN)) arguments()
    }

    /** Reads one suffix, and gives its node. `!` and type arguments go in the node of the next suffix. */
    private fun suffix(): IElementType? {
        val isNullIndex = at(T.QUESTION) && b.rawLookup(1) == T.LBRACK && !isTrivia(-1)
        when {
            at(T.LPAREN) -> {
                arguments()
                return E.CALL_EXPRESSION
            }
            at(T.LBRACK) || isNullIndex -> {
                eat(T.QUESTION)
                index()
                return E.ARRAY_ACCESS_EXPRESSION
            }
            atAny(DOTS) -> {
                advance()
                member()
                return E.REFERENCE_EXPRESSION
            }
            atAny(POSTFIX) -> {
                advance()
                return E.SUFFIX_EXPRESSION
            }
            eat(T.EXCLAMATION) -> return E.VALUE_EXPRESSION
            !at(T.LT) -> return null
            isGenericConstructor() -> {
                typeArguments()
                advance()
                member()
                arguments()
                return E.NEW_EXPRESSION
            }
        }
        val next = afterAngles(here()) ?: return null
        if (b.rawLookup(next) != null && !isIn(next, AFTER_TYPE_ARGUMENTS)) return null
        typeArguments()
        return E.VALUE_EXPRESSION
    }

    /** The calls, the members and the indexes after the expression that starts at [start]. */
    private fun suffixes(start: PsiBuilder.Marker) {
        var m = start
        var isOpen = false // the last token has no node yet
        while (true) {
            val node = suffix() ?: break
            isOpen = node == E.VALUE_EXPRESSION
            if (!isOpen) m = finish(m, node)
        }
        if (!isOpen) {
            m.drop()
            return
        }
        m.done(E.VALUE_EXPRESSION)
    }

    /** `switch (a) { b => c, _ => d }` */
    private fun switchExpression() {
        val m = mark()
        switchHeader()
        if (expect(T.LBRACE, "'{'")) {
            inBrackets { commaSeparated(
                T.RBRACE,
                T.COMMA,
            ) { switchExpressionCase() } }
            expect(T.RBRACE, "'}'")
        }
        m.done(E.SWITCH_EXPRESSION)
    }

    private fun switchExpressionCase() {
        val m = mark()
        pattern()
        if (eatSoft("when")) within(
            context.copy(closures = false),
        ) { expression() }
        expect(T.ARROW, "'=>'")
        expression()
        m.done(E.SWITCH_EXPRESSION_CASE)
    }

    /** `#a.b`, `#[]=` or `#void` */
    private fun symbol() {
        val m = mark()
        advance()
        val length = overloadableLength(here())
        when {
            at(T.IDENT) -> path()
            length != null -> repeat(length) { advance() }
            else -> expect(T.kw("void"), "Name")
        }
        m.done(E.EXPRESSION)
    }

    /** An operator with two operands: its [level] and its number of tokens. */
    private data class Operator(
        val level: Int,
        val length: Int,
    )
}

package me.kevinlot.lite.rust.parser

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E

/** The expressions, with the attributes and the macro calls. */
abstract class RsExpressionParser : RsPatternParser() {
    protected companion object {
        const val ASSIGNMENT = 12
        const val CAST = 1
        const val COMPARISON = 8
        const val LAZY_AND = 9
        const val LAZY_OR = 10

        /** Bounds the search of the `|` of a closure, after `static async move`. */
        const val MAX_LAMBDA_KEYWORDS = 4
        const val RANGE = 11
        const val SHIFT = 4

        /**
         * The operators of one token, from the tightest. `<`, `>`, `&&`, `||`, `<<=`… have many tokens: [operator]
         * joins them.
         */
        val LEVELS: Map<IElementType, Int> = listOf(
            "as",
            "* / %",
            "+ -",
            "",
            "&",
            "^",
            "|",
            "== !=",
            "",
            "",
            ".. ... ..=",
        )
            .flatMapIndexed { index, signs ->
                signs
                    .split(' ')
                    .filter(String::isNotEmpty)
                    .map { sign -> (if (sign == "as") T.kw(sign) else T.op(sign)) to index + 1 }
            }
            .toMap() + listOf(
                "%=",
                "&=",
                "*=",
                "+=",
                "-=",
                "/=",
                "=",
                "^=",
                "|=",
            ).associate { T.op(it) to ASSIGNMENT }

        /** The macros of std whose arguments are always expressions: an error in them shows. */
        val EXPRESSION_MACROS = setOf(
            "assert",
            "assert_eq",
            "assert_ne",
            "concat",
            "dbg",
            "debug_assert",
            "debug_assert_eq",
            "debug_assert_ne",
            "env",
            "eprint",
            "eprintln",
            "format",
            "format_args",
            "format_args_nl",
            "include",
            "include_bytes",
            "include_str",
            "panic",
            "print",
            "println",
            "todo",
            "unimplemented",
            "unreachable",
            "write",
            "writeln",
        )
        val JUMPS = TokenSet.create(
            T.kw("break"),
            T.kw("continue"),
            T.kw("return"),
            T.kw("yield"),
        )
        val LAMBDA_KEYWORDS = TokenSet.create(
            T.kw("const"),
            T.kw("move"),
            T.kw("static"),
        )
        val LOOPS = TokenSet.create(
            T.LIFETIME,
            T.kw("for"),
            T.kw("loop"),
            T.kw("while"),
        )

        /** The macros whose second argument is a pattern. */
        val PATTERN_MACROS = setOf(
            "assert_matches",
            "debug_assert_matches",
            "matches",
        )

        val POINTERS = TokenSet.create(T.kw("const"), T.kw("mut"))
        val PREFIXES = TokenSet.create(
            T.AND,
            T.EXCLAMATION,
            T.STAR,
            T.kw("box"),
            T.op("-"),
        )

        /** What can start the value of `return` or `break`, or the end of `a..`. */
        val STARTS = TokenSet.orSet(
            JUMPS,
            LAMBDA_KEYWORDS,
            LOOPS,
            PATH_STARTS,
            PREFIXES,
            RANGES,
            T.LITERALS,
            TokenSet.create(
                T.HASH,
                T.LBRACE,
                T.LBRACK,
                T.LPAREN,
                T.OR,
                T.UNDERSCORE,
                T.kw("if"),
                T.kw("match"),
                T.kw("unsafe"),
            ),
        )
    }

    /** False in `if a { … }`: this `{` starts the block, not the fields of `a`. */
    protected var hasStructLiterals = true

    override fun attributes() {
        while (at(T.HASH)) attribute()
    }

    override fun macroCall(m: PsiBuilder.Marker): PsiBuilder.Marker {
        var before = here() - 1
        while (isTrivia(before)) before--
        val name = rawText(before)
        advance()
        eat(T.IDENT)
        when (name) {
            in EXPRESSION_MACROS -> macroArguments { macroArgument() }
            "asm" -> macroArguments { asmArgument() }
            "vec" -> {
                val arguments = mark()
                bracketed { arrayElements() }
                arguments.done(E.VEC_MACRO_ARGUMENT)
            }
            in PATTERN_MACROS -> otherMacroArguments { matchesArguments() }
            else -> otherMacroArguments { macroArgumentList { macroArgument() } }
        }
        return finish(m, E.MACRO_CALL)
    }

    override fun value() {
        withStructLiterals(true) { expression() }
    }

    override fun valueBeforeAngle() {
        withStructLiterals(true) { prefix() }
    }

    protected fun expression() {
        binary(ASSIGNMENT)
    }

    /** The tokens between two brackets, which can be all sorts of code. */
    protected fun group() {
        bracketed {}
    }

    /** The inner attributes at the start of a file, a module or a block. */
    protected fun innerAttributes() {
        while (at(T.HASH) && b.rawLookup(after(here())) == T.EXCLAMATION) attribute()
    }

    /**
     * An expression that starts a statement or is the value of a `match` arm. Returns whether it needs no `;` or `,`
     * after it.
     */
    protected fun statementExpression(): Boolean {
        attributes()
        val m = mark()
        if (primary() && !at(T.DOT) && !at(T.QUESTION)) {
            m.drop()
            return true
        }
        val value = suffixes(m)
        operators(value, ASSIGNMENT)
        return false
    }

    protected inline fun withStructLiterals(
        allowed: Boolean,
        parse: () -> Unit,
    ) {
        val outer = hasStructLiterals
        hasStructLiterals = allowed
        try {
            parse()
        } finally {
            hasStructLiterals = outer
        }
    }

    /** `(a, b)` */
    private fun arguments() {
        if (!expect(T.LPAREN, "'('")) return
        withStructLiterals(
            true,
        ) { commaSeparated(T.RPAREN, T.COMMA) { expression() } }
        expect(T.RPAREN, "')'")
    }

    /** `[a, b]` or `[a; b]`, between the brackets. */
    private fun arrayElements() {
        if (atClose()) return
        expression()
        if (eat(T.SEMI)) {
            expression()
            return
        }
        while (eat(T.COMMA) && !atClose()) expression()
    }

    /** `in(reg) a`, `const a`, `sym a`, `options(…)`, or as the argument of another macro. */
    private fun asmArgument() {
        val next = after(here())
        val hasGroup = b.rawLookup(next) == T.LPAREN
        when {
            (atWord("options") || atWord("clobber_abi")) && hasGroup -> {
                advance()
                group()
            }
            (at(T.IDENT) || at(T.kw("in"))) && hasGroup -> {
                advance()
                group()
                expression()
                if (eat(T.op("=>"))) expression()
            }
            b.rawLookup(next) == T.ASSIGN -> {
                advance()
                advance()
                nested { asmArgument() }
            }
            else -> {
                if (!eatWord("sym")) eat(T.kw("const"))
                expression()
            }
        }
    }

    private fun atClose(): Boolean {
        return at(T.RBRACE) || at(T.RBRACK) || at(T.RPAREN)
    }

    /** At `|a| b`, after `for<'a>`, `move`, `async`… */
    private fun atLambda(): Boolean {
        if (at(T.kw("for"))) return b.rawLookup(after(here())) == T.LT
        var step = here()
        repeat(
            MAX_LAMBDA_KEYWORDS,
        ) { if (isIn(step, LAMBDA_KEYWORDS) || isWord(step, "async")) step = after(step) }
        return b.rawLookup(step) == T.OR
    }

    /** `#[a(b, c = "d")]` or `#![a]` */
    private fun attribute() {
        val m = mark()
        advance()
        val isInner = eat(T.EXCLAMATION)
        val close = closing(here())
            ?.plus(b.rawTokenIndex())
            .takeIf { at(T.LBRACK) }
        if (close == null) {
            b.error("'[…]' expected")
            m.drop()
            return
        }
        advance()
        metaItem()
        skipToIndex(close)
        advance()
        m.done(if (isInner) E.INNER_ATTR else E.OUTER_ATTR)
    }

    private fun atValue(): Boolean {
        return atAny(STARTS) && (hasStructLiterals || !at(T.LBRACE))
    }

    /** Reads the operators up to the level [loosest]. */
    private fun binary(loosest: Int) {
        val m = mark()
        prefix()
        operators(m, loosest)
    }

    /**
     * The step of the `{` of a block here, after `unsafe`, `const`, `try`, `async` or `async move`. Null when there is
     * none.
     */
    private fun blockStart(): Int? {
        var step = here()
        val isAsync = isWord(step, "async")
        if (isAsync || isWord(step, "try") || at(T.kw("const")) || at(T.kw("unsafe"))) step = after(step)
        if (isAsync && b.rawLookup(step) == T.kw("move")) step = after(step)
        return step.takeIf { b.rawLookup(it) == T.LBRACE }
    }

    /** Reads the brackets here and [content]. What it leaves before the end is only tokens. */
    private inline fun bracketed(content: () -> Unit) {
        if (!atAny(T.OPENINGS)) {
            b.error("'(' expected")
            return
        }
        val close = closing(here())?.plus(b.rawTokenIndex())
        advance()
        if (close == null) {
            b.error("This bracket is not closed")
            return
        }
        withStructLiterals(true, content)
        skipToIndex(close)
        advance()
    }

    /** The condition of `if`, `while` or a guard, in a node [type]. */
    private fun condition(type: IElementType) {
        val m = mark()
        withStructLiterals(false) { expression() }
        m.done(type)
    }

    /** `if a { … } else { … }` */
    private fun conditional() {
        nested {
            val m = mark()
            advance()
            condition(E.CONDITION)
            block()
            val hasElse = eat(T.kw("else"))
            when {
                hasElse && at(T.kw("if")) -> conditional()
                hasElse -> block()
            }
            m.done(E.IF_EXPR)
        }
    }

    /** At the `{` of `{ a: b }`, `{ a, b }`, `{ ..a }` or `{}`. */
    private fun isStructBody(): Boolean {
        val first = after(here())
        return when (b.rawLookup(first)) {
            T.HASH,
            T.RBRACE,
            T.op("..") -> true
            T.IDENT,
            T.INTEGER -> isIn(
                after(first),
                TokenSet.create(T.COLON, T.COMMA, T.RBRACE),
            )
            else -> false
        }
    }

    /** `|a, b: B| -> C { … }` */
    private fun lambda(m: PsiBuilder.Marker) {
        forLifetimes()
        while (atAny(LAMBDA_KEYWORDS) || atWord("async")) {
            if (!eatWord("async")) advance()
        }
        val parameters = mark()
        if (!expect(T.OR, "'|'")) {
            parameters.drop()
            m.done(E.EXPR)
            return
        }
        commaSeparated(T.OR, T.COMMA) { lambdaParameter() }
        expect(T.OR, "'|'")
        parameters.done(E.VALUE_PARAMETER_LIST)
        returnType()
        expression()
        m.done(E.LAMBDA_EXPR)
    }

    /** `a` or `a: A` */
    private fun lambdaParameter() {
        val m = mark()
        attributes()
        pattern()
        if (eat(T.COLON)) type()
        m.done(E.VALUE_PARAMETER)
    }

    /** `'a: while b { … }`, or another loop or block, in the node at [m]. */
    private fun loop(m: PsiBuilder.Marker) {
        if (eat(T.LIFETIME)) expect(T.COLON, "':'")
        when {
            eat(T.kw("while")) -> {
                condition(E.CONDITION)
                block()
                m.done(E.WHILE_EXPR)
            }
            eat(T.kw("for")) -> {
                alternatives()
                expect(T.kw("in"), "'in'")
                withStructLiterals(false) { expression() }
                block()
                m.done(E.FOR_EXPR)
            }
            eat(T.kw("loop")) -> {
                block()
                m.done(E.EXPR)
            }
            else -> {
                val start = blockStart()?.plus(b.rawTokenIndex())
                if (atWord("async") || atWord("try")) soft()
                start?.let(::skipToIndex)
                block()
                m.done(E.BLOCK_EXPR)
            }
        }
    }

    /** `a` or `b = a` */
    private fun macroArgument() {
        if (b.rawLookup(after(here())) == T.ASSIGN) {
            advance()
            advance()
        }
        expression()
    }

    private inline fun macroArgumentList(argument: () -> Unit) {
        while (!atClose()) {
            argument()
            if (!eat(T.COMMA)) break
        }
    }

    private inline fun macroArguments(argument: () -> Unit) {
        bracketed { macroArgumentList(argument) }
    }

    private fun matchArm() {
        val m = mark()
        attributes()
        matchPattern()
        if (expect(T.op("=>"), "'=>'")) {
            val isBlock = statementExpression()
            if (!eat(T.COMMA) && !isBlock && !at(T.RBRACE)) b.error("',' expected")
        }
        m.done(E.MATCH_ARM)
    }

    /** `a, B(c) if c, "{}", d`: the pattern and its guard are an arm, for their names. */
    private fun matchesArguments() {
        expression()
        expect(T.COMMA, "','")
        val m = mark()
        matchPattern()
        m.done(E.MATCH_ARM)
        if (eat(T.COMMA)) macroArgumentList { macroArgument() }
    }

    /** `match a { … }` */
    private fun matching(m: PsiBuilder.Marker) {
        advance()
        withStructLiterals(false) { expression() }
        val body = mark()
        if (expect(T.LBRACE, "'{'")) {
            withStructLiterals(
                true,
            ) {
                innerAttributes()
                repeated(
                    { at(T.RBRACE) },
                ) { nested { matchArm() } }
            }
            expect(T.RBRACE, "'}'")
        }
        body.done(E.MATCH_BODY)
        m.done(E.MATCH_EXPR)
    }

    /** `A(b) | C(b) if b` */
    private fun matchPattern() {
        alternatives()
        if (eat(T.kw("if"))) {
            val guard = mark()
            expression()
            guard.done(E.MATCH_ARM_GUARD)
        }
    }

    /** `.a`, `.0` or `.a::<B>(c)`, after the dot */
    private fun member() {
        val next = after(here())
        val isCall = isIn(
            next,
            TokenSet.create(T.COLON_COLON, T.LPAREN),
        )
        if (!at(T.IDENT) && !at(T.INTEGER)) {
            b.error("Name expected")
            return
        }
        val m = mark()
        advance()
        if (isCall) {
            if (at(T.COLON_COLON) && b.rawLookup(after(here())) == T.LT) typeArguments()
            arguments()
        }
        m.done(if (isCall) E.METHOD_CALL else E.FIELD_LOOKUP)
    }

    /** `a::b`, `a = "b"` or `a(b, "c")`. An attribute can also have other tokens: the caller skips them. */
    private fun metaItem() {
        nested {
            val m = mark()
            if (atPath()) path(PathArguments.NONE)
            when {
                eat(T.ASSIGN) -> if (atAny(T.LITERALS) || atPath()) expression()
                at(T.LPAREN) -> bracketed { commaSeparated(
                    T.RPAREN,
                    T.COMMA,
                ) { if (atAny(T.LITERALS)) literal() else metaItem() } }
            }
            m.done(E.META_ITEM)
        }
    }

    /** The operator here, joined from its tokens. */
    private fun operator(): Operator? {
        val sign = b.tokenType ?: return null
        val isDouble = b.rawLookup(1) == sign
        return when {
            sign == T.AND && isDouble -> Operator(LAZY_AND, 2)
            sign == T.OR && isDouble -> Operator(LAZY_OR, 2)
            sign == T.GT || sign == T.LT -> {
                val length = if (isDouble) 2 else 1
                val hasEquals = b.rawLookup(length) == T.ASSIGN
                val level = when {
                    !isDouble -> COMPARISON
                    hasEquals -> ASSIGNMENT
                    else -> SHIFT
                }
                Operator(
                    level,
                    if (hasEquals) length + 1 else length,
                )
            }
            else -> LEVELS[sign]?.let { Operator(it, 1) }
        }
    }

    /** Reads the operators up to the level [loosest] after the first operand, at [first]. */
    private fun operators(
        first: PsiBuilder.Marker,
        loosest: Int,
    ) {
        var m = first
        while (true) {
            val operator = operator()?.takeIf { it.level <= loosest } ?: break
            repeat(operator.length) { advance() }
            when {
                operator.level == ASSIGNMENT -> nested { expression() }
                operator.level == CAST -> type(hasBounds = false)
                operator.level == RANGE -> if (atValue()) binary(RANGE - 1)
                else -> binary(operator.level - 1)
            }
            m = finish(
                m,
                if (operator.level == CAST) E.CAST_EXPR else E.EXPR,
            )
        }
        m.drop()
    }

    /** What starts with a token of its own: brackets, a range, `let`, a jump or `_`. */
    private fun other(m: PsiBuilder.Marker) {
        val isJump = atAny(JUMPS)
        when {
            at(T.LBRACK) -> {
                advance()
                withStructLiterals(true) { arrayElements() }
                expect(T.RBRACK, "']'")
                m.done(E.ARRAY_EXPR)
            }
            at(T.LPAREN) -> parentheses(m)
            eat(T.kw("let")) -> {
                alternatives()
                expect(T.ASSIGN, "'='")
                binary(COMPARISON)
                m.done(E.LET_EXPR)
            }
            isJump || atAny(RANGES) -> {
                advance()
                if (isJump) eat(T.LIFETIME)
                if (atValue()) binary(if (isJump) ASSIGNMENT else RANGE - 1)
                m.done(E.EXPR)
            }
            eat(T.UNDERSCORE) -> m.done(E.EXPR)
            else -> {
                b.error("Expression expected")
                m.drop()
            }
        }
    }

    /**
     * The macro can have a syntax of its own: what is not [content] stays tokens. In braces, it is most often a syntax.
     */
    private fun otherMacroArguments(content: () -> Unit) {
        if (at(T.LBRACE)) {
            group()
            return
        }
        bracketed {
            attempt {
                content()
                if (!atClose()) b.error("Expression expected")
            }
        }
    }

    /** `()`, `(a)` or `(a, b)` */
    private fun parentheses(m: PsiBuilder.Marker) {
        advance()
        if (eat(T.RPAREN)) {
            m.done(E.UNIT_EXPR)
            return
        }
        var isTuple = false
        withStructLiterals(
            true,
        ) {
            expression()
            isTuple = eat(T.COMMA)
            if (isTuple) commaSeparated(T.RPAREN, T.COMMA) { expression() }
        }
        expect(T.RPAREN, "')'")
        m.done(if (isTuple) E.TUPLE_EXPR else E.PAREN_EXPR)
    }

    /** `a`, `a!()` or `a { b: c }` */
    private fun pathExpression(m: PsiBuilder.Marker): Boolean {
        path(PathArguments.VALUE)
        if (isMacroCall()) {
            val next = after(here())
            val isBlock = b.rawLookup(if (b.rawLookup(next) == T.IDENT) after(next) else next) == T.LBRACE
            macroCall(m).done(E.MACRO_EXPR)
            return isBlock
        }
        if (hasStructLiterals && at(T.LBRACE) && isStructBody()) {
            advance()
            commaSeparated(T.RBRACE, T.COMMA) { structField() }
            expect(T.RBRACE, "'}'")
            m.done(E.STRUCT_LITERAL)
            return false
        }
        m.done(E.PATH_EXPR)
        return false
    }

    /** An operand with its unary operators and its suffixes. */
    private fun prefix() {
        attributes()
        nested {
            val m = mark()
            val _ = primary()
            suffixes(m).drop()
        }
    }

    /** An operand without its suffixes. Returns whether it ends with a block, as a statement without `;`. */
    private fun primary(): Boolean {
        val m = mark()
        when {
            atAny(T.LITERALS) -> {
                m.drop()
                literal()
            }
            atLambda() -> lambda(m)
            atAny(LOOPS) || blockStart() != null -> {
                loop(m)
                return true
            }
            at(T.kw("if")) -> {
                m.drop()
                conditional()
                return true
            }
            at(T.kw("match")) -> {
                matching(m)
                return true
            }
            atPath() -> return pathExpression(m)
            atAny(PREFIXES) -> {
                advance()
                if (atWord("raw") && isIn(after(here()), POINTERS)) soft()
                if (atAny(POINTERS)) advance()
                prefix()
                m.done(E.UNARY_EXPR)
            }
            else -> other(m)
        }
        return false
    }

    /** `a: b`, `a` or `..b` */
    private fun structField() {
        attributes()
        if (eat(T.op(".."))) {
            if (!at(T.RBRACE)) expression()
            return
        }
        val m = mark()
        if (!eat(T.INTEGER)) expect(T.IDENT, "Name")
        if (eat(T.COLON)) expression()
        m.done(E.STRUCT_LITERAL_FIELD)
    }

    /** `a.b`, `a(b)`, `a[b]` or `a?`, after the operand at [first]. */
    private fun suffixes(first: PsiBuilder.Marker): PsiBuilder.Marker {
        var m = first
        while (true) {
            val type = when {
                eat(T.DOT) -> {
                    member()
                    E.DOT_EXPR
                }
                at(T.LPAREN) -> {
                    arguments()
                    E.CALL_EXPR
                }
                eat(T.LBRACK) -> {
                    withStructLiterals(true) { expression() }
                    expect(T.RBRACK, "']'")
                    E.INDEX_EXPR
                }
                eat(T.QUESTION) -> E.TRY_EXPR
                else -> return m
            }
            m = finish(m, type)
        }
    }

    private data class Operator(
        val level: Int,
        val length: Int,
    )
}

package me.kevinlot.lite.groovy

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.groovy.GroovyElementTypes as E
import me.kevinlot.lite.groovy.GroovyTokens as T

/** Groovy parser, after the language documentation. The operators are flat: navigation does not read their order. */
class GroovyParser : LiteParser(
    brackets = mapOf(
        T.RBRACE to T.LBRACE,
        T.RBRACK to T.LBRACK,
        T.RPAREN to T.LPAREN,
    ),
    comments = TokenSet.orSet(T.COMMENTS, TokenSet.create(T.LINE_JOIN)),
    lineJoin = T.LINE_JOIN,
) {
    private companion object {
        /** Bounds the search of the end of `<A, B>`. */
        const val MAX_TYPE_TOKENS = 200

        val ASSIGNMENTS = TokenSet.create(
            T.ASSIGN,
            *listOf(
                "%=",
                "&=",
                "**=",
                "*=",
                "+=",
                "-=",
                "/=",
                "<<=",
                ">>=",
                ">>>=",
                "?=",
                "^=",
                "|=",
            ).map(T::op).toTypedArray(),
        )
        val DOTS = TokenSet.create(
            T.DOT,
            T.op("*."),
            T.op(".&"),
            T.op("::"),
            T.op("?."),
            T.op("??."),
        )
        val LITERALS = TokenSet.create(
            T.NUMBER,
            T.STRING,
            T.kw("false"),
            T.kw("null"),
            T.kw("true"),
        )

        /** On a new line, they start a statement, except in parentheses. */
        val SIGNS = TokenSet.create(T.op("**"), T.op("+"), T.op("-"))
        val TYPE_OPERATORS = TokenSet.create(
            T.kw("as"),
            T.kw("instanceof"),
            T.op("!instanceof"),
        )
        val WORD_OPERATORS = TokenSet.create(T.kw("as"), T.kw("in"))
        val BINARY = TokenSet.orSet(
            SIGNS,
            TYPE_OPERATORS,
            WORD_OPERATORS,
            TokenSet.create(T.GT, T.LT, T.QUESTION, T.STAR),
            TokenSet.create(
                *listOf(
                    "!==",
                    "!=",
                    "!in",
                    "%",
                    "&",
                    "&&",
                    "..",
                    "..<",
                    "/",
                    "<..",
                    "<..<",
                    "<=",
                    "<=>",
                ).map(T::op).toTypedArray(),
                *listOf(
                    "==",
                    "===",
                    "==>",
                    "==~",
                    "=~",
                    ">=",
                    "?:",
                    "^",
                    "|",
                    "||",
                ).map(T::op).toTypedArray(),
            ),
        )
        val POSTFIX = TokenSet.create(T.op("++"), T.op("--"))
        val PREFIX = TokenSet.orSet(
            POSTFIX,
            TokenSet.create(
                T.op("!"),
                T.op("+"),
                T.op("-"),
                T.op("~"),
            ),
        )
        val REFERENCES = TokenSet.create(E.CALL, E.MEMBER, E.NAME)

        /** What takes arguments without parentheses, also `a[0] b`. */
        val CALLABLE = TokenSet.create(E.EXPRESSION, E.MEMBER, E.NAME)

        /** What starts the argument of a call without parentheses, or what a cast changes. */
        val ARGUMENT_STARTS = TokenSet.orSet(
            LITERALS,
            T.PLAIN_NAMES,
            T.PRIMITIVE_SET,
            TokenSet.create(
                T.GSTRING_BEGIN,
                T.LBRACK,
                T.LPAREN,
                T.kw("new"),
                T.kw("super"),
                T.kw("this"),
                T.op("!"),
                T.op("~"),
            ),
        )
        val GROUP_STARTS = TokenSet.create(T.LBRACE, T.LBRACK, T.LPAREN)

        val CLASS_WORDS = TokenSet.create(
            T.kw("class"),
            T.kw("enum"),
            T.kw("interface"),
        )
        val HEAD_WORDS = TokenSet.create(T.kw("import"), T.kw("package"))
        val MODIFIERS = TokenSet.create(
            *listOf(
                "abstract",
                "final",
                "native",
                "non-sealed",
                "private",
                "protected",
                "public",
                "static",
                "strictfp",
                "transient",
            )
                .map(T::kw)
                .toTypedArray(),
            T.kw("volatile"),
        )

        /** Modifiers only before a name or before one of these. */
        val SOFT_MODIFIERS = TokenSet.create(T.kw("sealed"), T.kw("val"), T.kw("var"))
        val AFTER_SOFT_MODIFIER = TokenSet.orSet(
            CLASS_WORDS,
            MODIFIERS,
            TokenSet.andNot(T.PLAIN_NAMES, WORD_OPERATORS),
            T.PRIMITIVE_SET,
            TokenSet.create(T.AT, T.kw("def")),
        )
        val TRAIT_FOLLOWERS = TokenSet.create(
            T.LBRACE,
            T.kw("extends"),
            T.kw("implements"),
        )
        val TYPE_ARGUMENT_TOKENS = TokenSet.orSet(
            T.PLAIN_NAMES,
            T.PRIMITIVE_SET,
            TokenSet.create(
                T.AT,
                T.COMMA,
                T.DOT,
                T.GT,
                T.LBRACK,
                T.LT,
                T.QUESTION,
                T.RBRACK,
                T.kw("extends"),
                T.kw("super"),
                T.op("&"),
            ),
        )

        /** What the parameters of a closure have before their arrow, outside a default value. */
        val CLOSURE_HEADER = TokenSet.orSet(
            TYPE_ARGUMENT_TOKENS,
            TokenSet.create(T.ELLIPSIS, T.kw("def"), T.kw("final")),
        )
        val LINE_CONTINUES = TokenSet.create(T.ARROW, T.ASSIGN, T.COMMA)
    }

    private var context = Context()

    /** The type of the last expression read. */
    private var last: IElementType? = null

    override fun file() {
        statements { false }
    }

    override fun finish(
        m: PsiBuilder.Marker,
        type: IElementType,
    ): PsiBuilder.Marker {
        last = type
        return super.finish(m, type)
    }

    /** After the annotation at [step] and its arguments. */
    private fun afterAnnotation(step: Int): Int {
        var next = after(after(step))
        while (b.rawLookup(next) == T.DOT) next = after(after(next))
        if (b.rawLookup(next) != T.LPAREN) return next
        return closing(next)?.let(::after) ?: next
    }

    private fun afterArray(step: Int): Int {
        var next = step
        while (b.rawLookup(next) == T.LBRACK && b.rawLookup(after(next)) == T.RBRACK) next = after(after(next))
        return next
    }

    /** What follows the type at [from], or null when there is no type. */
    private fun afterType(from: Int = here()): TypeAhead? {
        if (isIn(from, T.PRIMITIVE_SET)) return TypeAhead(
            afterArray(after(from)),
            isCapital = true,
        )
        var step = from
        while (isIn(step, T.PLAIN_NAMES)) {
            val isCapital = rawText(step)
                .first()
                .isUpperCase()
            val next = after(step)
            val end = afterTypeArguments(next) ?: next
            if (b.rawLookup(end) != T.DOT) return TypeAhead(afterArray(end), isCapital)
            step = after(end)
        }
        return null
    }

    /** After the `<…>` at [from], or null when it cannot be one. */
    private fun afterTypeArguments(from: Int): Int? {
        if (b.rawLookup(from) != T.LT) return null
        var level = 0
        var step = from
        repeat(
            MAX_TYPE_TOKENS,
        ) {
            when (b.rawLookup(step)) {
                T.GT -> level--
                T.LT -> level++
                else -> if (!isIn(step, TYPE_ARGUMENT_TOKENS)) return null
            }
            step = after(step)
            if (level == 0) return step
        }
        return null
    }

    private fun annotation() {
        val m = mark()
        advance()
        typeName(hasArguments = false)
        if (at(T.LPAREN) && !onNewLine()) {
            advance()
            within(
                Context(),
            ) {
                commaSeparated(
                    T.RPAREN,
                    T.COMMA,
                ) {
                    if (la(1) == T.ASSIGN) repeat(2) { advance() }
                    expression()
                }
            }
            expect(T.RPAREN, "')'")
        }
        m.done(E.ANNOTATION)
    }

    /** `a`, `*a`, `a: b`, `(a): b` */
    private fun argument(value: () -> Unit) {
        val m = mark()
        when {
            atLabel() -> {
                advance()
                namedValue(m)
            }
            eat(T.STAR) -> {
                expression()
                m.done(E.EXPRESSION)
            }
            else -> {
                value()
                val isLabel = at(T.COLON)
                if (isLabel) namedValue(m)
                if (!isLabel) m.drop()
            }
        }
    }

    /** `(a, b: c)` or `[a, b: c]` */
    private fun arguments(close: IElementType) {
        val m = mark()
        items(close)
        m.done(E.ARGUMENT_LIST)
    }

    private fun arrayInitializer() {
        val m = mark()
        advance()
        commaSeparated(
            T.RBRACE,
            T.COMMA,
        ) { if (at(T.LBRACE)) nested { arrayInitializer() } else expression() }
        expect(T.RBRACE, "'}'")
        m.done(E.EXPRESSION)
    }

    private fun assertStatement() {
        advance()
        command()
        if (eat(T.COLON) || eat(T.COMMA)) command()
    }

    /** At the argument of a call without parentheses. */
    private fun atArgument(): Boolean {
        return !onNewLine() && (atAny(ARGUMENT_STARTS) || atLabel())
    }

    private fun atCase(): Boolean {
        return at(T.kw("case")) || (at(T.kw("default")) && la(1).let { it == T.COLON || it == T.ARROW })
    }

    private fun atClass(): Boolean {
        if (atAny(CLASS_WORDS) || (at(T.AT) && la(1) == T.kw("interface"))) return true
        if (!isIn(after(here()), T.PLAIN_NAMES)) return false
        val end = after(after(here()))
        val next = afterTypeArguments(end) ?: end
        if (at(T.kw("trait"))) return isIn(next, TRAIT_FOLLOWERS)
        if (!at(T.kw("record")) || b.rawLookup(next) != T.LPAREN) return false
        return closing(next)?.let { isIn(after(it), TRAIT_FOLLOWERS) } == true
    }

    /** At a declaration, not at an expression: `Foo bar`, `foo bar = 1` and `def bar`, but not `foo bar`. */
    private fun atDeclaration(): Boolean {
        if (atModifier() || atClass() || atAny(HEAD_WORDS) || at(T.LT)) return true
        val type = afterType()?.takeIf { isNameAt(it.end) && !breaksBefore(it.end) } ?: return false
        return type.isCapital || b.rawLookup(after(type.end)) == T.ASSIGN
    }

    /** At a constant of an enum, not at its first member. */
    private fun atEnumConstant(): Boolean {
        var step = here()
        while (b.rawLookup(step) == T.AT) step = afterAnnotation(step)
        if (!isIn(step, T.PLAIN_NAMES)) return false
        val next = after(step)
        return isIn(next, GROUP_STARTS) || isIn(
            next,
            TokenSet.create(T.COMMA, T.RBRACE, T.SEMI),
        ) || breaksBefore(next)
    }

    /** At `for (a in b)` or `for (a : b)`, after the parenthesis. */
    private fun atForIn(): Boolean {
        var step = here()
        while (true) {
            when (b.rawLookup(step)) {
                T.AT -> step = afterAnnotation(step)
                T.COLON,
                T.kw("in") -> return true
                null,
                T.ASSIGN,
                T.LPAREN,
                T.RPAREN,
                T.SEMI -> return false
                else -> step = after(step)
            }
        }
    }

    private fun atLabel(): Boolean {
        return la(1) == T.COLON && (atAny(T.MEMBER_NAMES) || at(T.STAR))
    }

    /** At `(a, b) ->` or `a ->` */
    private fun atLambda(): Boolean {
        if (!context.lambdas) return false
        if (atAny(T.PLAIN_NAMES)) return la(1) == T.ARROW
        return isLambdaAt(here())
    }

    private fun atMember(): Boolean {
        if (atDeclaration()) return true
        val next = la(1)
        if (atAny(T.NAMES) && next == T.LPAREN) return true
        if (atAny(T.PLAIN_NAMES) && next == T.LBRACE) return true // the constructor of a record
        return afterType()?.let { isNameAt(it.end) } == true
    }

    private fun atModifier(): Boolean {
        val next = after(here())
        return when {
            atAny(MODIFIERS) -> true
            at(T.AT) -> b.rawLookup(next) != T.kw("interface")
            at(T.kw("def")) -> b.rawLookup(next) != T.DOT
            at(T.kw("default")) -> !atCase()
            at(T.kw("synchronized")) -> b.rawLookup(next) != T.LPAREN
            atAny(SOFT_MODIFIERS) && !breaksBefore(next) -> isIn(next, AFTER_SOFT_MODIFIER) || isTuple(next)
            else -> false
        }
    }

    /** Reads an expression without its operators and its suffixes. */
    private fun atom(): Boolean {
        when {
            atLambda() -> lambda()
            atAny(LITERALS) && !(at(T.STRING) && la(1) == T.LPAREN) -> read(E.LITERAL)
            atAny(T.NAMES) || at(T.kw("def")) || at(T.kw("super")) || at(T.kw("this")) -> read(E.NAME)
            atAny(T.PRIMITIVE_SET) -> read(E.EXPRESSION)
            at(T.AT) -> annotation()
            at(T.GSTRING_BEGIN) -> template()
            at(T.LBRACE) -> closure()
            at(T.LBRACK) -> list()
            at(T.LPAREN) -> parentheses()
            at(T.kw("new")) -> creation()
            at(T.kw("switch")) -> switch()
            else -> return false
        }
        return true
    }

    private fun atOperator(): Boolean {
        if (!atAny(BINARY)) return false
        if (atAny(WORD_OPERATORS) && la(1) == T.COLON) return false
        if (context.parentheses || !onNewLine()) return true
        // `<T> T foo()` on a new line is a method
        return !atAny(SIGNS) && afterTypeArguments(here()) == null
    }

    /** At `?[`, not at the `?` of `a ?[b] : c`. */
    private fun atSafeIndex(): Boolean {
        if (!at(T.QUESTION) || b.rawLookup(1) != T.LBRACK) return false
        val end = closing(1) ?: return false
        return b.rawLookup(after(end)) != T.COLON
    }

    /** At `yield a` in a `switch`, not at a name. */
    private fun atYield(): Boolean {
        if (!context.switch || !at(T.kw("yield"))) return false
        val next = after(here())
        return !breaksBefore(next) && !isIn(next, ASSIGNMENTS) && !isIn(next, DOTS)
    }

    private fun block() {
        if (!at(T.LBRACE)) {
            b.error("'{' expected")
            return
        }
        val m = mark()
        advance()
        within(
            Context(switch = context.switch),
        ) { statements { at(T.RBRACE) } }
        expect(T.RBRACE, "'}'")
        m.done(E.BLOCK)
    }

    /** The statement of an `if` or a loop. */
    private fun body() {
        if (!eat(T.SEMI)) statement()
    }

    private fun case() {
        val m = mark()
        val hasValues = at(T.kw("case"))
        advance()
        if (hasValues) within(
            context.copy(lambdas = false),
        ) { do expression() while (eat(T.COMMA)) }
        if (!eat(T.ARROW)) expect(T.COLON, "':'")
        within(
            Context(switch = true),
        ) { statements { at(T.RBRACE) || atCase() } }
        m.done(E.CASE)
    }

    /** `(A) b`, not the parentheses of `(a) + b` or `(a)(b)`. */
    private fun castEnd(): Int? {
        if (!at(T.LPAREN)) return null
        val type = afterType(after(here())) ?: return null
        val value = after(type.end)
        if (b.rawLookup(type.end) != T.RPAREN || breaksBefore(value) || isIn(value, WORD_OPERATORS)) return null
        val isCast = when {
            isIn(value, GROUP_STARTS) -> type.isCapital && (b.rawLookup(after(value)) != T.RPAREN || isLambdaAt(value))
            isIn(value, ARGUMENT_STARTS) -> true
            else -> isIn(value, PREFIX) && isIn(after(here()), T.PRIMITIVE_SET)
        }
        return value.takeIf { isCast }
    }

    private fun catchClause() {
        val m = mark()
        advance()
        expect(T.LPAREN, "'('")
        parameter()
        expect(T.RPAREN, "')'")
        block()
        m.done(E.CATCH)
    }

    private fun classBody(isEnum: Boolean = false) {
        if (!at(T.LBRACE)) {
            b.error("'{' expected")
            return
        }
        val m = mark()
        advance()
        within(
            Context(),
        ) {
            if (isEnum) enumConstants()
            repeated({ at(T.RBRACE) }) { member() }
        }
        expect(T.RBRACE, "'}'")
        m.done(E.CLASS_BODY)
    }

    /** From the modifiers at [m]. */
    private fun classDeclaration(m: PsiBuilder.Marker) {
        eat(T.AT)
        val isEnum = at(T.kw("enum"))
        advance()
        expectName()
        if (at(T.LT)) typeParameters()
        if (at(T.LPAREN)) parameterList()
        while (true) {
            when {
                at(T.kw("extends")) || at(T.kw("implements")) -> types(E.SUPER_TYPES)
                at(T.kw("permits")) -> types(E.TYPE_LIST)
                else -> break
            }
        }
        classBody(isEnum)
        m.done(E.CLASS)
    }

    private fun closure() {
        val m = mark()
        advance()
        val hasArrow = isClosureHeader(here())
        within(
            Context(switch = context.switch),
        ) {
            if (hasArrow) closureHeader()
            statements { at(T.RBRACE) }
        }
        expect(T.RBRACE, "'}'")
        m.done(E.CLOSURE)
        last = E.CLOSURE
    }

    private fun closureHeader() {
        if (!at(T.ARROW)) {
            val m = mark()
            within(
                context.copy(lambdas = false),
            ) { do parameter() while (eat(T.COMMA)) }
            m.done(E.PARAMETER_LIST)
        }
        expect(T.ARROW, "'->'")
    }

    /** `{ … }` after a call, also on the next line in a statement. */
    private fun closures() {
        while (takesClosure()) closure()
    }

    /** An expression, with its arguments when it is a call without parentheses: `a b, c`, `a b c d` for `a(b).c(d)`. */
    private fun command() {
        nested { parseCommand() }
    }

    private fun commandArguments() {
        val m = mark()
        within(
            context.copy(closureOnNewLine = false),
        ) { do argument(::expression) while (eat(T.COMMA)) }
        m.done(E.ARGUMENT_LIST)
    }

    /** `(a)` after `if`, `while`, `switch`… */
    private fun condition() {
        if (!at(T.LPAREN)) {
            b.error("'(' expected")
            return
        }
        advance()
        within(
            Context(
                parentheses = true,
                switch = context.switch,
            ),
        ) { command() }
        expect(T.RPAREN, "')'")
    }

    /** `int` or `a.B`, without the brackets of an array: they can have a size. */
    private fun createdType() {
        if (!atAny(T.PRIMITIVE_SET)) return typeName()
        advance()
    }

    /** `new A(b)`, `new A(b) { … }`, `new A[1]`, `new A[] {b, c}` */
    private fun creation() {
        val m = mark()
        advance()
        while (at(T.AT)) annotation()
        createdType()
        val isArray = at(T.LBRACK)
        while (at(T.LBRACK) && !onNewLine()) {
            advance()
            if (!at(T.RBRACK)) command()
            expect(T.RBRACK, "']'")
        }
        when {
            isArray -> if (at(T.LBRACE)) arrayInitializer()
            at(T.LPAREN) -> {
                arguments(T.RPAREN)
                val hasBody = at(T.LBRACE) && (context.parentheses || !onNewLine()) && !isClosureHeader(after(here()))
                if (hasBody) classBody()
            }
            else -> b.error("'(' expected")
        }
        m.done(E.NEW)
        last = E.NEW
    }

    private fun declaration(variable: IElementType = E.VARIABLE) {
        val m = mark()
        val hasModifiers = modifiers()
        when {
            at(T.kw("import")) -> importStatement(m)
            at(T.kw("package")) -> {
                advance()
                typeName()
                m.done(E.PACKAGE)
            }
            atClass() -> classDeclaration(m)
            hasModifiers && at(T.LPAREN) -> tuple(m)
            else -> typedDeclaration(m, variable, hasModifiers)
        }
    }

    private fun doStatement() {
        advance()
        body()
        eat(T.SEMI)
        expect(T.kw("while"), "'while'")
        condition()
    }

    private fun endsHere(): Boolean {
        return b.eof() || at(T.SEMI) || at(T.RBRACE) || at(T.kw("else")) || atCase() || onNewLine()
    }

    /** The end of a statement, or an error on the next token. */
    private fun endStatement() {
        if (!endsHere()) b.error("';' or new line expected")
    }

    private fun enumConstants() {
        while (atEnumConstant()) {
            val m = mark()
            modifiers()
            advance()
            if (at(T.LPAREN)) arguments(T.RPAREN)
            if (at(T.LBRACE)) classBody()
            m.done(E.ENUM_CONSTANT)
            if (!eat(T.COMMA)) break
        }
    }

    private fun expectName() {
        if (atAny(T.PLAIN_NAMES)) {
            advance()
            return
        }
        b.error("Name expected")
    }

    private fun expression() {
        nested { within(context) { parseExpression() } }
    }

    private fun forHeader() {
        if (!at(T.LPAREN)) {
            b.error("'(' expected")
            return
        }
        val m = mark()
        advance()
        within(
            Context(
                parentheses = true,
                switch = context.switch,
            ),
        ) {
            if (atForIn()) {
                do parameter() while (eat(T.COMMA))
                if (!eat(T.COLON)) expect(T.kw("in"), "'in'")
                command()
            } else {
                forSteps()
            }
        }
        expect(T.RPAREN, "')'")
        m.done(E.HEADER)
    }

    private fun forStatement() {
        val m = mark()
        advance()
        forHeader()
        body()
        m.done(E.FOR)
    }

    /** `int i = 0; i < 9; i++` */
    private fun forSteps() {
        when {
            atDeclaration() -> declaration()
            else -> commaSeparated(T.SEMI, T.COMMA) { command() }
        }
        expect(T.SEMI, "';'")
        if (!at(T.SEMI)) command()
        expect(T.SEMI, "';'")
        commaSeparated(T.RPAREN, T.COMMA) { command() }
    }

    private fun ifStatement() {
        while (true) {
            advance()
            condition()
            body()
            if (at(T.SEMI) && la(1) == T.kw("else")) advance()
            if (!eat(T.kw("else"))) return
            if (!at(T.kw("if"))) break
        }
        body()
    }

    /** From the modifiers at [m]. */
    private fun importStatement(m: PsiBuilder.Marker) {
        advance()
        if (at(T.kw("module")) && la(1) != T.DOT) advance()
        eat(T.kw("static"))
        typeName()
        if (at(T.DOT) && la(1) == T.STAR) repeat(2) { advance() }
        if (eat(T.kw("as"))) {
            val alias = mark()
            expectName()
            alias.done(E.IMPORT_ALIAS)
        }
        m.done(E.IMPORT)
    }

    private fun injectedPath() {
        var path = mark()
        advance()
        path = finish(path, E.NAME)
        while (at(T.DOT)) {
            repeat(2) { advance() }
            path = finish(path, E.MEMBER)
        }
        path.drop()
    }

    /** `$name`, `$a.b` or `${expr}` */
    private fun injection() {
        val m = mark()
        advance()
        when {
            !at(T.LBRACE) -> injectedPath()
            isClosureHeader(after(here())) -> closure()
            else -> block()
        }
        m.done(E.INJECTION)
    }

    /** Whether the parameters of a closure and their arrow start at [from], after the brace. */
    private fun isClosureHeader(from: Int): Boolean {
        var step = from
        var previous: IElementType = T.COMMA
        var isDefault = false
        while (true) {
            val type = b.rawLookup(step) ?: return false
            if (type == T.ARROW) return true
            if (type !in LINE_CONTINUES && previous !in LINE_CONTINUES && breaksBefore(step)) return false
            when {
                type == T.AT -> step = afterAnnotation(step)
                type == T.SEMI || (type in brackets && (type != T.RBRACK || isDefault)) -> return false
                isDefault && type in GROUP_STARTS -> step = after(closing(step) ?: return false)
                isDefault || type == T.ASSIGN || type in CLOSURE_HEADER -> step = after(step)
                else -> return false
            }
            isDefault = type == T.ASSIGN || (isDefault && type != T.COMMA)
            previous = type
        }
    }

    /** `(a, b) ->` at [step] */
    private fun isLambdaAt(step: Int): Boolean {
        return b.rawLookup(step) == T.LPAREN && closing(step)?.let { b.rawLookup(after(it)) } == T.ARROW
    }

    /** Whether the name of a declaration is at [step], after its type. */
    private fun isNameAt(step: Int): Boolean {
        return when {
            isIn(step, WORD_OPERATORS) -> b.rawLookup(after(step)) == T.ASSIGN
            b.rawLookup(step) == T.STRING -> b.rawLookup(after(step)) == T.LPAREN
            else -> isIn(step, T.PLAIN_NAMES)
        }
    }

    /** `(a, b) =` at [step] */
    private fun isTuple(step: Int): Boolean {
        return b.rawLookup(step) == T.LPAREN && closing(step)?.let { b.rawLookup(after(it)) } == T.ASSIGN
    }

    private fun items(close: IElementType) {
        advance()
        within(
            Context(
                parentheses = true,
                switch = context.switch,
            ),
        ) { commaSeparated(close, T.COMMA) { argument(::command) } }
        expect(close, "'$close'")
    }

    private fun labeledStatement() {
        val m = mark()
        repeat(2) { advance() }
        if (!at(T.RBRACE) && !b.eof()) statement()
        m.done(E.LABELED_STATEMENT)
    }

    private fun lambda() {
        val m = mark()
        lambdaParameters()
        expect(T.ARROW, "'->'")
        when {
            at(T.LBRACE) && !isClosureHeader(after(here())) -> block()
            else -> command()
        }
        m.done(E.LAMBDA)
        last = E.LAMBDA
    }

    private fun lambdaParameters() {
        if (at(T.LPAREN)) return parameterList()
        val m = mark()
        parameter()
        m.done(E.PARAMETER_LIST)
    }

    /** `[a, b]`, `[a: b]` or `[:]` */
    private fun list() {
        val m = mark()
        val isEmptyMap = la(1) == T.COLON
        if (isEmptyMap) advance()
        items(T.RBRACK)
        m.done(E.EXPRESSION)
        last = E.EXPRESSION
    }

    private fun member() {
        nested {
            when {
                eat(T.SEMI) -> return
                at(T.LBRACE) -> block()
                at(T.kw("static")) && la(1) == T.LBRACE -> plainStatement {
                    advance()
                    block()
                }
                atMember() -> declaration(E.FIELD)
                else -> return
            }
            endStatement()
        }
    }

    /** `(…) throws A { … }` after the name of the method at [m]. */
    private fun method(m: PsiBuilder.Marker) {
        if (at(T.LPAREN)) parameterList()
        if (at(T.kw("throws"))) types(E.TYPE_LIST)
        if (at(T.kw("default")) && !onNewLine()) {
            advance()
            expression()
        }
        if (at(T.LBRACE)) block()
        m.done(E.METHOD)
    }

    /** Whether there was a modifier or an annotation. */
    @IgnorableReturnValue
    private fun modifiers(): Boolean {
        if (!atModifier()) return false
        val m = mark()
        while (atModifier()) {
            when {
                at(T.AT) -> annotation()
                else -> advance()
            }
        }
        m.done(E.MODIFIERS)
        return true
    }

    /** The value after the label at [m]. */
    private fun namedValue(m: PsiBuilder.Marker) {
        m.done(E.ARGUMENT_LABEL)
        val argument = m.precede()
        advance()
        expression()
        argument.done(E.NAMED_ARGUMENT)
    }

    /** An expression without binary operator. Gives false when it has a prefix, which makes it a node of its own. */
    @IgnorableReturnValue
    private fun operand(): Boolean {
        val from = b.currentOffset
        while (true) {
            if (atAny(PREFIX)) {
                advance()
                continue
            }
            if (castEnd() == null) break
            advance()
            type()
            advance()
        }
        val isPlain = b.currentOffset == from
        val m = mark()
        val hasAtom = atom()
        if (!hasAtom) b.error("Expression expected")
        suffixes(m).drop()
        return isPlain
    }

    /** `A a = b`, `a`, or `A | B a` in a `catch` */
    private fun parameter() {
        val m = mark()
        modifiers()
        val type = afterType()
        if (type != null && (isNameAt(type.end) || isIn(
            type.end,
            TokenSet.create(T.ELLIPSIS, T.op("|")),
        ))) {
            do type() while (eat(T.op("|")))
        }
        eat(T.ELLIPSIS)
        expectName()
        if (eat(T.ASSIGN)) command()
        m.done(E.PARAMETER)
    }

    private fun parameterList() {
        val m = mark()
        advance()
        within(
            Context(),
        ) { commaSeparated(T.RPAREN, T.COMMA) { parameter() } }
        expect(T.RPAREN, "')'")
        m.done(E.PARAMETER_LIST)
    }

    /** `(a)`, or the `(a, b)` of an assignment. */
    private fun parentheses() {
        val m = mark()
        advance()
        var type = E.PARENTHESES
        within(
            Context(
                parentheses = true,
                switch = context.switch,
            ),
        ) {
            command()
            while (eat(T.COMMA)) {
                command()
                type = E.EXPRESSION
            }
        }
        expect(T.RPAREN, "')'")
        m.done(type)
        last = type
    }

    private fun parseCommand() {
        var m = mark()
        within(
            context.copy(closureOnNewLine = true),
        ) { parseExpression() }
        while (true) {
            // after a call, a name is a member: `id('a') version '1'`
            if (last != E.CALL) {
                if (last.let { it == null || it !in CALLABLE } || !atArgument()) break
                commandArguments()
                m = finish(m, E.CALL)
            }
            if (onNewLine() || !atAny(T.PLAIN_NAMES)) break
            advance()
            m = finish(m, E.MEMBER)
            m = suffixes(m)
        }
        m.drop()
    }

    private fun parseExpression() {
        val whole = mark()
        val m = mark()
        var isPlain = operand()
        while (atOperator()) {
            isPlain = false
            context = context.copy(closureOnNewLine = false)
            when {
                atAny(TYPE_OPERATORS) -> typeOperator()
                eat(T.QUESTION) -> {
                    expression()
                    expect(T.COLON, "':'")
                    operand()
                }
                else -> {
                    shiftOrOperator()
                    operand()
                }
            }
        }
        val expression = if (isPlain) m else finish(m, E.EXPRESSION)
        expression.drop()
        if (!atAny(ASSIGNMENTS)) return whole.drop()
        advance()
        command()
        finish(whole, E.ASSIGNMENT).drop()
    }

    private fun parseStatement() {
        when {
            at(T.LBRACE) && !startsWithClosure() -> block()
            at(T.kw("for")) -> forStatement()
            at(T.kw("try")) -> tryStatement()
            la(1) == T.COLON && atAny(T.PLAIN_NAMES) -> labeledStatement()
            at(T.kw("if")) -> plainStatement(::ifStatement)
            at(T.kw("while")) -> plainStatement(::whileStatement)
            at(T.kw("do")) -> plainStatement(::doStatement)
            at(T.kw("assert")) -> plainStatement(::assertStatement)
            at(T.kw("return")) || at(T.kw("throw")) || atYield() -> plainStatement(::valueStatement)
            at(T.kw("break")) || at(T.kw("continue")) -> plainStatement {
                advance()
                if (!endsHere()) expectName()
            }
            at(T.kw("synchronized")) && la(1) == T.LPAREN -> plainStatement {
                advance()
                condition()
                block()
            }
            atDeclaration() -> declaration()
            else -> command()
        }
    }

    private fun plainStatement(parse: () -> Unit) {
        val m = mark()
        parse()
        m.done(E.STATEMENT)
    }

    private fun read(type: IElementType) {
        leaf(type)
        last = type
    }

    /** `<<`, `>>` and `>>>` are more than one token. */
    private fun shiftOrOperator() {
        val type = b.tokenType
        advance()
        if (type == T.LT || type == T.GT) repeat(
            2,
        ) { if (at(T.LT) || at(T.GT)) advance() }
    }

    /** At `{ a -> b }` or `{ a }()`, not at a block. */
    private fun startsWithClosure(): Boolean {
        val step = here()
        if (isClosureHeader(after(step))) return true
        val next = after(closing(step) ?: return false)
        return isIn(next, DOTS) || (b.rawLookup(next) == T.LPAREN && !breaksBefore(next))
    }

    private fun statement() {
        nested { parseStatement() }
    }

    private fun statements(ends: () -> Boolean) {
        repeated(
            ends,
        ) {
            if (!eat(T.SEMI)) {
                statement()
                endStatement()
            }
        }
    }

    /** What follows an expression that starts at [from]: `.a`, `(b)`, `{ … }`, `[c]`, `++`. */
    private fun suffixes(from: PsiBuilder.Marker): PsiBuilder.Marker {
        var m = from
        while (true) {
            m = when {
                atAny(DOTS) -> {
                    advance()
                    val type = suffixName()
                    finish(m, type)
                }
                at(T.LPAREN) && !onNewLine() && !atLambda() -> {
                    arguments(T.RPAREN)
                    last = E.CALL
                    closures()
                    finish(m, E.CALL)
                }
                takesClosure() -> {
                    closures()
                    finish(m, E.CALL)
                }
                (at(T.LBRACK) || atSafeIndex()) && !onNewLine() -> {
                    eat(T.QUESTION)
                    arguments(T.RBRACK)
                    finish(m, E.EXPRESSION)
                }
                atAny(POSTFIX) && !onNewLine() -> {
                    advance()
                    finish(m, E.EXPRESSION)
                }
                else -> return m
            }
        }
    }

    /** The name after a dot. `a.@b`, `a.(b)` and `a."$b"` have no name to follow. */
    private fun suffixName(): IElementType {
        val isAttribute = eat(T.AT)
        if (at(T.LT)) typeArguments()
        when {
            atAny(T.MEMBER_NAMES) -> advance()
            at(T.GSTRING_BEGIN) -> template()
            at(T.LBRACE) -> block()
            at(T.LPAREN) -> parentheses()
            else -> b.error("Name expected")
        }
        return if (isAttribute) E.EXPRESSION else E.MEMBER
    }

    private fun switch() {
        val m = mark()
        advance()
        condition()
        if (expect(T.LBRACE, "'{'")) {
            repeated(
                { at(T.RBRACE) },
                "'case' expected",
            ) { if (atCase()) case() }
            expect(T.RBRACE, "'}'")
        }
        m.done(E.EXPRESSION)
        last = E.EXPRESSION
    }

    private fun takesClosure(): Boolean {
        if (!at(T.LBRACE)) return false
        return !onNewLine() || (context.closureOnNewLine && last.let { it != null && it in REFERENCES })
    }

    /** A string with code. */
    private fun template() {
        val m = mark()
        advance()
        while (true) {
            when {
                at(T.DOLLAR) -> injection()
                !eat(T.GSTRING_TEXT) -> break
            }
        }
        expect(T.GSTRING_END, "End of the string")
        m.done(E.EXPRESSION)
        last = E.EXPRESSION
    }

    private fun tryStatement() {
        val m = mark()
        advance()
        if (at(T.LPAREN)) {
            val header = mark()
            advance()
            repeated(
                { at(T.RPAREN) },
            ) { if (!eat(T.SEMI)) if (atDeclaration()) declaration() else command() }
            expect(T.RPAREN, "')'")
            header.done(E.HEADER)
        }
        block()
        while (at(T.kw("catch"))) catchClause()
        if (eat(T.kw("finally"))) block()
        m.done(E.TRY)
    }

    /** `(a, int b) = c` after the modifiers at [m]. */
    private fun tuple(m: PsiBuilder.Marker) {
        advance()
        commaSeparated(
            T.RPAREN,
            T.COMMA,
        ) {
            val variable = mark()
            if (afterType()?.let { isNameAt(it.end) } == true) type()
            expectName()
            variable.done(E.VARIABLE)
        }
        expect(T.RPAREN, "')'")
        expect(T.ASSIGN, "'='")
        command()
        m.done(E.VARIABLE_DECLARATION)
    }

    private fun type() {
        while (at(T.AT)) annotation()
        when {
            eat(T.QUESTION) -> if (eat(T.kw("extends")) || eat(T.kw("super"))) type()
            atAny(T.PRIMITIVE_SET) -> advance()
            else -> typeName()
        }
        while (at(T.LBRACK) && la(1) == T.RBRACK && !onNewLine()) repeat(2) { advance() }
    }

    private fun typeArguments() {
        val m = mark()
        advance()
        commaSeparated(T.GT, T.COMMA) { nested { type() } }
        expect(T.GT, "'>'")
        m.done(E.TYPE_LIST)
    }

    /** A method or variables, after the modifiers at [m]. */
    private fun typedDeclaration(
        m: PsiBuilder.Marker,
        variable: IElementType,
        hasModifiers: Boolean,
    ) {
        if (at(T.LT)) typeParameters()
        val hasType = afterType()?.let { isNameAt(it.end) && !breaksBefore(it.end) } == true
        if (hasType) type()
        // the constructor of a record: after a field, the brace on a new line is an initializer
        val isAlone = !hasModifiers && !hasType
        val isShort = variable == E.FIELD && la(1) == T.LBRACE && (isAlone || !lineEndsAfter(0))
        val isMethod = atAny(T.NAMES) && (la(1) == T.LPAREN || isShort)
        if (isMethod) {
            advance()
            method(m)
            return
        }
        do {
            val declared = mark()
            expectName()
            if (eat(T.ASSIGN)) command()
            declared.done(variable)
        } while (eat(T.COMMA))
        m.done(E.VARIABLE_DECLARATION)
    }

    /**
     * `a.b.C<D>`: each part has the parts before it. The `<` after an annotation is not for its name: [hasArguments].
     */
    private fun typeName(hasArguments: Boolean = true) {
        if (!atAny(T.PLAIN_NAMES)) {
            b.error("Type expected")
            return
        }
        var m = mark()
        while (true) {
            advance()
            if (hasArguments && at(T.LT) && afterTypeArguments(here()) != null) typeArguments()
            m = finish(m, E.TYPE)
            if (!at(T.DOT) || !isIn(after(here()), T.PLAIN_NAMES)) break
            advance()
        }
        m.drop()
    }

    private fun typeOperator() {
        val isTest = !at(T.kw("as"))
        advance()
        type()
        val hasName = isTest && atAny(T.PLAIN_NAMES) && !atAny(WORD_OPERATORS) && !onNewLine()
        if (hasName) advance()
    }

    /** `<A, B extends C & D>` */
    private fun typeParameters() {
        val m = mark()
        advance()
        commaSeparated(
            T.GT,
            T.COMMA,
        ) {
            while (at(T.AT)) annotation()
            expectName()
            if (eat(T.kw("extends"))) {
                do type() while (eat(T.op("&")))
            }
        }
        expect(T.GT, "'>'")
        m.done(E.TYPE_LIST)
    }

    /** `extends A, B` */
    private fun types(node: IElementType) {
        val m = mark()
        advance()
        do type() while (eat(T.COMMA))
        m.done(node)
    }

    /** `return a`, `throw a` or `yield a` */
    private fun valueStatement() {
        advance()
        if (!endsHere()) command()
    }

    private fun whileStatement() {
        advance()
        condition()
        body()
    }

    private inline fun within(
        inner: Context,
        parse: () -> Unit,
    ) {
        val outer = context
        context = inner
        parse()
        context = outer
    }

    /** What the code around asks of an expression. */
    private data class Context(
        /** `a` and `{ … }` on the next line are one call. */
        val closureOnNewLine: Boolean = false,
        /** `a -> b` is a lambda: not in a `case`, nor in the parameters of a closure. */
        val lambdas: Boolean = true,
        /** A line break does not end the expression. */
        val parentheses: Boolean = false,
        /** `yield` is a statement. */
        val switch: Boolean = false,
    )

    /** The step [end] after a type, and whether its name starts with a capital letter. */
    private data class TypeAhead(
        val end: Int,
        val isCapital: Boolean,
    )
}

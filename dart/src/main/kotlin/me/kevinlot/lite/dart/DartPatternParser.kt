package me.kevinlot.lite.dart

import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

/** The patterns: `final (a, b) = c`, `case A(:final b) when c`. */
abstract class DartPatternParser : DartTypeParser() {
    protected companion object {
        /** `as` and `when` are the name of a variable only before one of these. */
        val AFTER_VARIABLE = TokenSet.create(
            T.ARROW,
            T.ASSIGN,
            T.COLON,
            T.COMMA,
            T.RBRACE,
            T.RBRACK,
            T.RPAREN,
            T.op("&&"),
            T.op("||"),
        )
        val COMPARISONS = TokenSet.create(
            T.GT,
            T.LT,
            T.op("!="),
            T.op("<="),
            T.op("=="),
        )
        val FINAL_VAR = TokenSet.create(T.kw("final"), T.kw("var"))
        val GROUP_STARTS = TokenSet.create(T.LBRACE, T.LBRACK, T.LPAREN)
    }

    /** An expression without a comparison: a constant of a pattern. */
    protected abstract fun operand()

    /** `case a when b` */
    protected fun guardedPattern() {
        advance()
        pattern()
        if (eatSoft("when")) within(
            context.copy(closures = false),
        ) { expression() }
    }

    /** At `(a, b) = c`. */
    protected fun isPatternAssignment(): Boolean {
        return afterDestructuring(here())?.let(b::rawLookup) == T.ASSIGN
    }

    /** At `final (a, b) = c`, or in a `for` at `final (a, b) in c`. */
    protected fun isPatternDeclaration(): Boolean {
        val step = afterMetadata(here())
        return isIn(step, FINAL_VAR)
            && afterDestructuring(after(step))?.let { isIn(
                it,
                TokenSet.create(T.ASSIGN, T.kw("in")),
            ) } == true
    }

    protected fun pattern(): Unit {
        nested {
            var m = mark()
            alternative()
            while (eat(T.op("||"))) {
                alternative()
                m = finish(m, E.PATTERN)
            }
            m.drop()
        }
    }

    /** After the pattern at [from] that has other ones: a list, a map, a record or an object. */
    private fun afterDestructuring(from: Int): Int? {
        val path = if (b.rawLookup(from) == T.IDENT) afterPath(from) else from
        val open = afterAngles(path) ?: path
        if (path != from && b.rawLookup(open) != T.LPAREN) return null
        return closing(open)?.let(::after)
    }

    /** `a && b` */
    private fun alternative() {
        var m = mark()
        comparison()
        while (eat(T.op("&&"))) {
            comparison()
            m = finish(m, E.PATTERN)
        }
        m.drop()
    }

    /** `> a` or `== a`, else a pattern with its suffixes: `a?`, `a!`, `a as B`. */
    private fun comparison() {
        var m = mark()
        if (atAny(COMPARISONS) && !isTypedLiteral()) {
            val isGreater = at(T.GT)
            advance()
            if (isGreater) eat(T.ASSIGN)
            operand()
            m.done(E.PATTERN)
            return
        }
        primary()
        while (true) {
            when {
                atWord("as") -> {
                    softWord()
                    type()
                }
                at(T.EXCLAMATION) || at(T.QUESTION) -> advance()
                else -> break
            }
            m = finish(m, E.PATTERN)
        }
        m.drop()
    }

    /** `:a`, `a: b` or `b` */
    private fun field(): Boolean {
        if (eat(T.COLON)) return true
        if (!at(T.IDENT) || b.rawLookup(after(here())) != T.COLON) return false
        name()
        advance()
        return true
    }

    /** The patterns up to `)`. Gives whether they are those of a record: a name or a comma makes one. */
    @IgnorableReturnValue
    private fun fields(isRecord: Boolean): Boolean {
        var hasFields = isRecord
        commaSeparated(
            T.RPAREN,
            T.COMMA,
        ) {
            val m = mark()
            if (field()) hasFields = true
            pattern()
            if (at(T.COMMA)) hasFields = true
            if (hasFields) m.done(E.PATTERN_FIELD) else m.drop()
        }
        expect(T.RPAREN, "')'")
        return hasFields
    }

    /** At `<A>[`, not at `< a`. */
    private fun isTypedLiteral(): Boolean {
        return afterAngles(here())?.let { isIn(it, GROUP_STARTS) } == true
    }

    private fun isVariableName(step: Int): Boolean {
        val isOperator = isWord(step, "as") || isWord(step, "when")
        return b.rawLookup(step) == T.IDENT && (!isOperator || isIn(after(step), AFTER_VARIABLE))
    }

    private fun listPattern() {
        val m = mark()
        if (at(T.LT)) typeArguments()
        advance()
        commaSeparated(
            T.RBRACK,
            T.COMMA,
        ) {
            val element = mark()
            if (!rest()) pattern()
            element.done(E.LIST_PATTERN_ELEMENT)
        }
        expect(T.RBRACK, "']'")
        m.done(E.LIST_PATTERN)
    }

    private fun mapPattern() {
        val m = mark()
        if (at(T.LT)) typeArguments()
        advance()
        commaSeparated(
            T.RBRACE,
            T.COMMA,
        ) {
            val entry = mark()
            if (!rest()) {
                within(Context()) { expression() }
                expect(T.COLON, "':'")
                pattern()
            }
            entry.done(E.MAP_PATTERN_ENTRY)
        }
        expect(T.RBRACE, "'}'")
        m.done(E.MAP_PATTERN)
    }

    private fun primary() {
        val start = here()
        val group = afterAngles(start) ?: start
        when {
            atAny(FINAL_VAR) || afterType(start)?.let(::isVariableName) == true -> variable()
            at(T.LPAREN) -> recordPattern()
            b.rawLookup(group) == T.LBRACE -> mapPattern()
            b.rawLookup(group) == T.LBRACK -> listPattern()
            at(T.IDENT) && afterDestructuring(start) != null -> {
                val m = mark()
                path()
                if (at(T.LT)) typeArguments()
                advance()
                fields(isRecord = true)
                m.done(E.OBJECT_PATTERN)
            }
            context.declares && at(T.IDENT) -> variable()
            else -> {
                val m = mark()
                within(
                    context.copy(closures = false),
                ) { operand() }
                m.done(E.CONSTANT_PATTERN)
            }
        }
    }

    /** `(a, b: c)`, or `(a)` around one pattern. */
    private fun recordPattern() {
        val m = mark()
        advance()
        val isRecord = fields(isRecord = at(T.RPAREN))
        m.done(if (isRecord) E.RECORD_PATTERN else E.PATTERN)
    }

    /** `...` or `...a` */
    private fun rest(): Boolean {
        if (!at(T.op("..."))) return false
        val m = mark()
        advance()
        if (!at(T.COMMA) && !at(T.RBRACE) && !at(T.RBRACK)) pattern()
        m.done(E.REST_PATTERN)
        return true
    }

    /** `var a`, `final A a`, `A a`, or `a` alone in a declaration. */
    private fun variable() {
        val m = mark()
        if (atAny(FINAL_VAR)) advance()
        if (afterType(here())?.let(::isVariableName) == true) type()
        componentName()
        m.done(E.VARIABLE_PATTERN)
    }
}

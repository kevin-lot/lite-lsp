package me.kevinlot.lite.python.parser

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.python.lexer.PyTokens as T
import me.kevinlot.lite.python.parser.PyElementTypes as E

/**
 * Partial, tolerant Python parser, after the language reference (3.15). The column of the first token of a line gives its block.
 * Navigation reads the declarations, the scopes, the imports and the expressions. The other statements have a common node.
 */
class PyParser : PyPatternParser() {
    private companion object {
        const val TAB = 8

        val IMPORTS = TokenSet.create(T.kw("import"), T.kw("from"))
    }

    private var lineColumn = -1

    override fun file() {
        repeated({ false }) { statement() }
    }

    /** The value after a `=`, or one more target when another `=` follows. */
    private fun assignedValue() {
        val value = mark()
        required { expressionList() }
        if (ended() || !at(T.EQ)) return value.drop()
        rollback(value)
        required { targets() }
    }

    /** `a = b = 1`, `a: int = 1`, `a: int`, `a += 1`, or an expression alone. */
    private fun assignmentOrExpression() {
        var m = mark()
        val found = expressionList()
        if (ended() || !(at(T.EQ) || at(T.COLON) || atAny(T.AUGMENTED))) {
            return if (found) m.done(E.STATEMENT) else m.drop()
        }
        if (atAny(T.AUGMENTED)) {
            advance()
            required { expressionList() }
            return m.done(E.STATEMENT)
        }
        // the names of this side are declarations: read it again as targets
        rollback(m)
        m = mark()
        required { targets() }
        val isAnnotated = atOnLine(T.COLON)
        if (isAnnotated) annotation()
        var isAssigned = false
        while (eat(T.EQ)) {
            isAssigned = true
            assignedValue()
        }
        m.done(if (isAnnotated && !isAssigned) E.TYPE_DECLARATION_STATEMENT else E.ASSIGNMENT_STATEMENT)
    }

    /** At [type], in the same statement: an unfinished line does not go on with the bracket of the next one. */
    private fun atOnLine(type: IElementType): Boolean {
        return at(type) && !ended()
    }

    private fun classDeclaration(
        m: PsiBuilder.Marker,
        column: Int,
    ) {
        advance()
        identifier()
        typeParameters()
        when {
            atOnLine(T.LPAR) -> argumentList()
            else -> mark().done(E.ARGUMENT_LIST)
        }
        suite(column)
        m.done(E.CLASS_DECLARATION)
    }

    /** `if`, `elif`, `else`, `while`, `try`, `except`, `finally`: the clauses of a statement have the same [column]. */
    private fun clause(column: Int) {
        val keyword = b.tokenType
        advance()
        when (keyword) {
            T.kw("if"),
            T.kw("elif"),
            T.kw("while") -> required { test() }
            T.kw("except") -> {
                eat(T.STAR)
                if (!at(T.COLON)) required { expressionList() }
                if (eat(T.kw("as"))) required { target() }
            }
        }
        suite(column)
    }

    private fun clauses(
        column: Int,
        vararg followers: String,
    ) {
        val next = TokenSet.create(*followers.map(T::kw).toTypedArray())
        clause(column)
        while (atAny(next) && column() == column) clause(column)
    }

    /**
     * The indentation of the line of the current token. The scan is done once for each line: a long line can have many
     * statements.
     */
    private fun column(): Int {
        if (lineColumn >= 0 && !onNewLine()) return lineColumn
        b.tokenType // skips the trivia
        val text = b.originalText
        var i = b.currentOffset
        while (i > 0 && text[i - 1] != '\n') i--
        lineColumn = 0
        while (i < b.currentOffset) {
            when (text[i++]) {
                '\t' -> lineColumn += TAB - lineColumn % TAB
                '\u000C' -> lineColumn = 0
                else -> lineColumn++
            }
        }
        return lineColumn
    }

    private inline fun compound(content: () -> Unit) {
        val m = mark()
        content()
        m.done(E.STATEMENT)
    }

    private fun declaration(
        m: PsiBuilder.Marker,
        column: Int,
    ): Boolean {
        when {
            at(T.kw("class")) -> classDeclaration(m, column)
            at(T.kw("def")) || (at(T.kw("async")) && la(1) == T.kw("def")) -> functionDeclaration(m, column)
            else -> return false
        }
        return true
    }

    /** `@a.b(c)` lines, then the declaration that has them. */
    private fun decorated(column: Int) {
        val m = mark()
        val list = mark()
        while (at(T.AT)) {
            val decorator = mark()
            advance()
            required { test() }
            decorator.done(E.DECORATOR_CALL)
            skipTo()
        }
        list.done(E.DECORATOR_LIST)
        if (!declaration(m, column)) {
            b.error("'def' or 'class' expected")
            m.drop()
        }
    }

    private fun forStatement(column: Int) {
        val m = mark()
        advance()
        required { targets() }
        expect(T.kw("in"), "'in'")
        required { expressionList() }
        suite(column)
        m.done(E.FOR_PART)
        if (at(T.kw("else")) && column() == column) clause(column)
    }

    private fun functionDeclaration(
        m: PsiBuilder.Marker,
        column: Int,
    ) {
        if (at(T.kw("async"))) advance()
        advance()
        identifier()
        typeParameters()
        val list = mark()
        when {
            atOnLine(T.LPAR) -> inBrackets(
                T.RPAR,
            ) { parameterList(T.RPAR, annotated = true) }
            else -> b.error("'(' expected")
        }
        list.done(E.PARAMETER_LIST)
        if (atOnLine(T.op("->"))) annotation()
        suite(column)
        m.done(E.FUNCTION_DECLARATION)
    }

    private fun importElement(): Boolean {
        val m = mark()
        if (!dottedName()) {
            m.drop()
            return false
        }
        if (eat(T.kw("as"))) required { target() }
        m.done(E.IMPORT_ELEMENT)
        return true
    }

    /** `import a.b as c, d`, `from ..a import b as c`, `from a import (b, c)`, `from a import *` */
    private fun importStatement() {
        val m = mark()
        eatWord("lazy")
        val isFrom = at(T.kw("from"))
        advance()
        if (isFrom) {
            while (eat(T.DOT)) {}
            dottedName()
            expect(T.kw("import"), "'import'")
        }
        when {
            isFrom && atOnLine(T.STAR) -> leaf(E.STAR_IMPORT_ELEMENT)
            isFrom && atOnLine(T.LPAR) -> bracketed(T.RPAR) { importElement() }
            else -> {
                do {
                    required { importElement() }
                } while (eat(T.COMMA))
            }
        }
        m.done(if (isFrom) E.FROM_IMPORT_STATEMENT else E.IMPORT_STATEMENT)
    }

    private fun isLazyImport(): Boolean {
        return atWord("lazy") && !lineEndsAfter(0) && la(1).let { it != null && it in IMPORTS }
    }

    /** `match` is a name, unless a subject and a `:` follow it at the end of the line. */
    private fun isMatch(): Boolean {
        if (!atWord("match")) return false
        val m = mark()
        advance()
        val found = !ended() && expressionList() && !ended() && at(T.COLON) && lineEndsAfter(0)
        rollback(m)
        return found
    }

    /** `type A = …`, `type A[T] = …` */
    private fun isTypeAlias(): Boolean {
        if (!atWord("type") || lineEndsAfter(0)) return false
        return la(1) == T.IDENTIFIER && la(2).let { it == T.EQ || it == T.LBRACKET }
    }

    private fun keywordStatement(column: Int) {
        val m = mark()
        if (declaration(m, column)) return
        m.drop()
        when (b.tokenType) {
            T.kw("async") -> {
                compound {
                    advance()
                    when {
                        at(T.kw("for")) -> forStatement(column)
                        at(T.kw("with")) -> withStatement(column)
                    }
                }
            }
            T.kw("if") -> compound { clauses(column, "elif", "else") }
            T.kw("while") -> compound { clauses(column, "else") }
            T.kw("try") -> compound { clauses(column, "except", "else", "finally") }
            T.kw("for") -> compound { forStatement(column) }
            T.kw("with") -> compound { withStatement(column) }
            T.kw("return"),
            T.kw("raise"),
            T.kw("assert"),
            T.kw("del"),
            T.kw("global"),
            T.kw("nonlocal"),
            T.kw("pass"),
            T.kw("break"),
            T.kw("continue") -> simpleStatement()
            else -> assignmentOrExpression()
        }
    }

    private fun matchStatement(column: Int) {
        soft()
        required { expressionList() }
        expect(T.COLON, "':'")
        repeated(
            { column() <= column },
        ) {
            if (!atWord("case")) return@repeated statement()
            val m = mark()
            val caseColumn = column()
            soft()
            patterns()
            if (eat(T.kw("if"))) required { test() }
            suite(caseColumn)
            m.done(E.STATEMENT)
        }
    }

    /** A statement on one line: `return a`, `raise a from b`, `assert a, b`, `del a`, `global a`, `pass`… */
    private fun simpleStatement() {
        val m = mark()
        val keyword = b.tokenType
        advance()
        when (keyword) {
            T.kw("return"),
            T.kw("raise"),
            T.kw("assert"),
            T.kw("del") -> {
                if (!ended()) expressionList()
                if (eat(T.kw("from"))) required { test() }
            }
            T.kw("global"),
            T.kw("nonlocal") -> {
                do {
                    required { target() }
                } while (eat(T.COMMA))
            }
        }
        m.done(E.STATEMENT)
    }

    private fun statement() {
        startStatement()
        nested {
            val column = column()
            when {
                at(T.AT) -> decorated(column)
                atAny(IMPORTS) || isLazyImport() -> importStatement()
                isMatch() -> compound { matchStatement(column) }
                isTypeAlias() -> typeAlias()
                else -> keywordStatement(column)
            }
            skipTo()
            eat(T.SEMICOLON)
        }
    }

    /** `:` and the statements on the same line, or the lines that are more to the right than [column]. */
    private fun suite(column: Int) {
        if (!eat(T.COLON)) {
            skipTo(T.COLON)
            expect(T.COLON, "':'")
        }
        val m = mark()
        when {
            !onNewLine() -> repeated({ onNewLine() }) { statement() }
            column() > column -> repeated({ column() <= column }) { statement() }
            else -> b.error("Indented block expected")
        }
        m.done(E.STATEMENT_LIST)
    }

    private fun typeAlias() {
        val m = mark()
        soft()
        leaf(E.TARGET_EXPRESSION)
        typeParameters()
        expect(T.EQ, "'='")
        required { test() }
        m.done(E.STATEMENT)
    }

    /** `[T: int = str, *Ts, **P]` */
    private fun typeParameters() {
        if (!atOnLine(T.LBRACKET)) return
        val list = mark()
        bracketed(
            T.RBRACKET,
        ) {
            val m = mark()
            if (atAny(STARS)) advance()
            identifier()
            if (eat(T.COLON)) required { test() }
            if (eat(T.EQ)) required { item() }
            m.done(E.TYPE_PARAMETER)
            true
        }
        list.done(E.TYPE_PARAMETER_LIST)
    }

    private fun withItem(): Boolean {
        val m = mark()
        if (!test()) {
            m.drop()
            return false
        }
        if (eat(T.kw("as"))) required { target() }
        m.done(E.WITH_ITEM)
        return true
    }

    /**
     * `with a as b, c:`, `with (a as b, c):`. The brackets can also start the first expression: `with (a or b).c():`.
     */
    private fun withStatement(column: Int) {
        advance()
        val m = mark()
        val hasBrackets = at(T.LPAR) && bracketed(T.RPAR) { withItem() } && at(T.COLON)
        when {
            hasBrackets -> m.drop()
            else -> {
                rollback(m)
                do {
                    required { withItem() }
                } while (eat(T.COMMA))
            }
        }
        suite(column)
    }
}

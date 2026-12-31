package me.kevinlot.lite.scala

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.scala.ScalaElementTypes as E
import me.kevinlot.lite.scala.ScalaTokens as T

class ScalaElementType(
    debugName: String,
) : IElementType(
    debugName,
    ScalaLanguage,
)

/**
 * Tolerant recursive descent for Scala 2 and common Scala 3. Line breaks end a statement as in the language. A Scala 3
 * indentation region is a block, until a line indented less. What a statement leaves is the next statement.
 */
class ScalaParser : LiteParser(
    comments = T.COMMENTS,
    name = T.IDENT,
    softKeyword = T.SOFT_KEYWORD,
) {
    private companion object {
        const val CAPTURES = "^"
        const val CONTEXT_ARROW = "?=>"

        const val GROUP_LOOKAHEAD = 400
        const val LINE_LOOKAHEAD = 400
        const val UNIMPLEMENTED = "???"
        val BOUNDS = TokenSet.create(
            T.COLON,
            T.LOWER_BOUND,
            T.UPPER_BOUND,
            T.VIEW_BOUND,
        )
        val CLOSERS = TokenSet.create(T.RBRACE, T.RBRACKET, T.RPAREN)
        val CONTINUATIONS = TokenSet.create(
            T.ARROW,
            T.ASSIGN,
            T.COLON,
            T.COMMA,
            T.DOT,
            T.HASH,
            T.LARROW,
            T.LBRACKET,
            T.LOWER_BOUND,
            T.RBRACE,
            T.RBRACKET,
            T.RPAREN,
            T.SEMI,
            T.UPPER_BOUND,
            T.VIEW_BOUND,
            T.kw("catch"),
            T.kw("else"),
            T.kw("extends"),
            T.kw("finally"),
            T.kw("forSome"),
            T.kw("match"),
            T.kw("with"),
            T.kw("yield"),
        )
        val DEFINITION_KEYWORDS = TokenSet.create(
            T.kw("class"),
            T.kw("def"),
            T.kw("object"),
            T.kw("trait"),
            T.kw("type"),
            T.kw("val"),
            T.kw("var"),
        )
        val DEFINITION_WORDS = setOf(
            "enum",
            "given",
            "infix",
            "inline",
            "opaque",
            "open",
            "transparent",
        )
        val END_TARGETS = TokenSet.create(
            T.IDENT,
            T.kw("for"),
            T.kw("if"),
            T.kw("match"),
            T.kw("new"),
            T.kw("this"),
            T.kw("try"),
            T.kw("val"),
            T.kw("while"),
        )
        val LITERALS = TokenSet.create(
            T.CHAR,
            T.NUMBER,
            T.STRING,
            T.SYMBOL,
            T.kw("false"),
            T.kw("null"),
            T.kw("true"),
        )
        val EXPR_STARTS = TokenSet.orSet(
            LITERALS,
            TokenSet.create(
                T.IDENT,
                T.INTERPOLATOR,
                T.LBRACE,
                T.LPAREN,
                T.OP,
                T.QUOTE,
                T.UNDERSCORE,
                T.kw("do"),
                T.kw("for"),
                T.kw("if"),
                T.kw("implicit"),
                T.kw("new"),
                T.kw("return"),
                T.kw("super"),
                T.kw("this"),
                T.kw("throw"),
                T.kw("try"),
                T.kw("while"),
            ),
        )
        val EXTENSION_FOLLOWERS = TokenSet.create(
            T.LBRACE,
            T.LBRACKET,
            T.LPAREN,
            T.kw("def"),
            T.kw("private"),
            T.kw("protected"),
        )
        val GROUP_OPENERS = TokenSet.create(T.LBRACKET, T.LPAREN)
        val MEMBER_KEYWORDS = TokenSet.create(
            T.kw("super"),
            T.kw("this"),
            T.kw("type"),
        )
        val MODIFIERS = TokenSet.create(
            T.kw("abstract"),
            T.kw("final"),
            T.kw("implicit"),
            T.kw("lazy"),
            T.kw("override"),
            T.kw("private"),
            T.kw("protected"),
            T.kw("sealed"),
        )
        val PARAM_NAME_FOLLOWERS = TokenSet.create(T.ASSIGN, T.COLON, T.COMMA, T.RPAREN)
        val PARAM_SOFT_MODIFIERS = setOf("erased", "inline", "using")
        val PREFIX_OPERATORS = setOf("!", "+", "-", "~")
        val REFINEMENT_FOLLOWERS = TokenSet.create(T.ASSIGN, T.COMMA, T.RBRACKET, T.RPAREN)
        val SOFT_MODIFIERS = setOf(
            "infix",
            "inline",
            "opaque",
            "open",
            "transparent",
        )
        val STABLE_ID_FOLLOWERS = TokenSet.create(T.DOT, T.LBRACKET, T.LPAREN)
        val VARIABLE_FOLLOWERS = TokenSet.create(
            T.ASSIGN,
            T.COLON,
            T.COMMA,
            T.RBRACE,
            T.SEMI,
        )
    }

    // What the enclosing constructs ask of the code at the cursor: saved and restored around each nested one.
    private var groups = 0 // open `(` and `[` around the cursor: line breaks do not end an expression inside them

    private var typeGroups = 0 // open `(` and `[` of a type: a `{` there is a refinement
    private var noLambda = false // in a case guard: `=>` ends the guard
    private var noFunctionType = false // in a typed pattern or a lambda parameter: `=>` ends the type
    private var noBarType = false // in a typed pattern: `|` separates alternatives
    private var inCondition = false // in `if … then`: `then` is no operator
    private var inEnum = false // directly in an enum body: `case A, B` declares cases
    // offset of a statement that starts directly in `{ }`: a lambda there owns the rest of the block
    private var bracedStatement = -1
    private var statementIndent = 0 // indentation of the line where the current statement starts
    private var regionColumn = -1 // column of the indentation region around the cursor; -1 inside braces

    /** The indentation of each line that the parser asked for, by the offset where the line starts. */
    private val indents = HashMap<Int, Int>()

    /** The offsets where the lines start: a search in the text for each operator of a long line is quadratic. */
    private var lineStarts = IntArray(0)

    private val at: IElementType?
        get() {
            return b.tokenType
        }

    private val text: CharSequence
        get() {
            return b.originalText
        }

    override fun file() {
        indents.clear()
        lineStarts = (listOf(0) + text.indices.filter { text[it] == '\n' }.map { it + 1 }).toIntArray()
        statements { false }
    }

    /** The token after the bracket group opened at lookahead [from], or null when it does not close nearby. */
    private fun afterGroup(from: Int): IElementType? {
        return groupEnd(from)?.let { la(it + 1) }
    }

    /** The token after the consecutive bracket groups that start at lookahead [from]. */
    private fun afterGroups(from: Int): IElementType? {
        val end = generateSequence(
            groupEnd(from),
        ) { last -> groupEnd(last + 1).takeIf { la(last + 1) in GROUP_OPENERS } }
            .lastOrNull()
        return end?.let { la(it + 1) }
    }

    private fun alternatives() {
        typedPattern()
        while (atOp("|")) {
            advance()
            typedPattern()
        }
    }

    @IgnorableReturnValue
    private fun annotatedType(): Boolean {
        if (!simpleType()) return false
        if (eatOp(CAPTURES) && at(T.LBRACE) && !onNewLine()) skipGroup()
        while (at(T.AT) && !newlineBefore()) annotation()
        return true
    }

    private fun annotation() {
        val m = mark()
        advance()
        simpleType()
        while (at(T.LPAREN) && !onNewLine()) args()
        m.done(E.ANNOTATION)
    }

    private fun anyExpr() {
        when (at) {
            kw("if") -> ifExpr()
            kw("while") -> whileExpr()
            kw("do") -> doWhile()
            kw("for") -> forExpr()
            kw("try") -> tryExpr()
            kw("throw") -> {
                val m = mark()
                advance()
                expr()
                m.done(E.THROW)
            }
            kw("return") -> {
                val m = mark()
                advance()
                if (!atExprEnd()) expr()
                m.done(E.RETURN)
            }
            else -> if (!lambda()) operatorExpr()
        }
    }

    private fun anyPattern() {
        val m = mark()
        alternatives()
        m.done(E.PATTERN)
    }

    private fun anyType(): Boolean {
        val m = mark()
        if (at(T.ARROW)) {
            advance()
            type()
            m.done(E.COMPOUND_TYPE)
            return true
        }
        if (at(T.LBRACKET)) {
            skipGroup()
            eatFunctionArrow()
            type()
            m.done(E.COMPOUND_TYPE)
            return true
        }
        if (!infixType()) {
            m.drop()
            return false
        }
        if (noFunctionType || !eatFunctionArrow()) {
            m.drop()
            return true
        }
        type()
        m.done(E.COMPOUND_TYPE)
        return true
    }

    private fun args() {
        val m = mark()
        advance()
        grouped {
            if (atWord("using") && la(1) in EXPR_STARTS) soft()
            commaSeparated(T.RPAREN, ::argument)
        }
        expect(T.RPAREN, "')'")
        m.done(E.ARGS)
    }

    private fun argument() {
        if (!(at(T.IDENT) && la(1) == T.ASSIGN)) return expr()
        val m = mark()
        advance()
        advance()
        expr()
        m.done(E.NAMED_ARG)
    }

    /** `x: T`, `xs: _*`, `x: @unchecked`. */
    private fun ascription() {
        if (at(T.UNDERSCORE) && la(1) == T.OP) {
            advance()
            advance()
            return
        }
        if (at(T.AT)) {
            while (at(T.AT)) annotation()
            return
        }
        if (!type()) b.error("Type expected")
    }

    /** A plain name that starts in lower case binds a variable; `Name`, `` `name` `` and `a.b` refer to a value. */
    private fun atBinding(): Boolean {
        val first = b
            .tokenText
            ?.firstOrNull()
            ?: return false
        return at(T.IDENT) && (first.isLowerCase() || first == '_') && la(1) !in STABLE_ID_FOLLOWERS
    }

    private fun atCaseClause(): Boolean {
        return at(kw("case")) && la(1) != kw("class") && la(1) != kw("object")
    }

    private fun atDefinition(): Boolean {
        return when {
            at(T.AT) -> true
            at(kw("implicit")) -> !startsImplicitLambda()
            at(kw("case")) -> la(1) == kw("class") || la(1) == kw("object")
            at in MODIFIERS || at in DEFINITION_KEYWORDS -> true
            else -> atSoftModifier() || atEnum() || atGiven() || atExtension()
        }
    }

    private fun atEndMarker(): Boolean {
        return atWord("end") && !newlineAfter() && la(1) in END_TARGETS && lineEndsAfter(1)
    }

    private fun atEnum(): Boolean {
        return atWord("enum") && la(1) == T.IDENT && !newlineAfter()
    }

    private fun atExprEnd(): Boolean {
        return b.eof() || at !in EXPR_STARTS || newlineBefore()
    }

    private fun atExtension(): Boolean {
        if (!atWord("extension")) return false
        val next = la(1)
        return (next == T.LPAREN || next == T.LBRACKET) && afterGroup(1) in EXTENSION_FOLLOWERS
    }

    private fun atGiven(): Boolean {
        if (!atWord("given") || newlineAfter()) return false
        val next = la(1)
        return next == T.IDENT
            || next == T.LBRACKET
            || (next == T.LPAREN && wordAhead(2) == "using" && afterGroup(1) == T.COLON)
    }

    /**
     * A name after a value on its line; a symbolic operator may also open a line, when a space follows it (Scala 3).
     */
    private fun atInfixOperator(): Boolean {
        if (!at(T.IDENT) && !at(T.OP)) return false
        if (inCondition && atWord("then")) return false
        if (groups > 0 || !onNewLine()) return true
        return at(T.OP) && isTrivia(1) && !newlineAfter()
    }

    private fun atModifier(): Boolean {
        return when {
            at(kw("case")) -> la(1) == kw("class") || la(1) == kw("object")
            at(kw("implicit")) -> !startsImplicitLambda()
            else -> at(T.AT) || at in MODIFIERS || atSoftModifier()
        }
    }

    private fun atOp(op: String): Boolean {
        return at(T.OP) && b.tokenText == op
    }

    /** A parameter clause may open the line after the previous one. */
    private fun atParamClause(): Boolean {
        return at(T.LPAREN) && !blankLineBefore()
    }

    private fun atParamSoftModifier(): Boolean {
        return at(T.IDENT)
            && b.tokenText in PARAM_SOFT_MODIFIERS
            && la(1) != T.COLON
            && la(1) != T.COMMA
            && la(1) != T.RPAREN
    }

    /** `T { type X = … }`: braces inside a type's brackets, or followed by what cannot follow a block. */
    private fun atRefinement(): Boolean {
        return at(T.LBRACE) && (typeGroups > 0 || (!onNewLine() && afterGroup(0) in REFINEMENT_FOLLOWERS))
    }

    private fun atSimpleVariable(): Boolean {
        return (at(T.IDENT) || at(T.OP)) && (la(1) in VARIABLE_FOLLOWERS || newlineAfter())
    }

    private fun atSoftModifier(): Boolean {
        if (!at(T.IDENT) || b.tokenText !in SOFT_MODIFIERS || newlineAfter()) return false
        val next = la(1)
        return next in MODIFIERS
            || next in DEFINITION_KEYWORDS
            || next == kw("case")
            || wordAhead(1)?.let { it in DEFINITION_WORDS } == true
    }

    /** An empty line before the current token; comment lines are not empty. */
    private fun blankLineBefore(): Boolean {
        b.tokenType
        return generateSequence(-1) { it - 1 }
            .takeWhile { isTrivia(it) }
            .any { b.rawLookup(it) == T.WHITE_SPACE && rawText(it).count { c -> c == '\n' } > 1 }
    }

    private fun block() {
        val m = mark()
        advance()
        statements(braced = true) { at(T.RBRACE) }
        expect(T.RBRACE, "'}'")
        m.done(E.BLOCK)
    }

    /** `{ statements }` or `{ case … => … }`. */
    private fun blockExpr() {
        if (la(1) == kw("case") && la(2) != kw("class") && la(2) != kw("object")) return caseBlock()
        block()
    }

    /**
     * What follows `=`, `=>`, `then`, `else`, `do`, `yield`, `try`, `finally`: an indentation region or one expression.
     */
    private fun body() {
        if (startsIndentedBlock()) return indented(E.BLOCK)
        expr()
    }

    private fun bounds() {
        while (at in BOUNDS) {
            advance()
            if (at(T.LBRACE)) skipGroup()
            type()
        }
    }

    private fun caseBlock() {
        val m = mark()
        advance()
        nested {
            while (!b.eof() && !at(T.RBRACE)) {
                if (atCaseClause()) {
                    caseClause(null)
                    continue
                }
                b.error("'case' expected")
                advance()
            }
        }
        expect(T.RBRACE, "'}'")
        m.done(E.BLOCK)
    }

    /**
     * `case pattern [if guard] => statements`; without braces the statements end at a line indented like the one of the
     * `case`, or less.
     */
    private fun caseClause(column: Int?) {
        val m = mark()
        advance()
        pattern()
        if (at(kw("if"))) guard()
        expect(T.ARROW, "'=>'")
        val body = mark()
        statements(
            braced = column == null,
        ) { atCaseClause() || at in CLOSERS || (column != null && onNewLine() && column() <= column) }
        body.done(E.BLOCK)
        m.done(E.CASE_CLAUSE)
    }

    /** Scala 3 clauses without braces: the one at the cursor and those that start lines at its column. */
    private fun caseClauses() {
        nested {
            val column = column()
            val indent = indentOfLine(b.currentOffset)
            caseClause(indent)
            while (atCaseClause() && onNewLine() && column() == column) caseClause(indent)
        }
    }

    private fun catchClause() {
        val m = mark()
        advance()
        when {
            atCaseClause() -> caseClauses()
            else -> expr()
        }
        m.done(E.CATCH)
    }

    /** `class` / `trait` / `object` / `enum` / `package object`, with its parameters, parents and body. */
    private fun classDeclaration(m: PsiBuilder.Marker) {
        val enum = atEnum()
        if (enum) soft()
        if (!enum) advance()
        name()
        if (at(T.LBRACKET)) typeParams()
        if (!onNewLine()) modifiers()
        while (atParamClause()) params()
        if (at(kw("extends"))) extendsClause()
        if (eatWord("derives")) {
            simpleType()
            while (eat(T.COMMA)) simpleType()
        }
        templateBodyOpt(enum)
        m.done(E.CLASS)
    }

    private fun clearExpressionFlags() {
        noLambda = false
        noFunctionType = false
        noBarType = false
        inCondition = false
    }

    private fun column(): Int {
        b.tokenType
        return b.currentOffset - lineStart(b.currentOffset)
    }

    /** Items up to [close], separated by commas; it stops at an item that reads nothing. */
    private inline fun commaSeparated(
        close: IElementType,
        item: () -> Unit,
    ) {
        while (!b.eof() && !at(close)) {
            val before = b.currentOffset
            item()
            if (!eat(T.COMMA) && b.currentOffset == before) break
        }
    }

    @IgnorableReturnValue
    private fun compoundType(): Boolean {
        val m = mark()
        if (!annotatedType()) {
            m.drop()
            return false
        }
        val start = b.currentOffset
        while (at(kw("with")) && startsType(la(1))) {
            advance()
            annotatedType()
        }
        if (atRefinement()) skipGroup()
        if (b.currentOffset == start) {
            m.drop()
            return true
        }
        m.done(E.COMPOUND_TYPE)
        return true
    }

    private fun condition() {
        val m = mark()
        advance()
        grouped { if (!at(T.RPAREN)) expr() }
        expect(T.RPAREN, "')'")
        m.done(E.PAREN)
    }

    /** `(a) && b`, `(a).c`: the parentheses only open the condition, which a keyword will close. */
    private fun conditionContinues(): Boolean {
        val close = groupEnd(0)?.takeIf { at(T.LPAREN) } ?: return false
        if (la(close + 1) == T.DOT) return true
        return opAhead(close + 1)?.let { it !in PREFIX_OPERATORS && it != UNIMPLEMENTED } == true
    }

    /** A condition without parentheses, closed by a keyword. */
    private fun conditionUntil(close: () -> Boolean) {
        if (close()) return
        val outer = inCondition
        inCondition = true
        if (at in EXPR_STARTS) expr()
        inCondition = outer
        val _ = close()
    }

    private fun definition() {
        val m = mark()
        modifiers()
        when {
            at(kw("class")) || at(kw("trait")) || at(kw("object")) || atEnum() -> classDeclaration(m)
            at(kw("val")) || at(kw("var")) -> valDeclaration(m)
            at(kw("def")) -> function(m)
            at(kw("type")) -> typeAlias(m)
            atGiven() -> given(m)
            atExtension() -> extension(m)
            inEnum && at(kw("case")) -> {
                enumCases()
                m.drop()
            }
            else -> m.drop()
        }
    }

    private fun depthChange(t: IElementType?): Int {
        return when (t) {
            T.LPAREN,
            T.LBRACKET,
            T.LBRACE -> 1
            T.RPAREN,
            T.RBRACKET,
            T.RBRACE -> -1
            else -> 0
        }
    }

    private fun doWhile() {
        val m = mark()
        advance()
        body()
        while (eat(T.SEMI)) {}
        if (eat(kw("while")) && at(T.LPAREN)) condition()
        m.done(E.DO_WHILE)
    }

    @IgnorableReturnValue
    private fun eatFunctionArrow(): Boolean {
        if (eat(T.ARROW)) return true
        if (!atOp("?=>") && !atOp("=>>")) return false
        advance()
        return true
    }

    private fun eatOp(op: String): Boolean {
        if (!atOp(op)) return false
        advance()
        return true
    }

    private fun endMarker() {
        val m = mark()
        soft()
        if (at(T.IDENT) && b.tokenText in T.SOFT_KEYWORDS) b.remapCurrentToken(T.SOFT_KEYWORD)
        advance()
        m.done(E.END_MARKER)
    }

    /** `case A, B`, `case C(x: Int) extends E(x)` in an enum. */
    private fun enumCases() {
        advance()
        do {
            val m = mark()
            name()
            if (at(T.LBRACKET)) typeParams()
            while (at(T.LPAREN) && !newlineBefore()) params()
            if (at(kw("extends"))) extendsClause()
            m.done(E.ENUM_CASE)
        } while (eat(T.COMMA))
    }

    /** `pattern <- value`, `pattern = value`, `if guard`. */
    private fun enumerator() {
        if (at(kw("if"))) return guard()
        val m = mark()
        if (!eat(kw("val"))) eat(kw("case"))
        pattern()
        if (eat(T.LARROW) || eat(T.ASSIGN)) expr()
        m.done(E.GENERATOR)
    }

    private fun enumerators(stop: () -> Boolean) {
        repeated(
            stop,
        ) {
            enumerator()
            while (eat(T.SEMI)) {}
        }
    }

    private fun expr() {
        nested { anyExpr() }
    }

    /** `extends A(x) with B with C`, `extends A, B`, `extends { early } with A`. */
    private fun extendsClause() {
        val m = mark()
        advance()
        if (at(T.LBRACE)) templateBody()
        if (!at(kw("with"))) parent()
        while ((at(kw("with")) && la(1) != T.LBRACE && !lineEndsAfter(0)) || at(T.COMMA)) {
            advance()
            parent()
        }
        m.done(E.EXTENDS)
    }

    /** `extension (x: T) def …`, with one definition, a block or an indentation region of them. */
    private fun extension(m: PsiBuilder.Marker) {
        soft()
        while (at(T.LBRACKET) || at(T.LPAREN)) {
            if (at(T.LBRACKET)) typeParams()
            if (at(T.LPAREN)) params()
        }
        when {
            at(T.LBRACE) -> block()
            startsIndentedBlock() -> indented(E.BLOCK)
            else -> statement()
        }
        m.done(E.EXTENSION)
    }

    /** `for (enumerators) body`, `for { enumerators } yield body`, `for enumerators do body`. */
    private fun forExpr() {
        val m = mark()
        advance()
        when {
            at(T.LPAREN) && afterGroup(0) != T.LARROW -> {
                advance()
                grouped { enumerators { at(T.RPAREN) } }
                expect(T.RPAREN, "')'")
            }
            at(T.LBRACE) -> {
                advance()
                nested { enumerators { at(T.RBRACE) } }
                expect(T.RBRACE, "'}'")
            }
            else -> nested { enumerators { at(kw("yield")) || at(kw("do")) || at in CLOSERS } }
        }
        if (!eat(kw("yield"))) eat(kw("do"))
        body()
        m.done(E.FOR)
    }

    private fun function(m: PsiBuilder.Marker) {
        advance()
        if (!eat(T.IDENT) && !eat(T.OP) && !eat(kw("this"))) b.error("Name expected")
        while (at(T.LBRACKET) || atParamClause()) {
            if (at(T.LBRACKET)) typeParams()
            if (at(T.LPAREN)) params()
        }
        if (eat(T.COLON)) type()
        if (eat(T.ASSIGN)) {
            eat(kw("macro"))
            body()
        }
        if (at(T.LBRACE) && !onNewLine()) block()
        m.done(E.FUNCTION)
    }

    /** `given name: Type with …`, `given Type = …`, `given [T](using Ord[T]): Ord[List[T]] with …`. */
    private fun given(m: PsiBuilder.Marker) {
        soft()
        val named = at(T.IDENT) && (la(1) == T.COLON || (la(1) in GROUP_OPENERS && afterGroups(1) == T.COLON))
        if (named) advance()
        while (at(T.LBRACKET) || at(T.LPAREN)) {
            if (at(T.LBRACKET)) typeParams()
            if (at(T.LPAREN)) params()
        }
        if (!eat(T.COLON)) eat(T.ARROW)
        if (at(T.LBRACKET)) {
            typeParams()
            eat(T.ARROW)
        }
        parent()
        if (eat(kw("with"))) givenBody()
        if (eat(T.ASSIGN)) body()
        templateBodyOpt()
        m.done(E.GIVEN)
    }

    private fun givenBody() {
        if (at(T.LBRACE)) return templateBody()
        if (startsIndentedBlock()) indented(E.TEMPLATE_BODY)
    }

    /** Inside `( )` or `[ ]`: line breaks do not count and a guard's `=>` rule is off. */
    private fun <R> grouped(parse: () -> R): R {
        val saved = Saved()
        clearExpressionFlags()
        groups++
        val result = parse()
        saved.restore()
        return result
    }

    private fun groupEnd(from: Int): Int? {
        val tokens = generateSequence(from) { it + 1 }
            .take(GROUP_LOOKAHEAD)
            .map { la(it) }
            .takeWhile { it != null }
        val length = tokens
            .runningFold(0) { depth, t -> depth + depthChange(t) }
            .drop(1)
            .indexOfFirst { it == 0 }
        return (from + length).takeIf { length >= 0 }
    }

    private fun guard() {
        val m = mark()
        advance()
        val outer = noLambda
        noLambda = true
        operatorExpr()
        noLambda = outer
        m.done(E.GUARD)
    }

    /**
     * `if (c) a else b`, `if c then a else b`; in an indentation region, an `else` left of the line of the `if` belongs
     * to an outer one. An `else if` chain is a loop, each `if` in the one before: a long chain is no deep nesting.
     */
    private fun ifExpr() {
        val open = ArrayDeque<PsiBuilder.Marker>()
        while (true) {
            val marker = mark()
            open.addLast(marker)
            val indent = indentOfLine(b.currentOffset)
            advance()
            val scala3 = conditionContinues() || lineHas { b.rawLookup(it) == T.IDENT && rawText(it) == "then" }
            val parenthesized = !scala3 && at(T.LPAREN)
            if (parenthesized) condition()
            if (!parenthesized) conditionUntil { eatWord("then") }
            body()
            if (at(T.SEMI) && la(1) == kw("else")) advance()
            if (!at(kw("else")) || (regionColumn >= 0 && onNewLine() && column() < indent)) break
            advance()
            if (!at(kw("if")) || startsIndentedBlock()) {
                body()
                break
            }
        }
        while (open.isNotEmpty()) open.removeLast().done(E.IF)
    }

    /** `a.b.C`, `a.b._`, `a.b.*`, `a.b.{C, D => E, _}`, `a.b.C as D`, `a.b.given`. */
    private fun importExpr() {
        val m = mark()
        var path = mark()
        if (at(T.IDENT) || at(kw("this")) || at(kw("super"))) leaf(E.REF)
        while (at(T.DOT) && isPathName(la(1)) && wordAhead(1) != "given") {
            advance()
            advance()
            path = finish(path, E.MEMBER)
        }
        path.drop()
        if (eat(T.DOT)) importTail()
        if (eatWord("as") && !eat(T.IDENT)) eat(T.UNDERSCORE)
        m.done(E.IMPORT_EXPR)
    }

    private fun importStatement() {
        val m = mark()
        if (!eat(kw("import"))) soft()
        importExpr()
        while (eat(T.COMMA)) importExpr()
        m.done(E.IMPORT)
    }

    private fun importTail() {
        when {
            at(T.LBRACE) -> selectors()
            at(T.UNDERSCORE) || at(T.OP) -> advance()
            atWord("given") -> soft()
            else -> b.error("Name expected")
        }
    }

    /** The statements of an indentation region: every line that starts at the column of the first one, or deeper. */
    private fun indented(
        type: IElementType,
        enum: Boolean = false,
    ) {
        val m = mark()
        val column = column()
        nested(
            enum = enum,
        ) {
            regionColumn = column
            if (type == E.TEMPLATE_BODY) selfType()
            when {
                type == E.BLOCK && atCaseClause() -> caseClauses()
                else -> while (!b.eof() && at !in CONTINUATIONS && indentedStatement()) {}
            }
        }
        m.done(type)
    }

    private fun indentedArgument() {
        advance()
        if (lambda()) return
        if (startsIndentedBlock()) indented(E.BLOCK)
    }

    /** Reads one statement of the region; false when the region ends after it. */
    private fun indentedStatement(): Boolean {
        val before = b.currentOffset
        statement()
        if (b.currentOffset == before) return false
        val separated = at(T.SEMI)
        while (eat(T.SEMI)) {}
        if (onNewLine()) return !leavesRegion()
        return separated
    }

    private fun indentOfLine(offset: Int): Int {
        val start = lineStart(offset)
        return indents.getOrPut(
            start,
        ) {
            (start until text.length)
                .takeWhile { text[it] == ' ' || text[it] == '\t' }
                .count()
        }
    }

    /** `a op b` and `a op`, left to right: precedence does not matter to scopes. */
    private fun infix() {
        var m = mark()
        prefix()
        while (atInfixOperator()) {
            val alphanumeric = at(T.IDENT)
            val line = indentOfLine(b.currentOffset)
            leaf(E.OP_REF)
            if (at(T.LBRACKET) && !onNewLine()) typeArgs()
            val operand = startsOperand(alphanumeric, line)
            if (operand) prefix()
            val elementType = if (operand) E.INFIX else E.POSTFIX
            m = finish(m, elementType)
        }
        m.drop()
    }

    private fun infixPattern() {
        var m = mark()
        simplePattern()
        while (at(T.OP) && !atOp("|") && !newlineBefore()) {
            leaf(E.OP_REF)
            simplePattern()
            m = finish(m, E.INFIX)
        }
        m.drop()
    }

    /** `A | B`, `A & B`, `A :: B`, `A with B`: only symbolic operators join types. */
    private fun infixType(): Boolean {
        val m = mark()
        if (!compoundType()) {
            m.drop()
            return false
        }
        val start = b.currentOffset
        while (at(T.OP) && !newlineBefore() && !(noBarType && atOp("|")) && startsType(la(1))) {
            advance()
            compoundType()
        }
        if (eat(kw("forSome")) && at(T.LBRACE)) skipGroup()
        if (b.currentOffset == start) {
            m.drop()
            return true
        }
        m.done(E.COMPOUND_TYPE)
        return true
    }

    private fun injection() {
        val m = mark()
        advance()
        statements { at(T.RBRACE) }
        expect(T.RBRACE, "'}'")
        m.done(E.INJECTION)
    }

    private fun interpolatedString() {
        val m = mark()
        advance()
        expect(T.ISTRING_BEGIN, "String")
        while (at(T.ISTRING_TEXT) || at(T.DOLLAR)) {
            if (eat(T.ISTRING_TEXT)) continue
            advance()
            if (at(T.LBRACE)) injection()
            if (at(T.IDENT) || at(kw("this"))) leaf(E.REF)
        }
        if (!eat(T.ISTRING_END)) b.error("Unclosed string")
        m.done(E.ISTRING)
    }

    private fun isPathName(t: IElementType?): Boolean {
        return t == T.IDENT || t == kw("this") || t == kw("type")
    }

    private fun kw(word: String): ScalaTokenType {
        return T.kw(word)
    }

    /** `x => …`, `_ => …`, `x: T => …`, `implicit x => …`, `(a, b) => …`, `(a: A, b: B) => …`. */
    private fun lambda(): Boolean {
        if (noLambda) return false
        val braced = b.currentOffset == bracedStatement
        val m = mark()
        eat(kw("implicit"))
        val header = when {
            at(T.LPAREN) -> afterGroup(0) == T.ARROW
            at(T.IDENT) || at(T.UNDERSCORE) -> la(1) == T.ARROW || la(1) == T.COLON || opAhead(1) == CONTEXT_ARROW
            else -> false
        }
        if (header && at(T.LPAREN)) params()
        if (header && !at(T.ARROW)) lambdaParam()
        if (!header || !(eat(T.ARROW) || eatOp(CONTEXT_ARROW))) {
            rollback(m)
            return false
        }
        lambdaBody(braced)
        m.done(E.LAMBDA)
        return true
    }

    /** Directly in `{ }`, a lambda owns the statements up to the closing brace. */
    private fun lambdaBody(braced: Boolean) {
        if (!braced) return body()
        val m = mark()
        statements(
            braced = true,
        ) { at(T.RBRACE) || atCaseClause() }
        m.done(E.BLOCK)
    }

    private fun lambdaParam() {
        val ps = mark()
        val p = mark()
        val named = at(T.IDENT)
        advance()
        noFunctionType = true
        if (eat(T.COLON)) type()
        noFunctionType = false
        if (named) p.done(E.PARAM)
        if (!named) p.drop()
        ps.done(E.PARAMS)
    }

    /** A line that starts left of the indentation region around the cursor closes it. */
    private fun leavesRegion(): Boolean {
        return regionColumn >= 0 && onNewLine() && column() < regionColumn
    }

    private fun lineHas(word: (Int) -> Boolean): Boolean {
        return restOfLine().any(word)
    }

    private fun lineStart(offset: Int): Int {
        val found = lineStarts.binarySearch(offset)
        if (found >= 0) return offset
        return lineStarts[-found - 2]
    }

    private fun literal(): Boolean {
        if (at in LITERALS) {
            leaf(E.LITERAL)
            return true
        }
        b.error("Expression expected")
        return false
    }

    private fun matchBody() {
        if (at(T.LBRACE)) return caseBlock()
        if (atCaseClause()) return caseClauses()
        b.error("'{' expected")
    }

    /** `X match { case A => B }`, with or without braces: only skipped over. */
    private fun matchType() {
        if (at(T.LBRACE)) return skipGroup()
        while (atCaseClause()) {
            advance()
            patternType()
            expect(T.ARROW, "'=>'")
            type()
        }
    }

    private fun memberName() {
        if (at(T.IDENT) || at(T.OP) || at in MEMBER_KEYWORDS) return advance()
        b.error("Name expected")
    }

    private fun modifier() {
        if (at(T.AT)) return annotation()
        val access = at(kw("private")) || at(kw("protected"))
        if (at(T.IDENT)) b.remapCurrentToken(T.SOFT_KEYWORD)
        advance()
        if (access && at(T.LBRACKET)) skipGroup()
    }

    private fun modifiers() {
        if (!atModifier()) return
        val m = mark()
        while (atModifier()) modifier()
        m.done(E.MODIFIERS)
    }

    private fun name() {
        if (!eat(T.IDENT) && !eat(T.OP)) b.error("Name expected")
    }

    /** `a.b.C[X]`, `x.type`, `A#B`. */
    private fun namedType() {
        advance()
        while (at(T.DOT) && (isPathName(la(1)) || la(1) == T.OP)) {
            advance()
            advance()
        }
        if (at(T.LBRACKET) && !onNewLine()) typeArgs()
        projections()
    }

    /** Runs [parse] as a region of its own: what the enclosing expression set does not reach into it. */
    private fun <R> nested(
        enum: Boolean = false,
        parse: () -> R,
    ): R {
        val saved = Saved()
        clearExpressionFlags()
        groups = 0
        typeGroups = 0
        inEnum = enum
        bracedStatement = -1
        regionColumn = -1
        val result = parse()
        saved.restore()
        return result
    }

    private fun newExpr() {
        val m = mark()
        advance()
        when {
            at(T.LBRACE) -> templateBody()
            else -> parent()
        }
        while (at(kw("with")) && la(1) != T.LBRACE) {
            advance()
            parent()
        }
        if (at(T.LBRACE) && !onNewLine()) templateBody()
        if (at(T.COLON) && newlineAfter() && groups == 0) templateBodyOpt()
        m.done(E.NEW)
    }

    private fun newlineAfter(): Boolean {
        return lineEndsAfter(0)
    }

    /** A line break that ends a statement: outside parentheses, before a token that can start a statement. */
    private fun newlineBefore(): Boolean {
        return groups == 0 && at !in CONTINUATIONS && onNewLine()
    }

    private fun opAhead(n: Int): String? {
        return laText(n).takeIf { la(n) == T.OP }
    }

    /** Scala 3: `xs.map: x =>` or `foo:` at the end of a line, then an indented argument. */
    private fun opensIndentedArgument(): Boolean {
        val rest = restOfLine()
            .drop(1)
            .toList()
        if (rest.isEmpty()) return true
        val last = rest.last()
        return b.rawLookup(last) == T.ARROW
    }

    /** An infix expression, then `= value`, `: Type` and `match { … }`. */
    private fun operatorExpr() {
        var m = mark()
        infix()
        while (true) {
            when {
                at(T.ASSIGN) -> {
                    advance()
                    body()
                    m = finish(m, E.ASSIGN)
                }
                at(T.COLON) -> {
                    advance()
                    ascription()
                    m = finish(m, E.ASCRIPTION)
                }
                at(kw("match")) -> {
                    advance()
                    matchBody()
                    m = finish(m, E.MATCH)
                }
                else -> break
            }
        }
        m.drop()
    }

    private fun packageClause() {
        val m = mark()
        if (la(1) == kw("object")) {
            advance()
            classDeclaration(m)
            return
        }
        advance()
        val name = mark()
        expect(T.IDENT, "Package name")
        while (at(T.DOT) && la(1) == T.IDENT) {
            advance()
            advance()
        }
        name.done(E.PACKAGE_NAME)
        if (at(T.LBRACE)) {
            advance()
            statements { at(T.RBRACE) }
            expect(T.RBRACE, "'}'")
        }
        if (at(T.COLON) && newlineAfter()) {
            advance()
            if (startsIndentedBlock()) indented(E.BLOCK)
        }
        m.done(E.PACKAGE)
    }

    /**
     * `[@a] [override] [val | var] [implicit | using] name: Type [= default]`; an anonymous `using Type` has no name.
     */
    private fun param() {
        val named = mark()
        while (at(T.AT) || at in MODIFIERS || at(kw("val")) || at(kw("var")) || atParamSoftModifier()) modifier()
        if (!(at(T.IDENT) && la(1) in PARAM_NAME_FOLLOWERS)) {
            named.drop()
            type()
            return
        }
        advance()
        if (eat(T.COLON)) paramType()
        if (eat(T.ASSIGN)) expr()
        named.done(E.PARAM)
    }

    private fun params() {
        val m = mark()
        advance()
        grouped { commaSeparated(T.RPAREN, ::param) }
        expect(T.RPAREN, "')'")
        m.done(E.PARAMS)
    }

    /** `=> T` (by name), `T*` (repeated). */
    private fun paramType() {
        type()
        if (atOp("*")) advance()
    }

    private fun paren() {
        val m = mark()
        advance()
        grouped { commaSeparated(T.RPAREN, ::expr) }
        expect(T.RPAREN, "')'")
        m.done(E.PAREN)
    }

    private fun parent() {
        simpleType()
        while (at(T.AT)) annotation()
        while (at(T.LPAREN) && !newlineBefore()) args()
    }

    private fun pattern() {
        nested { anyPattern() }
    }

    private fun patternGroup() {
        advance()
        grouped {
            commaSeparated(
                T.RPAREN,
            ) {
                if (at(T.IDENT) && la(1) == T.ASSIGN) {
                    advance()
                    advance()
                }
                alternatives()
            }
        }
        expect(T.RPAREN, "')'")
    }

    private fun patternType() {
        val outerFunctionType = noFunctionType
        val outerBarType = noBarType
        noFunctionType = true
        noBarType = true
        if (!type()) b.error("Type expected")
        noFunctionType = outerFunctionType
        noBarType = outerBarType
    }

    /** A value and what applies to it: `.name`, `[T]`, `(args)`, `{ block }`, `: indented block`, `_`. */
    private fun postfix() {
        var m = mark()
        if (!primary()) {
            m.drop()
            return
        }
        while (true) {
            when {
                at(T.DOT) && la(1) == kw("match") -> {
                    advance()
                    advance()
                    matchBody()
                    m = finish(m, E.MATCH)
                }
                at(T.DOT) && leavesRegion() -> break
                at(T.DOT) -> {
                    advance()
                    memberName()
                    m = finish(m, E.MEMBER)
                }
                at(T.LBRACKET) && !onNewLine() -> {
                    typeArgs()
                    m = finish(m, E.TYPE_APPLY)
                }
                at(T.LPAREN) && !newlineBefore() -> {
                    args()
                    m = finish(m, E.CALL)
                }
                at(T.LBRACE) && !newlineBefore() -> {
                    blockExpr()
                    m = finish(m, E.CALL)
                }
                at(T.COLON) && opensIndentedArgument() -> {
                    indentedArgument()
                    m = finish(m, E.CALL)
                }
                at(T.UNDERSCORE) && !newlineBefore() && la(1) != T.ARROW -> {
                    advance()
                    m = finish(m, E.POSTFIX)
                }
                else -> break
            }
        }
        m.drop()
    }

    private fun prefix() {
        if (!at(T.OP) || b.tokenText !in PREFIX_OPERATORS) return postfix()
        val m = mark()
        advance()
        prefix()
        m.done(E.PREFIX)
    }

    private fun primary(): Boolean {
        when (at) {
            T.IDENT,
            T.OP,
            kw("this"),
            kw("super") -> leaf(E.REF)
            T.UNDERSCORE -> leaf(E.PLACEHOLDER)
            T.INTERPOLATOR -> interpolatedString()
            T.LPAREN -> paren()
            T.LBRACE -> blockExpr()
            T.QUOTE -> quoted()
            kw("new") -> newExpr()
            kw("if"),
            kw("while"),
            kw("do"),
            kw("for"),
            kw("try"),
            kw("throw"),
            kw("return") -> expr()
            else -> return literal()
        }
        return true
    }

    /** `#Name[X]` after a type. */
    private fun projections() {
        while (at(T.HASH) && la(1) == T.IDENT) {
            advance()
            advance()
            if (at(T.LBRACKET) && !onNewLine()) typeArgs()
        }
    }

    /** Scala 3 quotes: `'{ … }`, `'[ T ]`. */
    private fun quoted() {
        advance()
        if (at(T.LBRACKET)) return skipGroup()
        if (at(T.LBRACE)) blockExpr()
    }

    /** The current token and the rest of its line at bracket depth 0, as raw steps. */
    private fun restOfLine(): Sequence<Int> {
        b.tokenType
        val steps = generateSequence(0) { it + 1 }
            .take(LINE_LOOKAHEAD)
            .takeWhile { b.rawLookup(it) != null }
        val depths = steps.runningFold(
            0,
        ) { depth, step ->
            val token = b.rawLookup(step)
            depth + depthChange(token)
        }
        return steps
            .zip(depths)
            .takeWhile { (step, depth) -> depth >= 0 && !(depth == 0 && breaksLine(step)) }
            .filter { (step, depth) -> depth == 0 && !isTrivia(step) }
            .map { (step, _) -> step }
    }

    private fun selector() {
        val m = mark()
        when {
            atWord("given") -> {
                soft()
                type()
            }
            at(T.IDENT) || at(T.UNDERSCORE) || at(T.OP) -> advance()
            else -> {
                m.drop()
                return
            }
        }
        if ((eat(T.ARROW) || eatWord("as")) && !eat(T.IDENT)) eat(T.UNDERSCORE)
        m.done(E.SELECTOR)
    }

    private fun selectors() {
        val m = mark()
        advance()
        grouped { commaSeparated(T.RBRACE, ::selector) }
        expect(T.RBRACE, "'}'")
        m.done(E.SELECTORS)
    }

    /** `self =>`, `self: T =>`, `this: T =>` at the top of a template body. */
    private fun selfType() {
        if (!at(T.IDENT) && !at(kw("this")) && !at(T.UNDERSCORE)) return
        val next = la(1)
        if (next != T.ARROW && next != T.COLON) return
        val m = mark()
        if (!at(T.IDENT)) advance()
        if (at(T.IDENT)) leaf(E.VARIABLE)
        noFunctionType = true
        if (eat(T.COLON)) type()
        noFunctionType = false
        if (!eat(T.ARROW)) {
            rollback(m)
            return
        }
        m.done(E.SELF_TYPE)
    }

    private fun simplePattern() {
        when {
            at(T.UNDERSCORE) -> {
                advance()
                if (atOp("*")) advance()
            }
            at in LITERALS -> leaf(E.LITERAL)
            atOp("-") && la(1) == T.NUMBER -> {
                val m = mark()
                advance()
                advance()
                m.done(E.LITERAL)
            }
            at(T.INTERPOLATOR) -> interpolatedString()
            at(T.QUOTE) -> {
                advance()
                if (at(T.LBRACE) || at(T.LBRACKET)) skipGroup()
            }
            at(T.LPAREN) -> patternGroup()
            atBinding() -> {
                leaf(E.VARIABLE)
                if (atOp("*")) advance()
            }
            at(T.IDENT) || at(kw("this")) -> stablePattern()
            else -> b.error("Pattern expected")
        }
    }

    @IgnorableReturnValue
    private fun simpleType(): Boolean {
        val m = mark()
        when {
            at(T.IDENT) || at(kw("this")) || at(kw("super")) -> {
                namedType()
                m.done(E.TYPE)
            }
            at(T.LPAREN) -> {
                tupleType()
                projections()
                m.done(E.COMPOUND_TYPE)
            }
            at(T.UNDERSCORE) || atOp("?") -> {
                advance()
                bounds()
                m.done(E.COMPOUND_TYPE)
            }
            at(T.LBRACE) && typeGroups > 0 -> {
                skipGroup()
                m.done(E.COMPOUND_TYPE)
            }
            at in LITERALS -> {
                advance()
                m.done(E.COMPOUND_TYPE)
            }
            atOp("-") && la(1) == T.NUMBER -> {
                advance()
                advance()
                m.done(E.COMPOUND_TYPE)
            }
            at(T.OP) -> {
                namedType()
                m.done(E.TYPE)
            }
            else -> {
                m.drop()
                return false
            }
        }
        return true
    }

    private fun skipGroup() {
        val close = groupEnd(0) ?: return advance()
        repeat(close + 1) { advance() }
    }

    /** `Name`, `a.b.Name`, `Name(patterns)`, `Name[T](patterns)`. */
    private fun stablePattern() {
        var m = mark()
        leaf(E.REF)
        while (at(T.DOT) && (la(1) == T.IDENT || la(1) == T.OP)) {
            advance()
            advance()
            m = finish(m, E.MEMBER)
        }
        m.drop()
        if (at(T.LBRACKET)) typeArgs()
        if (at(T.LPAREN) && !newlineBefore()) patternGroup()
    }

    private fun startsImplicitLambda(): Boolean {
        val name = la(1) == T.IDENT || la(1) == T.UNDERSCORE
        return name && (la(2) == T.ARROW || la(2) == T.COLON)
    }

    /** A body on a new line, indented deeper than the line where its statement starts, is an indentation region. */
    private fun startsIndentedBlock(): Boolean {
        return !b.eof() && onNewLine() && column() > statementIndent
    }

    /** Whether a right operand follows; after a line break, a name used as an operator needs a deeper-indented one. */
    private fun startsOperand(
        alphanumeric: Boolean,
        lineIndent: Int,
    ): Boolean {
        if (b.eof() || at !in EXPR_STARTS) return false
        if (at(T.OP) && b.tokenText !in PREFIX_OPERATORS && b.tokenText != UNIMPLEMENTED) return false
        if (groups > 0 || !onNewLine()) return true
        if (blankLineBefore()) return false
        return !alphanumeric || column() > lineIndent
    }

    private fun startsType(t: IElementType?): Boolean {
        return t == T.IDENT || t == T.LPAREN || t == T.UNDERSCORE || t == kw("this") || t in LITERALS
    }

    private fun statement() {
        statementIndent = indentOfLine(b.currentOffset)
        when {
            at(T.SEMI) -> advance()
            at(kw("package")) -> packageClause()
            at(kw("import")) -> importStatement()
            atWord("export") && la(1) == T.IDENT && !newlineAfter() -> importStatement()
            atEndMarker() -> endMarker()
            inEnum && at(kw("case")) && la(1) == T.IDENT -> enumCases()
            atDefinition() -> definition()
            else -> expr()
        }
    }

    private fun statements(
        braced: Boolean = false,
        enum: Boolean = false,
        stop: () -> Boolean,
    ) {
        nested(
            enum,
        ) {
            repeated(
                stop,
            ) {
                if (braced) bracedStatement = b.currentOffset
                statement()
            }
        }
    }

    private fun templateBody(enum: Boolean = false) {
        val m = mark()
        advance()
        nested { selfType() }
        statements(enum = enum) { at(T.RBRACE) }
        expect(T.RBRACE, "'}'")
        m.done(E.TEMPLATE_BODY)
    }

    private fun templateBodyOpt(enum: Boolean = false) {
        if (at(T.LBRACE) && !blankLineBefore()) return templateBody(enum)
        if (!at(T.COLON) || !newlineAfter()) return
        advance()
        if (startsIndentedBlock()) indented(E.TEMPLATE_BODY, enum)
    }

    private fun tryExpr() {
        val m = mark()
        advance()
        body()
        if (at(kw("catch"))) catchClause()
        if (at(kw("finally"))) {
            val f = mark()
            advance()
            body()
            f.done(E.FINALLY)
        }
        m.done(E.TRY)
    }

    /** `(A, B)`, `(A, B) => C` (the arrow is read by the caller), `(x: A) => x.T`. */
    private fun tupleType() {
        advance()
        typeList(T.RPAREN)
        expect(T.RPAREN, "')'")
    }

    /** Any type; false (nothing consumed) when no type is there. */
    @IgnorableReturnValue
    private fun type(): Boolean {
        if (tooDeep()) return true
        depth++
        try {
            return anyType()
        } finally {
            depth--
        }
    }

    private fun typeAlias(m: PsiBuilder.Marker) {
        advance()
        name()
        if (at(T.LBRACKET)) typeParams()
        bounds()
        typeGroups++
        if (eat(T.ASSIGN)) type()
        typeGroups--
        if (eat(kw("match"))) matchType()
        m.done(E.TYPE_ALIAS)
    }

    private fun typeArgs() {
        val m = mark()
        advance()
        typeList(T.RBRACKET)
        expect(T.RBRACKET, "']'")
        m.done(E.TYPE_ARGS)
    }

    /** `x: T`, `_: T`, `x @ pattern`, else an infix pattern. */
    private fun typedPattern() {
        val name = at(T.IDENT) || at(T.UNDERSCORE)
        if (name && la(1) == T.COLON) return typedVariable()
        if (name && la(1) == T.AT) {
            if (at(T.IDENT)) leaf(E.VARIABLE)
            eat(T.UNDERSCORE)
            advance()
        }
        if (atWord("given") && la(1) == T.IDENT) {
            soft()
            patternType()
            return
        }
        infixPattern()
    }

    private fun typedVariable() {
        val m = mark()
        val named = at(T.IDENT)
        advance()
        advance()
        patternType()
        if (!named) return m.drop()
        m.done(E.VARIABLE)
    }

    private fun typeList(close: IElementType) {
        val _ = grouped {
            typeGroups++
            commaSeparated(
                close,
            ) {
                if (at(T.IDENT) && la(1) == T.COLON) {
                    advance()
                    advance()
                }
                type()
                if (atOp("*")) advance()
            }
            typeGroups--
        }
    }

    /** `[+A <: B : Ordering]`, `[F[_]]`, `[_]`. */
    private fun typeParam() {
        val m = mark()
        while (at(T.AT)) annotation()
        if (atOp("+") || atOp("-")) advance()
        if (!eat(T.IDENT) && !eat(T.UNDERSCORE)) {
            m.drop()
            return
        }
        if (at(T.LBRACKET)) typeParams()
        bounds()
        m.done(E.TYPE_PARAM)
    }

    private fun typeParams() {
        val m = mark()
        advance()
        grouped { commaSeparated(T.RBRACKET, ::typeParam) }
        expect(T.RBRACKET, "']'")
        m.done(E.TYPE_PARAMS)
    }

    /** `val x = …`, `val x, y: T = …`, `val (a, b) = …`, `val Some(x) = …`. */
    private fun valDeclaration(m: PsiBuilder.Marker) {
        advance()
        do {
            when {
                atSimpleVariable() -> leaf(E.VARIABLE)
                else -> pattern()
            }
        } while (eat(T.COMMA))
        if (eat(T.COLON)) type()
        if (eat(T.ASSIGN)) body()
        m.done(E.VAL_DECL)
    }

    /** `while (c) body`, `while c do body`. */
    private fun whileExpr() {
        val m = mark()
        advance()
        val scala3 = conditionContinues() || lineHas { b.rawLookup(it) == kw("do") }
        if (!scala3 && at(T.LPAREN)) condition()
        if (scala3) conditionUntil { eat(kw("do")) }
        if (!atExprEnd() || startsIndentedBlock()) body()
        m.done(E.WHILE)
    }

    private fun wordAhead(n: Int): String? {
        return laText(n).takeIf { la(n) == T.IDENT }
    }

    /** The state above, as it is where a nested construct starts. */
    private inner class Saved {
        val groups = this@ScalaParser.groups
        val typeGroups = this@ScalaParser.typeGroups
        val noLambda = this@ScalaParser.noLambda
        val noFunctionType = this@ScalaParser.noFunctionType
        val noBarType = this@ScalaParser.noBarType
        val inCondition = this@ScalaParser.inCondition
        val inEnum = this@ScalaParser.inEnum
        val bracedStatement = this@ScalaParser.bracedStatement
        val statementIndent = this@ScalaParser.statementIndent
        val regionColumn = this@ScalaParser.regionColumn

        fun restore() {
            this@ScalaParser.groups = groups
            this@ScalaParser.typeGroups = typeGroups
            this@ScalaParser.noLambda = noLambda
            this@ScalaParser.noFunctionType = noFunctionType
            this@ScalaParser.noBarType = noBarType
            this@ScalaParser.inCondition = inCondition
            this@ScalaParser.inEnum = inEnum
            this@ScalaParser.bracedStatement = bracedStatement
            this@ScalaParser.statementIndent = statementIndent
            this@ScalaParser.regionColumn = regionColumn
        }
    }
}

class ScalaParserDefinition : LiteParserDefinition(
    comments = T.COMMENTS,
    element = ::createElement,
    file = ::ScalaFile,
    fileNode = E.FILE,
    lexer = ::ScalaLexer,
    parser = ::ScalaParser,
    strings = T.STRINGS,
) {
    private companion object {
        private fun createElement(node: ASTNode): PsiElement {
            return when (node.elementType) {
                E.CALL -> ScalaCall(node)
                E.CLASS -> ScalaClass(node)
                E.ENUM_CASE -> ScalaEnumCase(node)
                E.FUNCTION -> ScalaFunction(node)
                E.GIVEN -> ScalaGiven(node)
                E.IMPORT_EXPR -> ScalaImportExpr(node)
                E.MEMBER -> ScalaMember(node)
                E.NAMED_ARG -> ScalaNamedArg(node)
                E.OP_REF -> ScalaOpRef(node)
                E.PARAM,
                E.VARIABLE -> ScalaVariable(node)
                E.REF -> ScalaRef(node)
                E.SELECTOR -> ScalaSelector(node)
                E.TYPE -> ScalaType(node)
                E.TYPE_ALIAS -> ScalaTypeAlias(node)
                E.TYPE_PARAM -> ScalaTypeParam(node)
                else -> ScalaElement(node)
            }
        }
    }
}

object ScalaElementTypes {
    val FILE = IFileElementType("LITE_SCALA_FILE", ScalaLanguage)

    val PACKAGE = e("PACKAGE")

    val PACKAGE_NAME = e("PACKAGE_NAME")
    val IMPORT = e("IMPORT")
    val IMPORT_EXPR = e("IMPORT_EXPR")
    val SELECTORS = e("SELECTORS")
    val SELECTOR = e("SELECTOR")
    val MODIFIERS = e("MODIFIERS")
    val ANNOTATION = e("ANNOTATION")
    val CLASS = e("CLASS") // class, trait, object, enum, package object
    val EXTENDS = e("EXTENDS")
    val TEMPLATE_BODY = e("TEMPLATE_BODY")
    val SELF_TYPE = e("SELF_TYPE")
    val ENUM_CASE = e("ENUM_CASE")
    val FUNCTION = e("FUNCTION")
    val PARAMS = e("PARAMS")
    val PARAM = e("PARAM")
    val TYPE_PARAMS = e("TYPE_PARAMS")
    val TYPE_PARAM = e("TYPE_PARAM")
    val VAL_DECL = e("VAL_DECL") // val / var: names or patterns, a type, a value
    val VARIABLE = e("VARIABLE") // a name bound by a declaration, a pattern or a generator
    val TYPE_ALIAS = e("TYPE_ALIAS")
    val GIVEN = e("GIVEN")
    val EXTENSION = e("EXTENSION")
    val END_MARKER = e("END_MARKER")
    val TYPE = e("TYPE") // a named type: a.b.C[X]
    val COMPOUND_TYPE = e("COMPOUND_TYPE") // any other type: function, tuple, infix, wildcard
    val TYPE_ARGS = e("TYPE_ARGS")
    val BLOCK = e("BLOCK")
    val LAMBDA = e("LAMBDA")
    val CASE_CLAUSE = e("CASE_CLAUSE")
    val PATTERN = e("PATTERN")
    val GUARD = e("GUARD")
    val IF = e("IF")
    val WHILE = e("WHILE")
    val DO_WHILE = e("DO_WHILE")
    val FOR = e("FOR")
    val GENERATOR = e("GENERATOR")
    val TRY = e("TRY")
    val CATCH = e("CATCH")
    val FINALLY = e("FINALLY")
    val MATCH = e("MATCH")
    val RETURN = e("RETURN")
    val THROW = e("THROW")
    val REF = e("REF") // a name, `this`, `super`
    val MEMBER = e("MEMBER") // a.b
    val OP_REF = e("OP_REF") // the operator of `a op b`
    val CALL = e("CALL")
    val ARGS = e("ARGS")
    val NAMED_ARG = e("NAMED_ARG")
    val TYPE_APPLY = e("TYPE_APPLY")
    val NEW = e("NEW")
    val LITERAL = e("LITERAL")
    val ISTRING = e("ISTRING")
    val INJECTION = e("INJECTION")
    val PLACEHOLDER = e("PLACEHOLDER")
    val ASSIGN = e("ASSIGN")
    val INFIX = e("INFIX")
    val POSTFIX = e("POSTFIX")
    val PREFIX = e("PREFIX")
    val ASCRIPTION = e("ASCRIPTION")
    val PAREN = e("PAREN")

    private fun e(n: String): ScalaElementType {
        return ScalaElementType(n)
    }
}

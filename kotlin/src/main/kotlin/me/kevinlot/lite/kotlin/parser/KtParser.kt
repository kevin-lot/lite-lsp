package me.kevinlot.lite.kotlin.parser

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.parser.KtElementTypes as E

/**
 * Kotlin parser, after the language specification: the declarations and the file. In a script (`.kts`), the file is a
 * block.
 */
class KtParser(
    private val isScript: Boolean,
) : KtExpressionParser() {
    private companion object {
        val ACCESSORS = setOf("get", "set")
        val ACCESSOR_ENDS = TokenSet.create(T.RBRACE, T.SEMI)
        val BACKING_FIELD_STARTS = TokenSet.create(T.ASSIGN, T.COLON)
        val SETTER_PARAMETER_STARTS = TokenSet.create(T.AT, T.IDENT)
    }

    override fun file() {
        while (at(T.AT) && la(1) == T.IDENT && laText(1) == "file" && la(2) == T.COLON) annotation()
        packageName()
        imports()
        if (!isScript) {
            repeated(
                { false },
                "Declaration expected",
            ) { member() }
            return
        }
        val m = mark()
        statements(isScript = true) { false }
        m.done(E.BLOCK)
    }

    override fun localDeclaration() {
        // the properties of a script have accessors, those of a block have none
        declaration(hasAccessors = isScript && depth <= 1)
    }

    private fun accessor() {
        val m = mark()
        modifiers()
        val isField = atWord("field")
        softWord()
        if (at(T.LPAREN)) parameterList()
        if (eat(T.COLON)) type()
        body()
        m.done(if (isField) E.STATEMENT else E.PROPERTY_ACCESSOR)
    }

    /** `get() = a`, `private set` or `field = a`, after the type or the value of a property. */
    private fun accessors() {
        while (true) {
            if (at(T.SEMI) && isAccessor(after(here()))) advance()
            if (!isAccessor(here())) return
            accessor()
        }
    }

    /** `{ … }` or `= a` */
    private fun body() {
        if (at(T.LBRACE)) block()
        if (eat(T.ASSIGN)) expression()
    }

    private fun classBody(isEnum: Boolean = false) {
        val m = mark()
        advance()
        within(
            Context(),
        ) {
            if (isEnum) enumEntries()
            repeated(
                { at(T.RBRACE) },
                "Declaration expected",
            ) { member() }
        }
        expect(T.RBRACE, "'}'")
        m.done(E.CLASS_BODY)
    }

    /** From the modifiers at [m]. */
    private fun classOrObject(
        m: PsiBuilder.Marker,
        isEnum: Boolean,
    ) {
        val type = if (at(T.kw("object"))) E.OBJECT_DECLARATION else E.CLASS
        advance()
        // a companion object and the object of an expression have no name
        if (type == E.CLASS || at(T.IDENT)) expectName()
        typeParameters()
        primaryConstructor()
        if (eat(T.COLON)) superTypes()
        typeConstraints()
        if (at(T.LBRACE)) classBody(isEnum)
        m.done(type)
    }

    private fun declaration(hasAccessors: Boolean) {
        val m = mark()
        val isEnum = isEnum()
        modifiers()
        when {
            at(T.kw("class")) || at(T.kw("interface")) || at(T.kw("object")) -> classOrObject(m, isEnum)
            at(T.kw("fun")) -> function(m)
            at(T.kw("typealias")) -> typeAlias(m)
            atAny(T.VAL_VAR) || at(T.LBRACK) || at(T.LPAREN) -> property(m, hasAccessors)
            atWord("constructor") -> secondaryConstructor(m)
            atWord("init") -> {
                softWord()
                block()
                m.done(E.STATEMENT)
            }
            else -> {
                b.error("Declaration expected")
                m.drop()
            }
        }
    }

    private fun enumEntries() {
        while (
            b.rawLookup(afterModifiers(
                notBefore = AFTER_ENUM_ENTRY,
            )) == T.IDENT
            && !atWord("constructor")
            && !atWord("init")
        ) {
            val m = mark()
            modifiers(AFTER_ENUM_ENTRY)
            advance()
            if (at(T.LPAREN)) argumentList()
            if (at(T.LBRACE)) classBody()
            m.done(E.ENUM_ENTRY)
            if (!eat(T.COMMA)) break
        }
        if (!at(T.RBRACE)) expect(T.SEMI, "';'")
    }

    /** From the modifiers at [m]. */
    private fun function(m: PsiBuilder.Marker) {
        advance()
        typeParameters()
        receiver()
        eat(T.IDENT)
        typeParameters()
        parameterList()
        if (eat(T.COLON)) type()
        if (atWord("contract") && la(1) == T.LBRACK) {
            softWord()
            expression()
        }
        typeConstraints()
        body()
        m.done(E.FUN)
    }

    private fun importPath() {
        val m = mark()
        softWord()
        path()
        if (at(T.DOT) && la(1) == T.STAR) repeat(2) { advance() }
        if (at(T.kw("as"))) {
            val alias = mark()
            advance()
            expectName()
            alias.done(E.IMPORT_ALIAS)
        }
        eat(T.SEMI)
        m.done(E.IMPORT_DIRECTIVE)
    }

    private fun imports() {
        if (!atWord("import")) return
        val m = mark()
        while (atWord("import")) importPath()
        m.done(E.IMPORT_LIST)
    }

    /** At an accessor, not at a statement of a script: `get("/") { }`. */
    private fun isAccessor(from: Int): Boolean {
        val step = afterModifiers(from)
        val next = after(step)
        if (isWord(step, "field")) return isIn(next, BACKING_FIELD_STARTS)
        if (b.rawLookup(step) != T.IDENT || rawText(step) !in ACCESSORS) return false
        if (b.rawLookup(next) != T.LPAREN) return b.rawLookup(next) == null
            || isIn(next, ACCESSOR_ENDS)
            || breaksBefore(next)
        val isGetter = isWord(step, "get")
        return if (isGetter) b.rawLookup(after(next)) == T.RPAREN else isIn(after(next), SETTER_PARAMETER_STARTS)
    }

    /** Whether the modifiers at the current token have `enum`, which can also be a name in an annotation. */
    private fun isEnum(): Boolean {
        val end = afterModifiers()
        return generateSequence(
            here(),
        ) { if (b.rawLookup(it) == T.AT) afterAnnotation(it) else after(it) }
            .takeWhile { it < end }
            .any { isWord(it, "enum") }
    }

    private fun member() {
        nested {
            if (eat(T.SEMI)) return
            declaration(hasAccessors = true)
            if (!b.eof() && !at(T.SEMI) && !at(T.RBRACE) && !onNewLine()) b.error("';' or new line expected")
        }
    }

    private fun packageName() {
        if (!at(T.kw("package"))) return
        val m = mark()
        advance()
        path()
        eat(T.SEMI)
        m.done(E.PACKAGE_DIRECTIVE)
    }

    /** `a.b.c` of an import or a package. A path that is not complete does not take the next line. */
    private fun path() {
        var m = mark()
        pathName()
        while (at(T.DOT) && la(1) != T.STAR) {
            advance()
            pathName()
            m = finish(m, E.DOT_QUALIFIED_EXPRESSION)
        }
        m.drop()
    }

    private fun pathName() {
        if (onNewLine()) {
            b.error("Name expected")
            return
        }
        name()
    }

    /** `(val a: A)` or `private constructor(a: A)` */
    private fun primaryConstructor() {
        if (!at(T.LPAREN) && !isWord(afterModifiers(), "constructor")) return
        val m = mark()
        modifiers()
        if (atWord("constructor")) softWord()
        parameterList()
        m.done(E.PRIMARY_CONSTRUCTOR)
    }

    /** From the modifiers at [m]. */
    private fun property(
        m: PsiBuilder.Marker,
        hasAccessors: Boolean,
    ) {
        if (atAny(T.VAL_VAR)) advance()
        typeParameters()
        receiver()
        val isDestructuring = at(T.LBRACK) || at(T.LPAREN)
        when {
            isDestructuring -> destructuringEntries()
            else -> expectName()
        }
        if (eat(T.COLON)) type()
        typeConstraints()
        if (atWord("by")) {
            val delegate = mark()
            softWord()
            expression()
            delegate.done(E.PROPERTY_DELEGATE)
        }
        if (eat(T.ASSIGN)) expression()
        if (hasAccessors && !isDestructuring) accessors()
        m.done(if (isDestructuring) E.DESTRUCTURING_DECLARATION else E.PROPERTY)
    }

    /** From the modifiers at [m]. */
    private fun secondaryConstructor(m: PsiBuilder.Marker) {
        softWord()
        parameterList()
        if (eat(T.COLON)) {
            val call = mark()
            if (at(T.kw("super")) || at(T.kw("this"))) advance()
            argumentList()
            call.done(E.EXPRESSION)
        }
        if (at(T.LBRACE)) block()
        m.done(E.SECONDARY_CONSTRUCTOR)
    }

    /** `A(b)`, `A` or `A by b` */
    private fun superType() {
        val m = mark()
        val callee = mark()
        type()
        if (at(T.LPAREN)) {
            callee.done(E.CONSTRUCTOR_CALLEE)
            argumentList()
            m.done(E.SUPER_TYPE_CALL_ENTRY)
            return
        }
        callee.drop()
        if (atWord("by")) {
            softWord()
            within(
                context.copy(lambdas = false),
            ) { expression() }
        }
        m.done(E.TYPE)
    }

    private fun superTypes() {
        val m = mark()
        do superType() while (eat(T.COMMA))
        m.done(E.SUPER_TYPE_LIST)
    }

    /** From the modifiers at [m]. */
    private fun typeAlias(m: PsiBuilder.Marker) {
        advance()
        expectName()
        typeParameters()
        if (expect(T.ASSIGN, "'='")) type()
        m.done(E.TYPEALIAS)
    }
}

package me.kevinlot.lite.dart

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

/** Dart parser, after the language specification: the statements and the declarations. */
class DartParser : DartExpressionParser() {
    private companion object {
        /** Modifiers only before a class or a mixin. */
        val CLASS_MODIFIERS = setOf(
            "base",
            "interface",
            "macro",
            "mixin",
            "sealed",
        )
        val MODIFIERS = setOf(
            "abstract",
            "augment",
            "covariant",
            "external",
            "late",
            "static",
        )

        /** What follows a modifier, else it is a name. */
        val AFTER_MODIFIER = TokenSet.orSet(
            PARAMETER_KEYWORDS,
            TokenSet.create(
                T.IDENT,
                T.kw("class"),
                T.kw("enum"),
                T.kw("new"),
                T.kw("void"),
            ),
        )

        /** What follows the name of a variable. */
        val AFTER_NAME = TokenSet.create(T.ASSIGN, T.COMMA, T.SEMI, T.kw("in"))
        val CASE_WORDS = TokenSet.create(T.kw("case"), T.kw("default"))
        val CONSTRUCTOR_NAMES = TokenSet.create(T.IDENT, T.kw("new"))
        val EXTENSION_STARTS = TokenSet.create(T.IDENT, T.LT)
        val SUPER_THIS = TokenSet.create(T.kw("super"), T.kw("this"))
        val TYPE_KEYWORDS = TokenSet.create(T.kw("class"), T.kw("enum"))
        val TYPE_STARTS = TokenSet.create(T.IDENT, T.LPAREN, T.kw("void"))
    }

    override fun block() {
        val m = mark()
        if (expect(T.LBRACE, "'{'")) {
            statements { at(T.RBRACE) }
            expect(T.RBRACE, "'}'")
        }
        m.done(E.BLOCK)
    }

    override fun file() {
        repeated(
            { false },
        ) { declaration(isMember = false) }
    }

    override fun forHeader() {
        if (!expect(T.LPAREN, "'('")) return
        inBrackets {
            val m = mark()
            when {
                isPatternDeclaration() -> patternDeclaration(m)
                isVariable() -> variables(m)
                at(T.IDENT) && b.rawLookup(after(here())) == T.kw("in") -> {
                    componentName()
                    loopSource(m)
                }
                else -> {
                    m.drop()
                    expressions(T.SEMI)
                }
            }
            if (eat(T.SEMI)) {
                if (!at(T.SEMI)) expression()
                expect(T.SEMI, "';'")
                expressions(T.RPAREN)
            }
        }
        expect(T.RPAREN, "')'")
    }

    /** At `get a` or `set a`. */
    private fun atAccessor(step: Int): Boolean {
        return (isWord(step, "get") || isWord(step, "set")) && b.rawLookup(after(step)) == T.IDENT
    }

    /** At `case`, `default`, or the labels before one of them. */
    private fun atCase(): Boolean {
        var step = here()
        while (b.rawLookup(step) == T.IDENT && b.rawLookup(after(step)) == T.COLON) step = after(after(step))
        return isIn(step, CASE_WORDS)
    }

    /** At a function with a body: `foo(a);` is a call. */
    private fun atLocalFunction(): Boolean {
        if (context.isAsync && (atWord("await") || atWord("yield"))) return false
        val name = functionName(afterMetadata(here())) ?: return false
        val next = after(name)
        val parameters = afterAngles(next) ?: next
        return b.rawLookup(parameters) == T.LPAREN && closing(parameters)?.let { isBodyStart(after(it)) } == true
    }

    private fun atModifier(): Boolean {
        if (atAny(PARAMETER_KEYWORDS)) return true
        if (!at(T.IDENT)) return false
        val next = after(here())
        if (atWord(CLASS_MODIFIERS)) return b.rawLookup(next) == T.kw("class")
            || CLASS_MODIFIERS.any { isWord(next, it) }
        if (!atWord(MODIFIERS)) return false
        return isIn(next, AFTER_MODIFIER) || (b.rawLookup(next) == T.LPAREN && functionName(next) != null)
    }

    /** At `{ case a: … }` or `{}`, not at `{ a => b }`. */
    private fun atSwitchStatement(): Boolean {
        val open = closing(after(here()))?.let(::after) ?: return true
        val first = after(open)
        return b.rawLookup(open) != T.LBRACE
            || isIn(first, CASE_WORDS)
            || b.rawLookup(first) == T.RBRACE
            || b.rawLookup(after(first)) == T.COLON
    }

    /** `catch (e, s)` */
    private fun catchPart() {
        val m = mark()
        advance()
        if (expect(T.LPAREN, "'('")) {
            commaSeparated(T.RPAREN, T.COMMA) { componentName() }
            expect(T.RPAREN, "')'")
        }
        m.done(E.CATCH_PART)
    }

    private fun classBody(hasValues: Boolean) {
        val m = mark()
        advance()
        if (hasValues) enumValues()
        // a class has no class inside: this one is not finished
        repeated(
            { at(T.RBRACE) || atAny(TYPE_KEYWORDS) },
        ) { if (!eat(T.SEMI)) declaration(isMember = true) }
        expect(T.RBRACE, "'}'")
        m.done(E.CLASS_BODY)
    }

    /** What follows `class`, `mixin`, `enum` or `extension type`. */
    private fun classDeclaration(hasValues: Boolean = false) {
        eat(T.kw("const"))
        componentName()
        typeParameters()
        if (eat(T.DOT)) constructorName()
        if (at(T.LPAREN)) formalParameters()
        if (at(T.ASSIGN)) {
            val m = mark()
            advance()
            type()
            supertypes()
            m.done(E.MIXIN_APPLICATION)
        }
        supertypes()
        if (eatSoft("native") && atAny(T.STRING_STARTS)) string()
        if (!at(T.LBRACE)) {
            expect(T.SEMI, "'{'")
            return
        }
        classBody(hasValues)
    }

    /** `extends A`, `with A, B`… */
    private fun clause(type: IElementType) {
        val m = mark()
        word()
        do type() while (eat(T.COMMA))
        m.done(type)
    }

    /** `A.b(…)`, `factory A(…)`, `new(…)`, or `this : a = b;` for the primary one. */
    private fun constructor(): IElementType? {
        val next = after(here())
        val isNamed = at(T.IDENT) && b.rawLookup(next) == T.DOT && isIn(after(next), CONSTRUCTOR_NAMES)
        val isFactory = atWord("factory") && isIn(next, TokenSet.create(T.IDENT, T.LPAREN))
        if (eat(T.kw("this"))) {
            functionTail()
            return E.STATEMENT
        }
        if (isFactory) softWord()
        if (!isFactory && !at(T.kw("new")) && !(isNamed && b.rawLookup(after(after(next))) == T.LPAREN)) return null
        if (!at(T.LPAREN)) constructorName()
        if (at(T.IDENT)) componentName()
        if (eat(T.DOT)) constructorName()
        formalParameters()
        functionTail()
        return if (isFactory) E.FACTORY_CONSTRUCTOR_DECLARATION else E.NAMED_CONSTRUCTOR_DECLARATION
    }

    private fun constructorName() {
        if (at(T.kw("new"))) {
            leaf(E.COMPONENT_NAME)
            return
        }
        componentName()
    }

    private fun declaration(isMember: Boolean) {
        val m = mark()
        val access = mark()
        metadata()
        while (atModifier()) word()
        val type = (if (isMember) constructor() else directive() ?: typeDeclaration()) ?: function(isMember)
        if (type != null) {
            access.drop()
            m.done(type)
            return
        }
        if (!atAny(TYPE_STARTS)) {
            access.drop()
            m.drop()
            b.error("Declaration expected")
            return
        }
        variables(m, access)
        semicolon()
    }

    /** `import`, `export`, `library` or `part`. */
    private fun directive(): IElementType? {
        val next = after(here())
        val hasUri = isIn(next, T.STRING_STARTS) || isWord(next, "augment")
        val isLibrary = atWord("library") && isIn(next, TokenSet.create(T.IDENT, T.SEMI))
        val isPart = atWord("part") && (hasUri || isWord(next, "of"))
        val isImport = atWord("import")
        val isLink = hasUri && (isImport || atWord("export"))
        if (!isLibrary && !isPart && !isLink) return null
        softWord()
        if (!eatSoft("of")) eatSoft("augment")
        if (atAny(T.STRING_STARTS)) uri()
        if (at(T.IDENT) && !isLink) {
            advance()
            while (eat(T.DOT)) expect(T.IDENT, "Name")
        }
        if (isLink) linkParts()
        semicolon()
        return when {
            isImport -> E.IMPORT_STATEMENT
            isLink -> E.EXPORT_STATEMENT
            else -> E.STATEMENT
        }
    }

    /** `a, b(1), c<A>.named(2);` */
    private fun enumValues() {
        while (at(T.AT) || at(T.IDENT)) {
            val m = mark()
            metadata()
            if (atModifier()) word()
            componentName()
            if (at(T.LT)) typeArguments()
            if (eat(T.DOT)) name()
            if (at(T.LPAREN)) arguments()
            m.done(E.ENUM_CONSTANT_DECLARATION)
            if (!eat(T.COMMA)) break
        }
        if (!at(T.RBRACE)) semicolon()
    }

    private fun expressions(close: IElementType) {
        commaSeparated(close, T.COMMA) { expression() }
    }

    /** `extension A<B> on C {}`, or `extension type A(B b) {}`. */
    private fun extension(): IElementType {
        softWord()
        val next = after(here())
        val isType = atWord("type")
            && (b.rawLookup(next) == T.kw("const") || (b.rawLookup(next) == T.IDENT && !isNamedType(next)))
        if (isType) {
            softWord()
            classDeclaration()
            return E.EXTENSION_TYPE_DECLARATION
        }
        if (at(T.IDENT) && !(atWord("on") && !isWord(next, "on"))) leaf(E.LABEL)
        typeParameters()
        if (eatSoft("on")) type()
        if (!at(T.LBRACE)) {
            b.error("'{' expected")
            return E.EXTENSION_DECLARATION
        }
        classBody(hasValues = false)
        return E.EXTENSION_DECLARATION
    }

    /** `A f(…) {}`, `get a => b` or `operator +(…) {}`: its node, or null when this is not a function. */
    private fun function(isMember: Boolean): IElementType? {
        val start = here()
        val accessor = listOfNotNull(start, afterType(start)).firstOrNull(::atAccessor)
        val name = accessor ?: functionName(start) ?: return null
        if (name != start) {
            val m = mark()
            type()
            m.done(E.RETURN_TYPE)
        }
        val type = when {
            accessor != null && atWord("get") -> E.GETTER_DECLARATION
            accessor != null -> E.SETTER_DECLARATION
            isMember -> E.METHOD_DECLARATION
            else -> E.FUNCTION_DECLARATION
        }
        val length = operatorLength(here())
        if (accessor != null || length != null) softWord()
        if (length != null) {
            val m = mark()
            val sign = mark()
            repeat(length) { advance() }
            sign.collapse(T.IDENT)
            m.done(E.COMPONENT_NAME)
        }
        if (length == null) componentName()
        typeParameters()
        if (at(T.LPAREN)) formalParameters()
        functionTail()
        return type
    }

    /** The step of the name of the function at [from], or null when this is not a function. */
    private fun functionName(from: Int): Int? {
        val name = afterType(from)?.takeIf { b.rawLookup(it) == T.IDENT } ?: from
        if (b.rawLookup(name) != T.IDENT) return null
        val next = after(name)
        val hasParameters = b.rawLookup(afterAngles(next) ?: next) == T.LPAREN
        return name.takeIf { hasParameters || operatorLength(name) != null }
    }

    /** What follows the parameters: the initializers, then a body, `;` or the target of a factory. */
    private fun functionTail() {
        if (eat(T.COLON)) {
            within(
                Context(closures = false),
            ) { do initializerItem() while (eat(T.COMMA)) }
        }
        if (eatSoft("native") && atAny(T.STRING_STARTS)) string()
        if (isBodyStart(here())) {
            within(
                Context(),
            ) { functionBody(isClosure = false) }
            return
        }
        if (eat(T.ASSIGN)) {
            type()
            if (eat(T.DOT)) member()
        }
        semicolon()
    }

    private fun ifStatement() {
        val m = mark()
        advance()
        condition()
        statement()
        if (eat(T.kw("else"))) statement()
        m.done(E.IF_STATEMENT)
    }

    /** `super.a(b)`, `this(b)`, `assert(b)` or `this.a = b` */
    private fun initializerItem() {
        val m = mark()
        val next = after(here())
        val called = if (b.rawLookup(next) == T.DOT) after(after(next)) else next
        when {
            at(T.kw("assert")) -> {
                advance()
                arguments()
            }
            atAny(SUPER_THIS) && b.rawLookup(called) == T.LPAREN -> {
                leaf(if (at(T.kw("this"))) E.THIS_EXPRESSION else E.SUPER_EXPRESSION)
                if (eat(T.DOT)) member()
                arguments()
            }
            else -> {
                if (eat(T.kw("this"))) expect(T.DOT, "'.'")
                name()
                expect(T.ASSIGN, "'='")
                expression()
            }
        }
        m.done(E.INITIALIZER)
    }

    /** At the `on` of `extension type on A {}`: `type` is a name there. */
    private fun isNamedType(step: Int): Boolean {
        return isWord(step, "on") && isIn(
            after(step),
            TokenSet.create(T.IDENT, T.kw("void")),
        )
    }

    /** At a declaration of variables, not at an expression: `A a = b`, but not `a ? b : c`. */
    private fun isVariable(): Boolean {
        var step = afterMetadata(here())
        if (isIn(step, FINAL_VAR)) return true
        if (isWord(step, "late")) {
            if (isIn(after(step), FINAL_VAR)) return true
            if (afterType(after(step))?.let(b::rawLookup) == T.IDENT) step = after(step)
        }
        val isConst = b.rawLookup(step) == T.kw("const")
        if (isConst) step = after(step)
        if (isWord(step, "await") && context.isAsync) return false
        val name = afterType(step)?.takeIf { b.rawLookup(it) == T.IDENT }
        if (name == null) return isConst && b.rawLookup(step) == T.IDENT && isIn(after(step), AFTER_NAME)
        // no space before the `?` of a type, as in `a ? b = c : d`
        val question = generateSequence(name - 1) { it - 1 }.first { !isTrivia(it) }
        if (b.rawLookup(question) == T.QUESTION && isTrivia(question - 1)) return false
        val next = after(name)
        if (isIn(next, AFTER_NAME) || b.rawLookup(next) == null) return true
        // the code of an unfinished line
        return !isWord(name, "as")
            && breaksBefore(next)
            && !isIn(
                next,
                TokenSet.orSet(DOTS, CASCADES, TokenSet.create(T.COLON)),
            )
    }

    /** The parts of an `import` or an `export` after its first URI. */
    private fun linkParts() {
        while (eat(T.kw("if"))) {
            if (expect(T.LPAREN, "'('")) {
                // the name of a setting of the compiler: `dart.library.io`
                while (eat(T.IDENT)) eat(T.DOT)
                if (eat(T.op("==")) && atAny(T.STRING_STARTS)) string()
                expect(T.RPAREN, "')'")
            }
            if (atAny(T.STRING_STARTS)) string()
        }
        eatSoft("deferred")
        if (eatSoft("as")) componentName()
        while (eatSoft("show") || eatSoft("hide")) {
            do name(E.SHOWN_NAME) while (eat(T.COMMA))
        }
    }

    /** `in a`: ends the node at [m]. */
    private fun loopSource(m: PsiBuilder.Marker) {
        advance()
        expression()
        m.done(E.FOR_IN_PART)
    }

    /** The number of tokens of the operator that the word `operator` at [step] declares. */
    private fun operatorLength(step: Int): Int? {
        if (!isWord(step, "operator")) return null
        val sign = after(step)
        return overloadableLength(sign)?.takeIf { b.rawLookup(after(sign + it - 1)) == T.LPAREN }
    }

    /** `final (a, b) = c`, or in a `for` `final (a, b) in c`. */
    private fun patternDeclaration(m: PsiBuilder.Marker) {
        metadata()
        advance()
        within(
            context.copy(declares = true),
        ) { pattern() }
        if (at(T.kw("in"))) {
            loopSource(m)
            return
        }
        expect(T.ASSIGN, "'='")
        expression()
        m.done(E.PATTERN_VARIABLE_DECLARATION)
    }

    private fun semicolon() {
        expect(T.SEMI, "';'")
    }

    private fun simpleStatement() {
        val m = mark()
        when {
            isPatternDeclaration() -> patternDeclaration(m)
            isPatternAssignment() -> {
                pattern()
                advance()
                expression()
                m.done(E.STATEMENT)
            }
            context.isAsync && atWord("yield") -> {
                softWord()
                eat(T.STAR)
                expression()
                m.done(E.STATEMENT)
            }
            isVariable() -> variables(m)
            at(T.kw("assert")) -> {
                advance()
                arguments()
                m.done(E.STATEMENT)
            }
            at(T.kw("break")) || at(T.kw("continue")) || at(T.kw("rethrow")) -> {
                advance()
                eat(T.IDENT)
                m.done(E.STATEMENT)
            }
            at(T.kw("return")) -> {
                advance()
                if (!at(T.SEMI)) expression()
                m.done(E.RETURN_STATEMENT)
            }
            else -> {
                m.drop()
                expression()
            }
        }
        semicolon()
    }

    private fun statement() {
        nested {
            val next = after(here())
            when {
                eat(T.SEMI) -> return
                at(T.LBRACE) && !isPatternAssignment() -> block()
                at(T.IDENT) && b.rawLookup(next) == T.COLON -> {
                    val m = mark()
                    componentName()
                    advance()
                    statement()
                    m.done(E.STATEMENT)
                }
                at(T.kw("for")) || (atWord("await") && b.rawLookup(next) == T.kw("for")) -> {
                    val m = mark()
                    eatSoft("await")
                    advance()
                    forHeader()
                    statement()
                    m.done(E.FOR_STATEMENT)
                }
                at(T.kw("if")) -> ifStatement()
                at(T.kw("while")) || at(T.kw("do")) -> whileStatement()
                at(T.kw("switch")) && atSwitchStatement() -> switchStatement()
                at(T.kw("try")) -> tryStatement()
                atLocalFunction() -> {
                    val m = mark()
                    metadata()
                    function(isMember = false)?.let(m::done)
                }
                else -> simpleStatement()
            }
        }
    }

    private inline fun statements(stop: () -> Boolean) {
        repeated(stop) { statement() }
    }

    private fun supertypes() {
        while (true) {
            when {
                at(T.kw("extends")) -> clause(E.SUPERCLASS)
                at(T.kw("with")) -> clause(E.MIXINS)
                atWord("implements") -> clause(E.INTERFACES)
                atWord("on") -> clause(E.ON_MIXINS)
                else -> return
            }
        }
    }

    private fun switchCase() {
        val m = mark()
        while (at(T.IDENT)) {
            componentName()
            advance()
        }
        val isCase = at(T.kw("case"))
        if (isCase) guardedPattern()
        if (!isCase) advance()
        expect(T.COLON, "':'")
        val body = mark()
        statements { at(T.RBRACE) || atCase() }
        body.done(E.BLOCK)
        m.done(E.SWITCH_CASE)
    }

    private fun switchStatement() {
        val m = mark()
        switchHeader()
        if (expect(T.LBRACE, "'{'")) {
            repeated(
                { at(T.RBRACE) },
            ) { if (atCase()) switchCase() }
            expect(T.RBRACE, "'}'")
        }
        m.done(E.STATEMENT)
    }

    private fun tryStatement() {
        val m = mark()
        advance()
        block()
        while (at(T.kw("catch")) || atWord("on")) {
            val part = mark()
            if (eatSoft("on")) type()
            if (at(T.kw("catch"))) catchPart()
            block()
            part.done(E.ON_PART)
        }
        if (eat(T.kw("finally"))) block()
        m.done(E.STATEMENT)
    }

    /** `typedef A<B> = C;`, or `typedef A b(C c);` */
    private fun typeAlias() {
        val next = after(here())
        val isAlias = at(T.IDENT) && b.rawLookup(afterAngles(next) ?: next) == T.ASSIGN
        if (!isAlias && functionName(here()) != here()) {
            val m = mark()
            type()
            m.done(E.RETURN_TYPE)
        }
        componentName()
        typeParameters()
        if (at(T.LPAREN)) formalParameters()
        if (eat(T.ASSIGN)) type()
        semicolon()
    }

    /** `class`, `mixin`, `enum`, `extension` or `typedef`: its node, or null. */
    private fun typeDeclaration(): IElementType? {
        val next = after(here())
        return when {
            eat(T.kw("class")) -> {
                classDeclaration()
                E.CLASS_DEFINITION
            }
            eat(T.kw("enum")) -> {
                classDeclaration(hasValues = true)
                E.ENUM_DEFINITION
            }
            atWord("mixin") && b.rawLookup(next) == T.IDENT -> {
                softWord()
                classDeclaration()
                E.MIXIN_DECLARATION
            }
            atWord("extension") && isIn(next, EXTENSION_STARTS) -> extension()
            atWord("typedef") && isIn(next, TYPE_STARTS) -> {
                softWord()
                typeAlias()
                E.FUNCTION_TYPE_ALIAS
            }
            else -> null
        }
    }

    private fun uri() {
        val m = mark()
        string()
        m.done(E.URI_ELEMENT)
    }

    /** `final A a = b, c`, from its annotations. In a `for`, also `final A a in b`. */
    private fun variables(m: PsiBuilder.Marker) {
        val access = mark()
        metadata()
        while (atModifier()) word()
        variables(m, access)
    }

    private fun variables(
        m: PsiBuilder.Marker,
        access: PsiBuilder.Marker,
    ) {
        if (afterType(here())?.let(b::rawLookup) == T.IDENT) type()
        componentName()
        access.done(E.VAR_ACCESS_DECLARATION)
        if (at(T.kw("in"))) {
            loopSource(m)
            return
        }
        initializer()
        while (eat(T.COMMA)) {
            val part = mark()
            componentName()
            initializer()
            part.done(E.VAR_DECLARATION_LIST_PART)
        }
        m.done(E.VAR_DECLARATION_LIST)
    }

    private fun whileStatement() {
        val m = mark()
        val isDo = eat(T.kw("do"))
        if (isDo) statement()
        expect(T.kw("while"), "'while'")
        condition()
        if (isDo) semicolon()
        if (!isDo) statement()
        m.done(E.STATEMENT)
    }
}

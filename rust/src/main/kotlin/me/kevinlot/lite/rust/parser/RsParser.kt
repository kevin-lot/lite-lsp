package me.kevinlot.lite.rust.parser

import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E

/** Rust parser, after the Rust reference: the items and the statements. */
class RsParser : RsExpressionParser() {
    private companion object {
        val CRATE_PATHS = TokenSet.create(
            T.kw("crate"),
            T.kw("self"),
            T.kw("super"),
        )

        /** The keywords that start an item, also in a block. */
        val ITEM_KEYWORDS = TokenSet.create(
            *listOf(
                "enum",
                "extern",
                "fn",
                "impl",
                "macro",
                "mod",
                "pub",
                "struct",
                "trait",
                "type",
                "use",
            )
                .map(T::kw)
                .toTypedArray(),
        )

        /** What follows `const` or `static` in an item: not in a block nor in a closure. */
        val AFTER_CONSTANT = TokenSet.orSet(
            ITEM_KEYWORDS,
            NAMES,
            TokenSet.create(T.kw("mut"), T.kw("unsafe")),
        )

        /** What follows a soft modifier such as `default` or `async`, else it is a name. */
        val AFTER_MODIFIER = TokenSet.orSet(
            ITEM_KEYWORDS,
            TokenSet.create(
                T.kw("const"),
                T.kw("static"),
                T.kw("unsafe"),
            ),
        )
        val ONLY_NAME = TokenSet.create(T.IDENT)
        val SELF_OR_NAME = TokenSet.create(T.IDENT, T.kw("self"))
        val MODIFIERS = setOf(
            "async",
            "auto",
            "default",
            "final",
            "safe",
        )
    }

    override fun block() {
        val m = mark()
        if (expect(T.LBRACE, "'{'")) {
            withStructLiterals(
                true,
            ) {
                innerAttributes()
                repeated({ at(T.RBRACE) }) { statement() }
            }
            expect(T.RBRACE, "'}'")
        }
        m.done(E.BLOCK)
    }

    override fun file() {
        innerAttributes()
        repeated({ false }) { item() }
    }

    /** `as a` */
    private fun alias() {
        if (!at(T.kw("as"))) return
        val m = mark()
        advance()
        name(NAMES)
        m.done(E.ALIAS)
    }

    /** At an item of a block, after its attributes. */
    private fun atItem(): Boolean {
        val next = after(here())
        return when {
            atAny(ITEM_KEYWORDS) -> true
            at(T.kw("const")) || at(T.kw("static")) -> isIn(next, AFTER_CONSTANT) && !isConstantClosure(next)
            at(T.kw("unsafe")) -> b.rawLookup(next) != T.LBRACE
            atWord("macro_rules") -> b.rawLookup(next) == T.EXCLAMATION
            atWord("union") -> b.rawLookup(next) == T.IDENT
            else -> isModifier(here())
        }
    }

    /** `{ … }` with items */
    private fun body() {
        if (!expect(T.LBRACE, "'{'")) return
        innerAttributes()
        repeated({ at(T.RBRACE) }) { item() }
        expect(T.RBRACE, "'}'")
    }

    private fun constant(m: PsiBuilder.Marker) {
        advance()
        eat(T.kw("mut"))
        name(NAMES)
        genericParameters()
        if (eat(T.COLON)) type()
        if (eat(T.ASSIGN)) expression()
        whereClause()
        expect(T.SEMI, "';'")
        m.done(E.CONSTANT)
    }

    private fun enumeration(m: PsiBuilder.Marker) {
        advance()
        name()
        genericParameters()
        whereClause()
        val body = mark()
        if (expect(T.LBRACE, "'{'")) {
            repeated({ at(T.RBRACE) }) { variant() }
            expect(T.RBRACE, "'}'")
        }
        body.done(E.ENUM_BODY)
        m.done(E.ENUM_ITEM)
    }

    /** `extern crate a as b;` */
    private fun externCrate(m: PsiBuilder.Marker) {
        advance()
        advance()
        name(SELF_OR_NAME)
        alias()
        expect(T.SEMI, "';'")
        m.done(E.EXTERN_CRATE_ITEM)
    }

    /** `{ a: A }` */
    private fun fields() {
        val m = mark()
        advance()
        repeated(
            { at(T.RBRACE) },
        ) {
            val field = mark()
            attributes()
            visibility()
            name()
            if (expect(T.COLON, "':'")) type()
            if (eat(T.ASSIGN)) expression()
            field.done(E.NAMED_FIELD_DECL)
            separator(T.RBRACE)
        }
        expect(T.RBRACE, "'}'")
        m.done(E.BLOCK_FIELDS)
    }

    private fun function(m: PsiBuilder.Marker) {
        advance()
        name()
        genericParameters()
        functionParameters()
        returnType()
        whereClause()
        if (!eat(T.SEMI)) block()
        m.done(E.FUNCTION)
    }

    /** `(&self, a: A)` */
    private fun functionParameters() {
        if (!isSelfParameter()) {
            parameters()
            return
        }
        val m = mark()
        advance()
        val self = mark()
        attributes()
        while (!at(T.kw("self"))) advance()
        advance()
        if (eat(T.COLON)) type()
        self.done(E.SELF_PARAMETER)
        if (eat(T.COMMA)) commaSeparated(T.RPAREN, T.COMMA) { parameter() }
        expect(T.RPAREN, "')'")
        m.done(E.VALUE_PARAMETER_LIST)
    }

    /** `impl<A> B for C { … }` */
    private fun implementation(m: PsiBuilder.Marker) {
        advance()
        if (isGenericParameters()) genericParameters()
        eat(T.kw("const"))
        if (b.rawLookup(after(here())) != T.LBRACE) eat(T.EXCLAMATION) // `impl ! {}` is for the type `!`
        implemented()
        if (eat(T.kw("for"))) type()
        whereClause()
        members()
        m.done(E.IMPL_ITEM)
    }

    /** The trait `A` of `impl A for B`, or the type `A` of `impl A`. */
    private fun implemented() {
        if (!atPath() || atDyn()) {
            type()
            return
        }
        val m = mark()
        path(PathArguments.TYPE)
        if (at(T.kw("for"))) {
            m.done(E.TRAIT_REF)
            return
        }
        typeOfPath(m, hasBounds = false)
    }

    /** At `async |a|` or `async move |a|`, after `const` or `static`. */
    private fun isConstantClosure(step: Int): Boolean {
        return isWord(step, "async") && isIn(
            after(step),
            TokenSet.create(T.LBRACE, T.OR, T.kw("move")),
        )
    }

    /** At `async`, `default`… before the rest of an item. */
    private fun isModifier(step: Int): Boolean {
        var next = step
        repeat(
            MODIFIERS.size,
        ) {
            if (MODIFIERS.none { isWord(next, it) }) return next != step && isIn(next, AFTER_MODIFIER)
            next = after(next)
        }
        return false
    }

    /** At `impl(crate) trait`. */
    private fun isRestriction(): Boolean {
        val open = after(here())
        return b.rawLookup(open) == T.LPAREN && isScope(open)
    }

    /** At `(crate)`, `(self)`, `(super)` or `(in a::b)`. */
    private fun isScope(open: Int): Boolean {
        val first = after(open)
        return b.rawLookup(first) == T.kw("in") || (isIn(first, CRATE_PATHS) && b.rawLookup(after(first)) == T.RPAREN)
    }

    /** At `(self`, `(&'a mut self`, `(#[a] self`… */
    private fun isSelfParameter(): Boolean {
        if (!at(T.LPAREN)) return false
        var step = after(here())
        while (b.rawLookup(step) == T.HASH) step = closing(after(step))?.let(::after) ?: return false
        if (b.rawLookup(step) == T.AND) step = after(step)
        if (b.rawLookup(step) == T.LIFETIME) step = after(step)
        if (b.rawLookup(step) == T.kw("mut")) step = after(step)
        return b.rawLookup(step) == T.kw("self") && b.rawLookup(after(step)) != T.COLON_COLON
    }

    private fun item() {
        nested {
            val m = mark()
            attributes()
            item(m)
        }
    }

    /** The item at [m], after its attributes. */
    private fun item(m: PsiBuilder.Marker) {
        visibility()
        if (at(T.kw("impl")) && isRestriction()) {
            advance()
            scope()
        }
        modifiers()
        when {
            at(T.LBRACE) -> {
                body()
                m.done(E.FOREIGN_MOD_ITEM)
            }
            at(T.kw("const")) || at(T.kw("static")) -> constant(m)
            at(T.kw("enum")) -> enumeration(m)
            at(T.kw("extern")) -> externCrate(m)
            at(T.kw("fn")) -> function(m)
            at(T.kw("impl")) -> implementation(m)
            at(T.kw("macro")) -> macro(m)
            at(T.kw("mod")) -> module(m)
            at(T.kw("struct")) || (atWord("union") && b.rawLookup(after(here())) == T.IDENT) -> structure(m)
            at(T.kw("trait")) -> trait(m)
            at(T.kw("type")) -> typeAlias(m)
            at(T.kw("use")) -> use(m)
            atWord("macro_rules") && b.rawLookup(after(here())) == T.EXCLAMATION -> macroRules(m)
            atPath() -> itemOfMacro(m)
            else -> {
                b.error("Item expected")
                m.drop()
            }
        }
    }

    /** `a::b! { … }`, whose expansion gives the items */
    private fun itemOfMacro(m: PsiBuilder.Marker) {
        path(PathArguments.NONE)
        if (!isMacroCall()) {
            b.error("Item expected")
            m.drop()
            return
        }
        macroCall(m).drop()
        eat(T.SEMI)
    }

    /** `let a: A = b else { … };` */
    private fun letDeclaration(m: PsiBuilder.Marker) {
        advance()
        alternatives()
        if (eat(T.COLON)) type()
        if (eat(T.ASSIGN)) expression()
        if (eat(T.kw("else"))) block()
        expect(T.SEMI, "';'")
        m.done(E.LET_DECL)
    }

    /** `macro a($b:expr) { … }` */
    private fun macro(m: PsiBuilder.Marker) {
        advance()
        name()
        if (at(T.LPAREN)) group()
        group()
        m.done(E.MACRO_2)
    }

    /** `macro_rules! a { … }` */
    private fun macroRules(m: PsiBuilder.Marker) {
        soft()
        advance()
        name()
        val isBlock = at(T.LBRACE)
        group()
        if (!isBlock) expect(T.SEMI, "';'")
        m.done(E.MACRO)
    }

    private fun members() {
        val m = mark()
        body()
        m.done(E.MEMBERS)
    }

    /** `default const async unsafe extern "C"` */
    private fun modifiers() {
        while (true) {
            val next = after(here())
            when {
                at(T.kw("const")) && (isIn(next, AFTER_MODIFIER) || isModifier(next)) -> advance()
                at(T.kw("extern")) && b.rawLookup(next) != T.kw("crate") -> externAbi()
                at(T.kw("unsafe")) -> advance()
                isModifier(here()) -> soft()
                else -> return
            }
        }
    }

    private fun module(m: PsiBuilder.Marker) {
        advance()
        name()
        val isDeclaration = eat(T.SEMI)
        if (!isDeclaration) body()
        m.done(if (isDeclaration) E.MOD_DECL_ITEM else E.MOD_ITEM)
    }

    /** The name of an item, one of [types]. */
    private fun name(types: TokenSet = ONLY_NAME) {
        if (!atAny(types)) {
            b.error("Name expected")
            return
        }
        advance()
    }

    /** `(crate)` or `(in a::b)` */
    private fun scope() {
        val m = mark()
        advance()
        eat(T.kw("in"))
        path(PathArguments.NONE)
        expect(T.RPAREN, "')'")
        m.done(E.VIS_RESTRICTION)
    }

    private fun separator(close: IElementType) {
        if (!eat(T.COMMA) && !at(close)) b.error("',' expected")
    }

    private fun statement() {
        nested {
            val m = mark()
            attributes()
            when {
                eat(T.SEMI) -> m.done(E.EMPTY_STMT)
                at(T.kw("let")) -> letDeclaration(m)
                atItem() -> item(m)
                else -> {
                    val isComplete = statementExpression()
                    if (!eat(T.SEMI) && !isComplete && !at(T.RBRACE)) b.error("';' expected")
                    m.done(E.EXPR_STMT)
                }
            }
        }
    }

    private fun structure(m: PsiBuilder.Marker) {
        if (!eat(T.kw("struct"))) soft()
        name()
        genericParameters()
        whereClause()
        val hasFields = at(T.LBRACE)
        if (hasFields) fields()
        if (at(T.LPAREN)) tupleFields()
        whereClause()
        if (!hasFields) expect(T.SEMI, "';'")
        m.done(E.STRUCT_ITEM)
    }

    private fun trait(m: PsiBuilder.Marker) {
        advance()
        name()
        genericParameters()
        boundsAfterColon()
        if (eat(T.ASSIGN)) {
            bounds()
            whereClause()
            expect(T.SEMI, "';'")
            m.done(E.TRAIT_ALIAS)
            return
        }
        whereClause()
        members()
        m.done(E.TRAIT_ITEM)
    }

    /** `(A, pub B)` */
    private fun tupleFields() {
        val m = mark()
        advance()
        commaSeparated(
            T.RPAREN,
            T.COMMA,
        ) {
            val field = mark()
            attributes()
            visibility()
            type()
            if (eat(T.ASSIGN)) expression()
            field.done(E.TUPLE_FIELD_DECL)
        }
        expect(T.RPAREN, "')'")
        m.done(E.TUPLE_FIELDS)
    }

    private fun typeAlias(m: PsiBuilder.Marker) {
        advance()
        name()
        genericParameters()
        boundsAfterColon()
        whereClause()
        if (eat(T.ASSIGN)) type()
        whereClause()
        expect(T.SEMI, "';'")
        m.done(E.TYPE_ALIAS)
    }

    private fun use(m: PsiBuilder.Marker) {
        advance()
        useTree()
        expect(T.SEMI, "';'")
        m.done(E.USE_ITEM)
    }

    /** `{a, b::c}` */
    private fun useGroup() {
        val m = mark()
        advance()
        nested { commaSeparated(T.RBRACE, T.COMMA) { useTree() } }
        expect(T.RBRACE, "'}'")
        m.done(E.USE_GROUP)
    }

    /** `a::b as c`, `a::*` or `a::{b, c}` */
    private fun useTree() {
        val m = mark()
        val hasPath = atAny(SEGMENTS) || (at(T.COLON_COLON) && isIn(after(here()), SEGMENTS))
        if (hasPath) path(PathArguments.NONE)
        val hasMore = eat(T.COLON_COLON) || !hasPath
        when {
            !hasMore -> alias()
            at(T.LBRACE) -> useGroup()
            else -> expect(T.STAR, "Name")
        }
        m.done(E.USE_SPECK)
    }

    private fun variant() {
        val m = mark()
        attributes()
        visibility()
        name()
        if (at(T.LBRACE)) fields()
        if (at(T.LPAREN)) tupleFields()
        if (eat(T.ASSIGN)) expression()
        m.done(E.ENUM_VARIANT)
        separator(T.RBRACE)
    }

    /** `pub` or `pub(crate)` */
    private fun visibility() {
        if (eat(T.kw("pub")) && at(T.LPAREN) && isScope(here())) scope()
    }
}

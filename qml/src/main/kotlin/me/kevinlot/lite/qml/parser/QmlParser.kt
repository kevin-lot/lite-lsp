package me.kevinlot.lite.qml.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiBuilderFactory
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.qml.QmlFile
import me.kevinlot.lite.qml.QmlLanguage
import me.kevinlot.lite.qml.psi.QmlPsiFactoryImpl
import me.kevinlot.lite.typescript.lexer.TsLexer
import me.kevinlot.lite.typescript.lexer.TsTokens as T
import me.kevinlot.lite.typescript.parser.TsElementTypes as JS
import me.kevinlot.lite.typescript.parser.TsParser
import me.kevinlot.lite.typescript.psi.TsPsiFactoryImpl

private val Q = QmlElementTypes

class QmlElementType(
    debugName: String,
) : IElementType(
    debugName,
    QmlLanguage,
)

/**
 * QML documents (and `.qmltypes`): imports, pragmas and object trees are parsed here; every JavaScript part (binding
 * values, handlers, functions) by the TypeScript/JavaScript parser this one extends.
 */
class QmlParser : TsParser(
    jsx = false,
) {
    private companion object {
        val STATEMENT_KEYWORDS = TokenSet.create(
            T.kw("if"),
            T.kw("switch"),
            T.kw("for"),
            T.kw("while"),
            T.kw("do"),
            T.kw("try"),
            T.kw("throw"),
            T.kw("return"),
        )
        val PROPERTY_MODIFIERS = setOf(
            "readonly",
            "required",
            "final",
            "virtual",
            "override",
        )
    }

    override fun file() {
        while (!b.eof()) {
            val before = b.currentOffset
            when {
                atWord("pragma") -> pragma()
                atKw("import") -> import()
                at(T.AT) -> annotation()
                identLike() -> objectDefinition()
                else -> {
                    b.error("object expected")
                    advance()
                }
            }
            eat(T.SEMICOLON)
            if (b.currentOffset == before) advance()
        }
    }

    /** `@Deprecated { reason: "…" }` before an object or a member. */
    private fun annotation() {
        val m = mark()
        advance()
        typeRef()
        if (at(T.LBRACE)) objectBody()
        m.done(Q.ANNOTATION)
    }

    /** `a.b: value`, `Type { }`, `Type on prop { }`, `group { }`. */
    private fun bindingOrObject() {
        val m = mark()
        when {
            startsObject(here()) -> objectDefinition(m)
            b.rawLookup(after(pathEnd(here()))) == T.LBRACE -> {
                propertyRef()
                objectBody()
                m.done(Q.GROUP)
            }
            else -> {
                propertyRef()
                if (expect(T.COLON, "':'")) bindingValue()
                m.done(Q.BINDING)
            }
        }
    }

    /** An object, a list of objects, a JavaScript block (handlers) or a JavaScript expression. */
    private fun bindingValue() {
        when {
            identLike() && startsObject(here()) -> objectDefinition()
            at(T.LBRACKET) && la(1) == T.IDENTIFIER && startsObject(after(here())) -> {
                val m = mark()
                advance()
                commaSeparated(
                    T.RBRACKET,
                    T.COMMA,
                ) { objectDefinition() }
                expect(T.RBRACKET, "']'")
                m.done(Q.OBJECT_LIST)
            }
            // `{ "key": value }` is an object; any other `{` a block (handlers)
            at(T.LBRACE) && la(2) == T.COLON && la(1).let { it == T.STRING || it == T.NUMBER } -> {
                expression()
                semi()
            }
            at(T.LBRACE) -> block()
            // `x: if (c) a; else b`, `x: switch (v) { … }`: a statement
            b.tokenType in STATEMENT_KEYWORDS -> statement()
            else -> {
                expression()
                semi()
            }
        }
    }

    private fun enum() {
        val m = mark()
        advance()
        expectIdent()
        expect(T.LBRACE, "'{'")
        while (!at(T.RBRACE) && !b.eof()) {
            val e = mark()
            expectIdent()
            if (eat(T.EQ)) {
                eat(T.MINUS)
                expect(T.NUMBER, "number")
            }
            e.done(Q.ENUM_MEMBER)
            if (!eat(T.COMMA)) break
        }
        expect(T.RBRACE, "'}'")
        m.done(Q.ENUM)
    }

    /** `import QtQuick 2.15`, `import QtQuick.Layouts as L`, `import "dir"`, `import "util.js" as Util`. */
    private fun import() {
        val m = mark()
        advance()
        when {
            at(T.STRING) -> advance()
            else -> {
                val uri = mark()
                expectIdent("module")
                while (at(T.DOT) && la(1) == T.IDENTIFIER) {
                    advance()
                    advance()
                }
                uri.done(Q.MODULE_URI)
            }
        }
        if (at(T.NUMBER)) advance()
        if (eatWord("as")) {
            expectIdent()
        }
        m.done(Q.IMPORT)
    }

    /** Valid code has each modifier once: the limit keeps a long line of modifiers linear. */
    private fun isPropertyDeclaration(): Boolean {
        val keywords = PROPERTY_MODIFIERS + "default"
        val index = (0..keywords.size).first { it == keywords.size || laText(it) !in keywords }
        val next = la(index + 1)
        return la(index) == T.IDENTIFIER && laText(index) == "property" && (next == T.IDENTIFIER || next == T.kw("var"))
    }

    private fun member() {
        nested { parseMember() }
    }

    private fun objectBody() {
        val m = mark()
        expect(T.LBRACE, "'{'")
        while (!at(T.RBRACE) && !b.eof()) {
            val before = b.currentOffset
            member()
            while (eat(T.SEMICOLON)) {
                /* separators */
            }
            if (b.currentOffset == before) {
                b.error("member expected")
                advance()
            }
        }
        expect(T.RBRACE, "'}'")
        m.done(Q.OBJECT_BODY)
    }

    /** `Type { … }`, `Type on prop { … }`: [m] is a new marker unless the caller made it. */
    private fun objectDefinition(m: PsiBuilder.Marker = mark()) {
        typeRef()
        if (eatWord("on")) {
            propertyRef()
        }
        objectBody()
        m.done(Q.OBJECT)
    }

    private fun parseMember() {
        when {
            at(T.AT) -> annotation()
            atWord("id") && la(1) == T.COLON -> {
                val m = mark()
                soft()
                advance()
                expectIdent()
                m.done(Q.ID)
            }
            isPropertyDeclaration() -> property()
            atWord("signal") && la(1) == T.IDENTIFIER -> signal()
            atKw("function") || (atWord("async") && la(1) == T.kw("function")) -> {
                val m = mark()
                eatWord("async")
                functionRest(m, JS.FUNCTION_DECLARATION)
            }
            atKw("enum") && la(1) == T.IDENTIFIER -> enum()
            atWord("component") && la(1) == T.IDENTIFIER && la(2) == T.COLON -> {
                val m = mark()
                soft()
                advance()
                advance()
                objectDefinition()
                m.done(Q.INLINE_COMPONENT)
            }
            atWord("required") && la(1) == T.IDENTIFIER && la(2) != T.IDENTIFIER && laText(1) != "property" -> {
                val m = mark()
                soft()
                propertyRef()
                m.done(Q.REQUIRED)
            }
            identLike() || nameLike() -> bindingOrObject()
            else -> {
                b.error("member expected")
                advance()
            }
        }
    }

    /** The step of the last name of the dotted path that starts at [step]. */
    private fun pathEnd(step: Int): Int {
        var last = step
        while (true) {
            val dot = after(last)
            val name = after(dot)
            if (b.rawLookup(dot) != T.DOT || (b.rawLookup(name) != T.IDENTIFIER && !isIn(name, T.NAME_LIKE))) {
                return last
            }
            last = name
        }
    }

    private fun pragma() {
        val m = mark()
        soft()
        expectIdent()
        if (eat(T.COLON)) do expectIdent() while (eat(T.COMMA))
        m.done(Q.PRAGMA)
    }

    private fun property() {
        val m = mark()
        while (!atWord("property")) {
            when {
                atKw("default") -> advance()
                else -> soft()
            }
        }
        soft()
        when {
            atWord("alias") -> soft()
            else -> {
                typeRef()
                if (eat(T.LT)) {
                    typeRef()
                    expect(T.GT, "'>'")
                }
            }
        }
        expectIdent()
        if (eat(T.COLON)) bindingValue()
        m.done(Q.PROPERTY)
    }

    private fun propertyName() {
        when {
            nameLike() -> advanceAsIdent()
            else -> b.error("property expected")
        }
    }

    private fun propertyRef() {
        var r = mark()
        propertyName()
        r = finish(r, Q.PROPERTY_REF)
        while (at(T.DOT)) {
            advance()
            propertyName()
            r = finish(r, Q.PROPERTY_REF)
        }
        r.drop()
    }

    /** `signal moved(int x, real y)` or `signal moved(x: int, y: real)`. */
    private fun signal() {
        val m = mark()
        soft()
        expectIdent()
        if (eat(T.LPAR)) {
            while (!at(T.RPAR) && !b.eof()) {
                val p = mark()
                when {
                    identLike() && la(1) == T.COLON -> {
                        advance()
                        advance()
                        typeRef()
                    }
                    else -> {
                        typeRef()
                        expectIdent()
                    }
                }
                p.done(Q.SIGNAL_PARAMETER)
                if (!eat(T.COMMA)) break
            }
            expect(T.RPAR, "')'")
        }
        m.done(Q.SIGNAL)
    }

    private fun startsObject(step: Int): Boolean {
        val last = pathEnd(step)
        val next = after(last)
        return rawText(last).first().isUpperCase() && (b.rawLookup(next) == T.LBRACE || isWord(next, "on"))
    }

    private fun typeRef() {
        val r = mark()
        expectIdent("type")
        while (at(T.DOT) && la(1) == T.IDENTIFIER) {
            advance()
            advance()
        }
        r.done(Q.TYPE_REF)
    }
}

class QmlParserDefinition : LiteParserDefinition(
    comments = T.COMMENTS,
    element = ::createElement,
    file = ::QmlFile,
    fileNode = QmlFileElementType,
    lexer = { TsLexer(jsx = false) },
    parser = ::QmlParser,
    strings = T.STRINGS,
    whitespaces = T.WHITESPACES,
) {
    private companion object {
        /** QML nodes get QML PSI; the embedded JavaScript gets the TypeScript/JavaScript PSI. */
        private fun createElement(node: ASTNode): PsiElement {
            if (node.elementType is QmlElementType) return QmlPsiFactoryImpl.create(node)
            return TsPsiFactoryImpl.create(node)
        }
    }
}

object QmlElementTypes {
    val PRAGMA = t("PRAGMA")

    val IMPORT = t("IMPORT")
    val MODULE_URI = t("MODULE_URI")
    val OBJECT = t("OBJECT") // Type { … }
    val OBJECT_BODY = t("OBJECT_BODY")
    val OBJECT_LIST = t("OBJECT_LIST") // [ A {}, B {} ]
    val TYPE_REF = t("TYPE_REF")
    val ID = t("ID") // id: name
    val PROPERTY = t("PROPERTY") // [default|required|readonly] property type name[: value]
    val SIGNAL = t("SIGNAL")
    val SIGNAL_PARAMETER = t("SIGNAL_PARAMETER")
    val ENUM = t("ENUM")
    val ENUM_MEMBER = t("ENUM_MEMBER")
    val INLINE_COMPONENT = t("INLINE_COMPONENT") // component Name: Base { … }
    val REQUIRED = t("REQUIRED") // required name (makes an inherited property required)
    val BINDING = t("BINDING") // a.b: value
    val GROUP = t("GROUP") // font { bold: true }
    val PROPERTY_REF = t("PROPERTY_REF") // a.b on the left of a binding (also `on x`)
    val ANNOTATION = t("ANNOTATION") // @Deprecated { … }
    val DECLARATIONS = TokenSet.create(
        ID,
        PROPERTY,
        SIGNAL,
        SIGNAL_PARAMETER,
        ENUM,
        ENUM_MEMBER,
        INLINE_COMPONENT,
    )

    private fun t(name: String): QmlElementType {
        return QmlElementType(name)
    }
}

object QmlFileElementType : IFileElementType(
    "LITE_QML_FILE",
    QmlLanguage,
) {
    // null for an empty file: its tree has no node
    override fun doParseContents(
        chameleon: ASTNode,
        psi: PsiElement,
    ): ASTNode? {
        val lexer = TsLexer(jsx = false)
        val builder = PsiBuilderFactory
            .getInstance()
            .createBuilder(
                psi.project,
                chameleon,
                lexer,
                language,
                chameleon.chars,
            )
        return QmlParser()
            .parse(this, builder)
            .firstChildNode
    }
}

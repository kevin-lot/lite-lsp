package me.kevinlot.lite.proto.parser

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.proto.lexer.PbTokens as T
import me.kevinlot.lite.proto.parser.PbElementTypes as E

/**
 * Protocol Buffers parser, after the specifications of proto2, proto3 and the editions. A keyword is a name where a
 * name is expected.
 */
class PbParser : LiteParser(
    comments = T.COMMENTS,
) {
    private companion object {
        val LABELS = TokenSet.create(
            T.kw("optional"),
            T.kw("repeated"),
            T.kw("required"),
        )
        val IMPORT_MODIFIERS = TokenSet.create(
            T.kw("option"),
            T.kw("public"),
            T.kw("weak"),
        )
        val STATEMENT_PARTS = TokenSet.create(
            T.ASSIGN,
            T.COMMA,
            T.ID,
            T.MINUS,
            T.NUMBER,
            T.STRING,
            T.kw("max"),
            T.kw("to"),
        )
        val VISIBILITIES = TokenSet.create(T.kw("export"), T.kw("local"))
        val VISIBLE = TokenSet.create(T.kw("enum"), T.kw("message"))
    }

    override fun file() {
        repeated({ false }) { topLevel() }
    }

    /** `{ … }`, with an [entry] in each turn. */
    private fun body(
        type: IElementType,
        entry: () -> Unit,
    ) {
        if (!at(T.LBRACE)) {
            b.error("'{' expected")
            return
        }
        val m = mark()
        advance()
        nestedContent { repeated(
            { at(T.RBRACE) },
        ) { if (!eat(T.SEMI)) entry() } }
        expect(T.RBRACE, "'}'")
        m.done(type)
    }

    /** The value `{ a: 1 b { … } }` of an option: Lite does not read it. */
    private fun braces() {
        var open = 0
        do {
            if (at(T.LBRACE)) open++
            if (at(T.RBRACE)) open--
            advance()
        } while (open > 0 && !b.eof())
        if (open > 0) b.error("'}' expected")
    }

    /** A keyword, a name and a body. */
    private fun definition(
        type: IElementType,
        body: IElementType,
        entry: () -> Unit,
    ) {
        val m = mark()
        advance()
        name()
        body(body, entry)
        m.done(type)
    }

    /** `;`, or the next line when there is none: what is left of the line is not a statement. */
    private fun endStatement() {
        if (eat(T.SEMI)) return
        b.error("';' expected")
        while (!b.eof() && !at(T.SEMI) && !at(T.RBRACE) && !onNewLine()) {
            skip()
        }
        eat(T.SEMI)
    }

    private fun enumDefinition() {
        definition(
            E.ENUM_DEFINITION,
            E.ENUM_BODY,
        ) {
            when (b.tokenType) {
                T.kw("option") -> option()
                T.kw("reserved") -> statement()
                else -> enumValue()
            }
        }
    }

    private fun enumValue() {
        if (!atAny(T.NAMES)) return
        val m = mark()
        name()
        number()
        endStatement()
        m.done(E.ENUM_VALUE)
    }

    private fun extend() {
        val m = mark()
        advance()
        typeName(E.MESSAGE_TYPE_NAME)
        body(E.EXTEND_BODY) { field() }
        m.done(E.EXTEND_DEFINITION)
    }

    /** `optional Type name = 1 [options];`, `map<K, V> name = 1;` or `optional group Name = 1 { … }`. */
    private fun field() {
        if (!atAny(T.NAMES) && !at(T.DOT)) return
        val m = mark()
        if (atAny(LABELS)) advance()
        if (eat(T.kw("group"))) {
            name()
            number()
            messageBody()
            m.done(E.GROUP_DEFINITION)
            return
        }
        val type = if (at(T.kw("map")) && la(1) == T.LT) E.MAP_FIELD else E.SIMPLE_FIELD
        when (type) {
            E.MAP_FIELD -> mapType()
            else -> typeName(E.TYPE_NAME)
        }
        name()
        number()
        endStatement()
        m.done(type)
    }

    private fun import() {
        val m = mark()
        advance()
        if (atAny(IMPORT_MODIFIERS)) advance()
        if (at(T.STRING)) {
            val path = mark()
            strings()
            path.done(E.IMPORT_NAME)
        }
        endStatement()
        m.done(E.IMPORT_STATEMENT)
    }

    private fun mapType() {
        advance()
        advance()
        typeName(E.TYPE_NAME)
        expect(T.COMMA, "','")
        typeName(E.TYPE_NAME)
        expect(T.GT, "'>'")
    }

    private fun message() {
        val m = mark()
        advance()
        name()
        messageBody()
        m.done(E.MESSAGE_DEFINITION)
    }

    private fun messageBody() {
        body(E.MESSAGE_BODY, ::messageEntry)
    }

    private fun messageEntry() {
        visibility()
        when (b.tokenType) {
            T.kw("enum") -> enumDefinition()
            T.kw("extend") -> extend()
            T.kw("extensions"),
            T.kw("reserved") -> statement()
            T.kw("message") -> message()
            T.kw("oneof") -> oneof()
            T.kw("option") -> option()
            else -> field()
        }
    }

    /** `rpc Name(stream Request) returns (Response);`, or its options in place of the `;`. */
    private fun method() {
        val m = mark()
        advance()
        name()
        methodType()
        expect(T.kw("returns"), "'returns'")
        methodType()
        when {
            at(T.LBRACE) -> body(
                E.METHOD_OPTIONS,
            ) { if (at(T.kw("option"))) option() }
            else -> endStatement()
        }
        m.done(E.SERVICE_METHOD)
    }

    private fun methodType() {
        if (!expect(T.LPAREN, "'('")) return
        if (at(T.kw("stream")) && la(1) != T.RPAREN) advance()
        typeName(E.MESSAGE_TYPE_NAME)
        expect(T.RPAREN, "')'")
    }

    @IgnorableReturnValue
    private fun name(): Boolean {
        if (!atAny(T.NAMES)) {
            b.error("name expected")
            return false
        }
        soft(T.ID)
        return true
    }

    /** `= 1 [options]`, after the name of a field or of an enum value. */
    private fun number() {
        if (!expect(T.ASSIGN, "'='")) return
        eat(T.MINUS)
        expect(T.NUMBER, "number")
        options()
    }

    private fun oneof() {
        definition(
            E.ONEOF_DEFINITION,
            E.ONEOF_BODY,
        ) {
            when (b.tokenType) {
                T.kw("option") -> option()
                else -> field()
            }
        }
    }

    private fun option() {
        val m = mark()
        advance()
        optionExpression()
        endStatement()
        m.done(E.OPTION_STATEMENT)
    }

    private fun optionExpression() {
        val m = mark()
        path(E.OPTION_NAME, ::optionNamePart)
        if (expect(T.ASSIGN, "'='")) value()
        m.done(E.OPTION_EXPRESSION)
    }

    /** `name`, or `(a.b.extension)`. */
    private fun optionNamePart(): Boolean {
        if (!eat(T.LPAREN)) return name()
        typeName(E.EXTENSION_NAME)
        return expect(T.RPAREN, "')'")
    }

    private fun options() {
        if (!at(T.LBRACK)) return
        val m = mark()
        advance()
        commaSeparated(T.RBRACK, T.COMMA) { optionExpression() }
        expect(T.RBRACK, "']'")
        m.done(E.OPTION_LIST)
    }

    private fun packageStatement() {
        val m = mark()
        advance()
        path(E.PACKAGE_NAME, ::name)
        endStatement()
        m.done(E.PACKAGE_STATEMENT)
    }

    /** `a.b.c`: each part is in a node with all the parts before it. */
    private fun path(
        type: IElementType,
        part: () -> Boolean,
    ) {
        var m = mark()
        if (!part()) {
            m.drop()
            return
        }
        m = finish(m, type)
        var found = true
        while (found && at(T.DOT)) {
            advance()
            found = part()
            m = finish(m, type)
        }
        m.drop()
    }

    private fun service() {
        definition(
            E.SERVICE_DEFINITION,
            E.SERVICE_BODY,
        ) {
            when (b.tokenType) {
                T.kw("option") -> option()
                T.kw("rpc") -> method()
            }
        }
    }

    /** One token, or all of a `{ … }`. */
    private fun skip() {
        when {
            at(T.LBRACE) -> braces()
            else -> advance()
        }
    }

    /** `syntax = "proto3";`, `reserved 1, 5 to 9, "old";`, `extensions 100 to max [options];`. */
    private fun statement() {
        val m = mark()
        advance()
        while (atAny(STATEMENT_PARTS) || (atAny(T.KEYWORD_SET) && !onNewLine())) advance()
        options()
        endStatement()
        m.done(E.STATEMENT)
    }

    /** Strings one after the other are one string. */
    private fun strings() {
        while (at(T.STRING)) advance()
    }

    private fun topLevel() {
        visibility()
        when (b.tokenType) {
            T.SEMI -> advance()
            T.kw("edition"),
            T.kw("syntax") -> statement()
            T.kw("enum") -> enumDefinition()
            T.kw("extend") -> extend()
            T.kw("import") -> import()
            T.kw("message") -> message()
            T.kw("option") -> option()
            T.kw("package") -> packageStatement()
            T.kw("service") -> service()
        }
    }

    /** `a.b.C`, or `.a.b.C` from the root. */
    private fun typeName(type: IElementType) {
        val m = mark()
        eat(T.DOT)
        path(E.SYMBOL_PATH, ::name)
        m.done(type)
    }

    private fun value() {
        when {
            at(T.LBRACE) -> braces()
            at(T.STRING) -> strings()
            else -> {
                eat(T.MINUS)
                if (!eat(T.NUMBER)) name()
            }
        }
    }

    /** `export` or `local`, before `enum` or `message`. */
    private fun visibility() {
        if (atAny(VISIBILITIES) && la(1).let { it != null && it in VISIBLE }) advance()
    }
}

package me.kevinlot.lite.proto.lexer

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.proto.PbLanguage

class PbTokenType(
    debugName: String,
) : IElementType(
    debugName,
    PbLanguage,
)

object PbTokens {
    val BLOCK_COMMENT = PbTokenType("BLOCK_COMMENT")
    val ID = PbTokenType("ID")
    val LINE_COMMENT = PbTokenType("LINE_COMMENT")
    val NUMBER = PbTokenType("NUMBER")
    val STRING = PbTokenType("STRING")
    val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE

    /** Each one can also be a name: `message message {}` is valid. */
    val KEYWORDS: Map<String, PbTokenType> = listOf(
        "default",
        "edition",
        "enum",
        "export",
        "extend",
        "extensions",
        "false",
        "group",
        "import",
        "json_name",
        "local",
        "map",
        "max",
        "message",
        "oneof",
        "option",
        "optional",
        "package",
        "public",
        "repeated",
        "required",
        "reserved",
        "returns",
        "rpc",
        "service",
        "stream",
        "syntax",
        "to",
        "true",
        "weak",
    )
        .associateWith { PbTokenType(it.uppercase() + "_KEYWORD") }

    val OPERATORS: Map<String, PbTokenType> = "( ) , - . / : ; < = > [ ] { }"
        .split(' ')
        .associateWith(::PbTokenType)

    val ASSIGN = op("=")
    val COMMA = op(",")
    val DOT = op(".")
    val GT = op(">")
    val LBRACE = op("{")
    val LBRACK = op("[")
    val LPAREN = op("(")
    val LT = op("<")
    val MINUS = op("-")
    val RBRACE = op("}")
    val RBRACK = op("]")
    val RPAREN = op(")")
    val SEMI = op(";")

    val COMMENTS = TokenSet.create(BLOCK_COMMENT, LINE_COMMENT)
    val KEYWORD_SET: TokenSet = TokenSet.create(*KEYWORDS.values.toTypedArray())
    val NAMES: TokenSet = TokenSet.orSet(TokenSet.create(ID), KEYWORD_SET)
    val STRINGS = TokenSet.create(STRING)

    fun kw(word: String): PbTokenType {
        return KEYWORDS.getValue(word)
    }

    fun op(text: String): PbTokenType {
        return OPERATORS.getValue(text)
    }
}

package me.kevinlot.lite.rust.lexer

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.rust.RsLanguage

class RsTokenType(
    debugName: String,
) : IElementType(
    debugName,
    RsLanguage,
)

object RsTokens {
    val BLOCK_COMMENT = RsTokenType("BLOCK_COMMENT")
    val BOOLEAN = RsTokenType("BOOLEAN")
    val BYTE = RsTokenType("BYTE")
    val BYTE_STRING = RsTokenType("BYTE_STRING") // also `c"…"`: its type is not `str`
    val CHARACTER = RsTokenType("CHARACTER")
    val DOC_COMMENT = RsTokenType("DOC_COMMENT")
    val FLOAT = RsTokenType("FLOAT")
    val IDENT = RsTokenType("IDENT")
    val INTEGER = RsTokenType("INTEGER")
    val LIFETIME = RsTokenType("LIFETIME")
    val LINE_COMMENT = RsTokenType("LINE_COMMENT")
    val SOFT_KEYWORD = RsTokenType("SOFT_KEYWORD") // `async`, `union`…: a name for the lexer
    val STRING = RsTokenType("STRING")
    val UNDERSCORE = RsTokenType("_")

    /**
     * `&&`, `||`, `<`, `<=`, `>>=`… are many tokens: `&&a`, `|| a` and `A<B<C>>` have another meaning. The parser joins
     * them.
     */
    val OPERATORS: Map<String, RsTokenType> = (
        "! != # $ % %= & &= ( ) * *= + += , - -= -> . .. ... ..= / /= : :: ; < = == => > ? @ [ ] ^ ^= { | |= } ~"
    )
        .split(' ')
        .associateWith(::RsTokenType)

    val KEYWORDS: Map<String, RsTokenType> = (
        "Self as box break const continue crate else enum extern fn for if impl in let loop macro match mod move "
        + "mut pub ref return "
        + "self static struct super trait type unsafe use where while yield"
    )
        .split(' ')
        .associateWith(::RsTokenType)

    val AND = op("&")
    val ASSIGN = op("=")
    val AT = op("@")
    val COLON = op(":")
    val COLON_COLON = op("::")
    val COMMA = op(",")
    val DOT = op(".")
    val EXCLAMATION = op("!")
    val GT = op(">")
    val HASH = op("#")
    val LBRACE = op("{")
    val LBRACK = op("[")
    val LPAREN = op("(")
    val LT = op("<")
    val OR = op("|")
    val PLUS = op("+")
    val QUESTION = op("?")
    val RBRACE = op("}")
    val RBRACK = op("]")
    val RPAREN = op(")")
    val SEMI = op(";")
    val STAR = op("*")

    val COMMENTS = TokenSet.create(BLOCK_COMMENT, DOC_COMMENT, LINE_COMMENT)
    val KEYWORD_SET = TokenSet.create(*KEYWORDS.values.toTypedArray())
    val LITERALS = TokenSet.create(
        BOOLEAN,
        BYTE,
        BYTE_STRING,
        CHARACTER,
        FLOAT,
        INTEGER,
        STRING,
    )
    val OPENINGS = TokenSet.create(LBRACE, LBRACK, LPAREN)
    val OPERATOR_SET = TokenSet.create(*OPERATORS.values.toTypedArray())
    val STRINGS = TokenSet.create(BYTE_STRING, STRING)

    fun kw(word: String): RsTokenType {
        return KEYWORDS.getValue(word)
    }

    fun op(text: String): RsTokenType {
        return OPERATORS.getValue(text)
    }
}

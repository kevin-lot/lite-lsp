package me.kevinlot.lite.dart

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

class DartTokenType(
    debugName: String,
) : IElementType(
    debugName,
    DartLanguage,
)

object DartTokens {
    val BLOCK_COMMENT = DartTokenType("BLOCK_COMMENT")
    val DOC_COMMENT = DartTokenType("DOC_COMMENT")
    val DOLLAR = DartTokenType("$") // starts `$name` or `${expr}` inside a string
    val IDENT = DartTokenType("IDENT")
    val LINE_COMMENT = DartTokenType("LINE_COMMENT")
    val NUMBER = DartTokenType("NUMBER")
    val RAW_STRING = DartTokenType("RAW_STRING")
    val STRING_BEGIN = DartTokenType("STRING_BEGIN")
    val STRING_END = DartTokenType("STRING_END")
    val STRING_TEXT = DartTokenType("STRING_TEXT")
    val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE

    private val RESERVED = (
        "assert break case catch class const continue default do else enum extends false final finally for if in is "
        + "new null rethrow "
        + "return super switch this throw true try var void while with"
    )
        .split(' ')

    private val SOFT = (
        "abstract as async augment await base covariant deferred export extension external factory get hide "
        + "implements import "
        + "interface late library macro mixin native of on operator part required sealed set show static sync type "
        + "typedef when yield"
    )
        .split(' ')

    /** `>` is always alone: `>=` and `>>` are two tokens, for `List<List<int>>`. */
    val OPERATORS: Map<String, DartTokenType> = (
        "! != # % %= & && &&= &= ( ) * *= + ++ += , - -- -= . .. ... ...? / /= : ; < << <<= <= = == => > ? ?. ?.. "
        + "?? ??= @ [ ] ^ ^= "
        + "{ | |= || ||= } ~ ~/ ~/="
    )
        .split(' ')
        .associateWith(::DartTokenType)

    val KEYWORDS: Map<String, DartTokenType> = RESERVED.associateWith(::DartTokenType)

    /** The keywords that are names, except at some places: the lexer does not know them. */
    val SOFT_KEYWORDS: Map<String, DartTokenType> = SOFT.associateWith(::DartTokenType)

    val ARROW = op("=>")
    val ASSIGN = op("=")
    val AT = op("@")
    val COLON = op(":")
    val COMMA = op(",")
    val DOT = op(".")
    val EXCLAMATION = op("!")
    val GT = op(">")
    val LBRACE = op("{")
    val LBRACK = op("[")
    val LPAREN = op("(")
    val LT = op("<")
    val QUESTION = op("?")
    val RBRACE = op("}")
    val RBRACK = op("]")
    val RPAREN = op(")")
    val SEMI = op(";")
    val STAR = op("*")

    val COMMENTS = TokenSet.create(BLOCK_COMMENT, DOC_COMMENT, LINE_COMMENT)
    val KEYWORD_SET = TokenSet.create(*KEYWORDS.values.toTypedArray())
    val SOFT_KEYWORD_SET = TokenSet.create(*SOFT_KEYWORDS.values.toTypedArray())
    val STRING_STARTS = TokenSet.create(RAW_STRING, STRING_BEGIN)
    val STRINGS = TokenSet.create(
        RAW_STRING,
        STRING_BEGIN,
        STRING_END,
        STRING_TEXT,
    )

    /** The operators that have a color: not the brackets, nor the punctuation. */
    val OPERATOR_SET = TokenSet.andNot(
        TokenSet.create(*OPERATORS.values.toTypedArray()),
        TokenSet.create(
            ARROW,
            AT,
            COLON,
            COMMA,
            DOT,
            LBRACE,
            LBRACK,
            LPAREN,
            QUESTION,
            RBRACE,
            RBRACK,
            RPAREN,
            SEMI,
            op("#"),
            op(".."),
            op("..."),
            op("...?"),
            op("?."),
            op("?.."),
        ),
    )

    /** The token of the keyword [word], also of one that is a name for the lexer. */
    fun kw(word: String): DartTokenType {
        return KEYWORDS[word] ?: SOFT_KEYWORDS.getValue(word)
    }

    fun op(text: String): DartTokenType {
        return OPERATORS.getValue(text)
    }
}

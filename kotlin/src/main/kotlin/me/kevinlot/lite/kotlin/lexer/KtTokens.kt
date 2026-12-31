package me.kevinlot.lite.kotlin.lexer

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.kotlin.KtLanguage

class KtTokenType(
    debugName: String,
) : IElementType(
    debugName,
    KtLanguage,
)

object KtTokens {
    val BLOCK_COMMENT = KtTokenType("BLOCK_COMMENT")
    val CHARACTER = KtTokenType("CHARACTER")
    val DOC_COMMENT = KtTokenType("DOC_COMMENT")
    val DOLLAR = KtTokenType("$") // starts `$name` or `${expr}` inside a string
    val ESCAPE = KtTokenType("ESCAPE")
    val FLOAT = KtTokenType("FLOAT")
    val IDENT = KtTokenType("IDENT")
    val INTEGER = KtTokenType("INTEGER")
    val LINE_COMMENT = KtTokenType("LINE_COMMENT")
    val SHEBANG = KtTokenType("SHEBANG")
    val STRING_BEGIN = KtTokenType("STRING_BEGIN")
    val STRING_END = KtTokenType("STRING_END")
    val STRING_TEXT = KtTokenType("STRING_TEXT")
    val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE

    private val HARD = (
        "as as? break class continue do else false for fun if in !in interface is !is null object package "
        + "return super this throw true try typealias typeof val var when while"
    )
        .split(' ')

    private val MODIFIERS = (
        "abstract actual annotation companion const crossinline data enum expect external final infix inline "
        + "inner internal lateinit noinline open operator out override private protected public reified sealed "
        + "suspend tailrec value vararg"
    )
        .split(' ')

    private val SOFT = (
        "all by catch constructor context contract delegate dynamic field file finally get import init param "
        + "property receiver set setparam where"
    )
        .split(' ')

    /** `?.`, `?:` and `!!` are two tokens: `A?.(B) -> C` and `!!a` have another meaning. */
    val OPERATORS: Map<String, KtTokenType> = (
        "! != !== # % %= & && ( ) * *= + ++ += , - -- -= -> . .. ..< / /= : :: ; < <= = == === > >= ? @ [ ] { | || }"
    )
        .split(' ')
        .associateWith(::KtTokenType)

    val KEYWORDS: Map<String, KtTokenType> = HARD.associateWith(::KtTokenType)

    /** The keywords that are names, except at some places: the lexer does not know them. */
    val SOFT_KEYWORDS: Map<String, KtTokenType> = (MODIFIERS + SOFT).associateWith(::KtTokenType)

    val AND = op("&")
    val ARROW = op("->")
    val ASSIGN = op("=")
    val AT = op("@")
    val COLON = op(":")
    val COLON_COLON = op("::")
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

    val COMMENTS = TokenSet.create(
        BLOCK_COMMENT,
        DOC_COMMENT,
        LINE_COMMENT,
        SHEBANG,
    )
    val KEYWORD_SET = TokenSet.create(*KEYWORDS.values.toTypedArray())
    val MODIFIER_WORDS = MODIFIERS.toSet()
    val SOFT_KEYWORD_SET = TokenSet.create(*SOFT_KEYWORDS.values.toTypedArray())
    val STRINGS = TokenSet.create(CHARACTER, STRING_TEXT)
    val VAL_VAR = TokenSet.create(kw("val"), kw("var"))
    val WHITESPACES = TokenSet.create(WHITE_SPACE)

    /** The operators that have a color: not the brackets, nor the punctuation. */
    val OPERATOR_SET = TokenSet.andNot(
        TokenSet.create(*OPERATORS.values.toTypedArray()),
        TokenSet.create(
            AND,
            ARROW,
            AT,
            COLON,
            COLON_COLON,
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
            op("|"),
        ),
    )

    /** The token of the keyword [word], also of one that is a name for the lexer. */
    fun kw(word: String): KtTokenType {
        return KEYWORDS[word] ?: SOFT_KEYWORDS.getValue(word)
    }

    fun op(text: String): KtTokenType {
        return OPERATORS.getValue(text)
    }
}

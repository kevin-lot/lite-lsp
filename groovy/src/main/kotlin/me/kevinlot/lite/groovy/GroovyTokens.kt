package me.kevinlot.lite.groovy

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

class GroovyTokenType(
    debugName: String,
) : IElementType(
    debugName,
    GroovyLanguage,
)

object GroovyTokens {
    val BLOCK_COMMENT = GroovyTokenType("BLOCK_COMMENT")
    val DOC_COMMENT = GroovyTokenType("DOC_COMMENT")
    val DOLLAR = GroovyTokenType("$") // starts `$name` or `${expr}` inside a string
    val GSTRING_BEGIN = GroovyTokenType("GSTRING_BEGIN")
    val GSTRING_END = GroovyTokenType("GSTRING_END")
    val GSTRING_TEXT = GroovyTokenType("GSTRING_TEXT")
    val IDENT = GroovyTokenType("IDENT")
    val LINE_COMMENT = GroovyTokenType("LINE_COMMENT")
    val LINE_JOIN = GroovyTokenType("LINE_JOIN") // `\` at the end of a line
    val NUMBER = GroovyTokenType("NUMBER")
    val SHEBANG = GroovyTokenType("SHEBANG")
    val STRING = GroovyTokenType("STRING") // a whole string, without code
    val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE

    /** The keywords that are names at other places: `def record = 1`. */
    private val CONTEXTUAL = "as in module permits record sealed trait val var yield".split(' ')

    private val PRIMITIVES = "boolean byte char double float int long short void".split(' ')

    private val RESERVED = (
        "abstract assert break case catch class const continue def default do else enum extends false final finally "
        + "for goto if "
        + "implements "
        + "import instanceof interface native new non-sealed null package private protected public return static "
        + "strictfp super switch "
        + "synchronized this threadsafe throw throws transient true try volatile while"
    )
        .split(' ')

    val KEYWORDS: Map<String, GroovyTokenType> = (CONTEXTUAL + PRIMITIVES + RESERVED).associateWith(::GroovyTokenType)

    /** `<<` and `>>` are two tokens: `>>` also closes the types of `List<List<A>>`. */
    val OPERATORS: Map<String, GroovyTokenType> = (
        "! !== != !in !instanceof % %= & && &= ( ) * ** **= *. *= + ++ += , - -- -= -> . .& .. ... ..< / /= : :: ; "
        + "< <.. <..< <<= <= "
        + "<=> "
        + "= == === ==> ==~ =~ > >= >>= >>>= ? ?. ?: ?= ??. @ [ ] ^ ^= { | |= || } ~"
    )
        .split(' ')
        .associateWith(::GroovyTokenType)

    val ARROW = op("->")
    val ASSIGN = op("=")
    val AT = op("@")
    val COLON = op(":")
    val COMMA = op(",")
    val DOT = op(".")
    val ELLIPSIS = op("...")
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
    val CONTEXTUAL_SET = TokenSet.create(*CONTEXTUAL.map(::kw).toTypedArray())
    val KEYWORD_SET = TokenSet.create(*KEYWORDS.values.toTypedArray())
    val PRIMITIVE_SET = TokenSet.create(*PRIMITIVES.map(::kw).toTypedArray())
    val STRINGS = TokenSet.create(
        GSTRING_BEGIN,
        GSTRING_END,
        GSTRING_TEXT,
        STRING,
    )
    val WHITESPACES = TokenSet.create(LINE_JOIN, WHITE_SPACE)

    /** The name of a variable, a type or a parameter. */
    val PLAIN_NAMES = TokenSet.orSet(TokenSet.create(IDENT), CONTEXTUAL_SET)

    /** The name of a declaration, which can be a string: `def "spock style name"()`. */
    val NAMES = TokenSet.orSet(PLAIN_NAMES, TokenSet.create(STRING))

    /** The name after `.`: also a keyword (`a.class`) or a string (`map.'b'`). */
    val MEMBER_NAMES = TokenSet.orSet(NAMES, KEYWORD_SET)

    /** The operators that have a color: not the brackets, nor the punctuation. */
    val OPERATOR_SET = TokenSet.andNot(
        TokenSet.create(*OPERATORS.values.toTypedArray()),
        TokenSet.create(
            AT,
            COLON,
            COMMA,
            DOT,
            ELLIPSIS,
            LBRACE,
            LBRACK,
            LPAREN,
            RBRACE,
            RBRACK,
            RPAREN,
            SEMI,
            op("*."),
            op(".&"),
            op("::"),
            op("?."),
            op("??."),
        ),
    )

    fun kw(word: String): GroovyTokenType {
        return KEYWORDS.getValue(word)
    }

    fun op(text: String): GroovyTokenType {
        return OPERATORS.getValue(text)
    }
}

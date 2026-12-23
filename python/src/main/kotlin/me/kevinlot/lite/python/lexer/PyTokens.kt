package me.kevinlot.lite.python.lexer

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.python.PyLanguage

data class PyOperator(
    val token: IElementType,
    val length: Int,
)

class PyTokenType(
    debugName: String,
) : IElementType(
    debugName,
    PyLanguage,
)

/** The words `match`, `case`, `type` and `lazy` are names for the lexer. The parser makes them [SOFT_KEYWORD] where they are keywords. */
object PyTokens {
    val BAD_CHARACTER: IElementType = TokenType.BAD_CHARACTER
    val COMMENT = PyTokenType("COMMENT")
    val DOCSTRING = PyTokenType("DOCSTRING")
    val IDENTIFIER = PyTokenType("IDENTIFIER")

    /** A `\` at the end of a line: the statement goes on after it. */
    val LINE_JOIN = PyTokenType("LINE_JOIN")

    val NUMBER = PyTokenType("NUMBER")
    val SOFT_KEYWORD = PyTokenType("SOFT_KEYWORD")
    val STRING = PyTokenType("STRING")
    val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE

    val FSTRING_BEGIN = PyTokenType("FSTRING_BEGIN")
    val FSTRING_CONVERSION = PyTokenType("FSTRING_CONVERSION") // `!r`
    val FSTRING_END = PyTokenType("FSTRING_END")
    val FSTRING_FORMAT = PyTokenType("FSTRING_FORMAT") // the `:` before a format
    val FSTRING_LBRACE = PyTokenType("FSTRING_LBRACE")
    val FSTRING_RBRACE = PyTokenType("FSTRING_RBRACE")
    val FSTRING_TEXT = PyTokenType("FSTRING_TEXT")

    val KEYWORDS: Map<String, PyTokenType> = listOf(
        "False",
        "None",
        "True",
        "__debug__",
        "and",
        "as",
        "assert",
        "async",
        "await",
        "break",
        "class",
        "continue",
        "def",
        "del",
        "elif",
        "else",
        "except",
        "finally",
        "for",
        "from",
        "global",
        "if",
        "import",
        "in",
        "is",
        "lambda",
        "nonlocal",
        "not",
        "or",
        "pass",
        "raise",
        "return",
        "try",
        "while",
        "with",
        "yield",
    )
        .associateWith { PyTokenType(it.uppercase() + "_KEYWORD") }

    private val OPERATORS: Map<String, PyTokenType> = (
        "!= % %= & &= ( ) * ** **= *= + += , - -= -> . / // //= /= : := ; < << <<= <= <> = == > >= >> >>= @ @= [ ] ^ ^= ` { | |= } ~"
    )
        .split(' ')
        .associateWith(::PyTokenType)

    val AT = op("@")
    val COLON = op(":")
    val COMMA = op(",")
    val DOT = op(".")
    val DOUBLE_STAR = op("**")
    val EQ = op("=")
    val LBRACE = op("{")
    val LBRACKET = op("[")
    val LPAR = op("(")
    val RBRACE = op("}")
    val RBRACKET = op("]")
    val RPAR = op(")")
    val SEMICOLON = op(";")
    val STAR = op("*")

    /** What an assignment operator such as `+=` changes. */
    val AUGMENTED = operators("%=", "&=", "**=", "*=", "+=", "-=", "//=", "/=", "<<=", ">>=", "@=", "^=", "|=")

    val CLOSERS = TokenSet.create(RBRACE, RBRACKET, RPAR)
    val COMMENTS = TokenSet.create(COMMENT)
    val FSTRINGS = TokenSet.create(
        FSTRING_BEGIN,
        FSTRING_CONVERSION,
        FSTRING_END,
        FSTRING_FORMAT,
        FSTRING_LBRACE,
        FSTRING_RBRACE,
        FSTRING_TEXT,
    )
    val KEYWORD_SET: TokenSet = TokenSet.create(*KEYWORDS.values.toTypedArray(), SOFT_KEYWORD)
    val OPENERS = TokenSet.create(LBRACE, LBRACKET, LPAR)

    /** The operators that have a color: not the brackets, nor the punctuation. */
    val OPERATOR_SET: TokenSet = TokenSet.andNot(
        TokenSet.create(*OPERATORS.values.toTypedArray()),
        TokenSet.orSet(OPENERS, CLOSERS, TokenSet.create(COMMA, DOT, SEMICOLON, op("->"))),
    )

    /** These keywords never stand in an expression: one of them after an open bracket starts a new statement. */
    val STATEMENT_KEYWORDS: TokenSet = TokenSet.create(
        kw("assert"),
        kw("break"),
        kw("class"),
        kw("continue"),
        kw("def"),
        kw("del"),
        kw("except"),
        kw("finally"),
        kw("global"),
        kw("import"),
        kw("nonlocal"),
        kw("pass"),
        kw("raise"),
        kw("return"),
        kw("try"),
        kw("while"),
        kw("with"),
    )
    val STRINGS = TokenSet.create(DOCSTRING, STRING)
    val TRIVIA = TokenSet.create(COMMENT, LINE_JOIN, WHITE_SPACE)
    val WHITESPACES = TokenSet.create(LINE_JOIN, WHITE_SPACE)

    fun kw(word: String): PyTokenType = KEYWORDS.getValue(word)

    fun op(text: String): PyTokenType = OPERATORS.getValue(text)

    /** The longest operator at the start of [text]. */
    fun operatorAt(text: CharSequence): PyOperator {
        for (length in minOf(text.length, 3) downTo 1) {
            OPERATORS[text.subSequence(0, length).toString()]?.let { return PyOperator(it, length) }
        }
        return PyOperator(BAD_CHARACTER, 1)
    }

    fun operators(vararg texts: String): TokenSet = TokenSet.create(*texts.map(::op).toTypedArray())
}

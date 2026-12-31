package me.kevinlot.lite.scala

import com.intellij.lang.Language
import com.intellij.psi.FileViewProvider
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.InterpolationTokens
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType
import me.kevinlot.lite.core.LiteInterpolationLexer
import me.kevinlot.lite.core.StringDelimiter
import me.kevinlot.lite.scala.ScalaTokens as T

class ScalaFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    ScalaLanguage,
    ScalaFileType,
    "Scala file",
)

/** Scala lexer, after the language specification. */
class ScalaLexer : LiteInterpolationLexer(
    InterpolationTokens(
        T.ISTRING_BEGIN,
        T.DOLLAR,
        T.ISTRING_END,
        T.ISTRING_TEXT,
    ),
) {
    companion object {
        private const val MAX_CHAR_LENGTH = 12
        private const val OP_CHARS = "!#%&*+-/:<=>?@\\^|~"

        private const val TRIPLE = "\"\"\""

        private val LINE_STRING = StringDelimiter("\"", multiline = false)
        private val BLOCK_STRING = StringDelimiter(TRIPLE)

        fun isNamePart(c: Char): Boolean {
            return c.isLetterOrDigit() || c == '_' || c == '$'
        }

        fun isNameStart(c: Char): Boolean {
            return c.isLetter() || c == '_' || c == '$'
        }

        fun isOpChar(c: Char): Boolean {
            return c in OP_CHARS || (c.code > 127 && isSymbol(c))
        }

        private fun isSymbol(c: Char): Boolean {
            return Character
                .getType(c)
                .let { it == Character.MATH_SYMBOL.toInt() || it == Character.OTHER_SYMBOL.toInt() }
        }
    }

    /** A `"""` followed by more quotes is still text. */
    override fun closes(
        delimiter: StringDelimiter,
        i: Int,
    ): Boolean {
        return super.closes(delimiter, i) && (delimiter == LINE_STRING || at(i + 3) != '"')
    }

    override fun code(): IElementType {
        val c = buf[pos]
        return when {
            c.isWhitespace() -> {
                skipWhile(Char::isWhitespace)
                T.WHITE_SPACE
            }
            pos == 0 && c == '#' && at(1) == '!' -> shebang()
            c == '/' && at(pos + 1) == '/' -> {
                skipLine()
                T.LINE_COMMENT
            }
            c == '/' && at(pos + 1) == '*' -> blockComment()
            c == '"' -> string()
            c == '\'' -> quote()
            c == '`' -> backquoted()
            c.isDigit() || (c == '.' && at(pos + 1).isDigit()) -> {
                number("bx", "lLdDfF")
                T.NUMBER
            }
            isNameStart(c) -> word()
            isOpChar(c) -> operator()
            else -> punctuation(c)
        }
    }

    /** Never a keyword except `this`. */
    override fun interpolatedName(): IElementType {
        return T
            .kw("this")
            .takeIf { textSoFar() == "this" }
            ?: T.IDENT
    }

    override fun textStep(
        delimiter: StringDelimiter,
        i: Int,
    ): Int {
        val isEscape = matches(i, "$$") || (delimiter == LINE_STRING && at(i) == '\\')
        return if (isEscape) 2 else 1
    }

    private fun backquoted(): IElementType {
        val close = (pos + 1 until end).firstOrNull { buf[it] == '`' || buf[it] == '\n' }
        if (close == null || buf[close] == '\n') {
            pos++
            return T.BAD_CHARACTER
        }
        pos = close + 1
        return T.IDENT
    }

    private fun blockComment(): IElementType {
        val doc = at(pos + 2) == '*' && at(pos + 3) != '/'
        skipNestedComment()
        return if (doc) T.DOC_COMMENT else T.BLOCK_COMMENT
    }

    private fun charEscape() {
        pos += 3
        while (pos < end && buf[pos] != '\'' && buf[pos] != '\n' && pos - start < MAX_CHAR_LENGTH) pos++
        if (at(pos) == '\'') pos++
    }

    /** A run of operator characters; it stops before a comment. */
    private fun operator(): IElementType {
        skipOperator()
        val text = textSoFar()
        return T.operator(text)
    }

    private fun punctuation(c: Char): IElementType {
        pos++
        val token = T.punctuation(c) ?: return T.BAD_CHARACTER
        if (token == T.LBRACE) openBrace()
        if (token == T.RBRACE) closeBrace()
        return token
    }

    /** `'a'`, `'\n'`, `'A'` are characters, `'name` is a symbol, a lone `'` opens a Scala 3 quote. */
    private fun quote(): IElementType {
        if (at(pos + 1) == '\\') {
            charEscape()
            return T.CHAR
        }
        if (at(pos + 2) == '\'' && at(pos + 1) != '\n') {
            pos += 3
            return T.CHAR
        }
        pos++
        val c = at(pos)
        if (isNameStart(c)) {
            skipWhile(::isNamePart)
            return T.SYMBOL
        }
        if (isOpChar(c)) {
            skipOperator()
            return T.SYMBOL
        }
        return T.QUOTE
    }

    /** A script header runs to `!#` when there is one, else to the end of its line. */
    private fun shebang(): IElementType {
        val close = buf
            .indexOf("\n!#", pos)
            .takeIf { it in 0 until end }
        pos = close?.plus(3) ?: pos
        skipLine()
        return T.SHEBANG
    }

    private fun skipOperator() {
        while (pos < end && isOpChar(buf[pos]) && !(buf[pos] == '/' && (at(pos + 1) == '/' || at(pos + 1) == '*'))) {
            pos++
        }
    }

    /** A plain string is one token: `"…"` with escapes, or `"""…"""` where only the last three quotes close. */
    private fun string(): IElementType {
        if (matches(pos, TRIPLE)) {
            pos = tripleEnd(pos + 3)
            return T.STRING
        }
        skipString('"')
        return T.STRING
    }

    private fun tripleEnd(from: Int): Int {
        val close = buf
            .indexOf(TRIPLE, from)
            .takeIf { it in 0..end - 3 }
            ?: return end
        return (close + 3..end).first { at(it) != '"' }
    }

    /**
     * `name`, `name_+` (an operator may follow an underscore), a keyword, `_` alone, or the prefix of an interpolated
     * string.
     */
    private fun word(): IElementType {
        pos++
        skipWhile(::isNamePart)
        if (buf[pos - 1] == '_' && pos - start > 1) skipOperator()
        if (at(pos) == '"') {
            val delimiter = if (matches(pos, TRIPLE)) BLOCK_STRING else LINE_STRING
            openString(delimiter)
            return T.INTERPOLATOR
        }
        val text = textSoFar()
        if (text == "_") return T.UNDERSCORE
        return T.KEYWORDS[text] ?: T.IDENT
    }
}

class ScalaTokenType(
    debugName: String,
) : IElementType(
    debugName,
    ScalaLanguage,
)

object ScalaFileType : LiteFileType(
    ScalaLanguage,
    description = "Scala source, script or sbt build file",
    displayName = "Scala (Lite)",
    extension = "scala",
    icon = "/icons/scala.svg",
    name = "Scala (Lite)",
)

/** Scala 2 and 3: sources, worksheets / scripts and sbt build files are one language. */
object ScalaLanguage : Language(
    "LiteScala",
) {
    override fun getDisplayName(): String {
        return "Scala"
    }

    private fun readResolve(): Any {
        return ScalaLanguage
    }
}

object ScalaTokens {
    val IDENT = t("IDENT") // plain or backquoted name

    val OP = t("OP") // operator name: `+`, `->`, `::`, `|`
    val SOFT_KEYWORD = t("SOFT_KEYWORD") // a Scala 3 keyword the parser recognised at its place; the lexer says IDENT
    val NUMBER = t("NUMBER")
    val CHAR = t("CHAR")
    val SYMBOL = t("SYMBOL") // 'name
    val STRING = t("STRING") // "…" and """…""" without interpolation
    val INTERPOLATOR = t("INTERPOLATOR") // the `s` of s"…"
    val ISTRING_BEGIN = t("ISTRING_BEGIN")
    val ISTRING_TEXT = t("ISTRING_TEXT")
    val ISTRING_END = t("ISTRING_END")
    val DOLLAR = t("$") // starts `$name` or `${expr}` inside an interpolated string
    val LINE_COMMENT = t("LINE_COMMENT")
    val BLOCK_COMMENT = t("BLOCK_COMMENT")
    val DOC_COMMENT = t("DOC_COMMENT")
    val SHEBANG = t("SHEBANG")
    val LPAREN = t("(")
    val RPAREN = t(")")
    val LBRACE = t("{")
    val RBRACE = t("}")
    val LBRACKET = t("[")
    val RBRACKET = t("]")
    val DOT = t(".")
    val COMMA = t(",")
    val SEMI = t(";")
    val UNDERSCORE = t("_")
    val QUOTE = t("'")
    val COLON = t(":")
    val ASSIGN = t("=")
    val ARROW = t("=>")
    val LARROW = t("<-")
    val UPPER_BOUND = t("<:")
    val LOWER_BOUND = t(">:")
    val VIEW_BOUND = t("<%")
    val HASH = t("#")
    val AT = t("@")
    val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE
    val BAD_CHARACTER: IElementType = TokenType.BAD_CHARACTER
    val KEYWORDS: Map<String, ScalaTokenType> = listOf(
        "abstract",
        "case",
        "catch",
        "class",
        "def",
        "do",
        "else",
        "extends",
        "false",
        "final",
        "finally",
        "for",
        "forSome",
        "if",
        "implicit",
        "import",
        "lazy",
        "macro",
        "match",
        "new",
        "null",
        "object",
        "override",
        "package",
        "private",
        "protected",
        "return",
        "sealed",
        "super",
        "this",
        "throw",
        "trait",
        "true",
        "try",
        "type",
        "val",
        "var",
        "while",
        "with",
        "yield",
    )
        .associateWith {
            val name = it.uppercase()
            t(name)
        }

    /**
     * Scala 3 keywords. All are names in Scala 2 sources, so the parser reads their text where the grammar allows one.
     */
    val SOFT_KEYWORDS = setOf(
        "as",
        "derives",
        "end",
        "enum",
        "export",
        "extension",
        "given",
        "infix",
        "inline",
        "opaque",
        "open",
        "then",
        "transparent",
        "using",
    )

    private val RESERVED_OPS: Map<String, ScalaTokenType> = mapOf(
        ":" to COLON,
        "=" to ASSIGN,
        "=>" to ARROW,
        "⇒" to ARROW,
        "<-" to LARROW,
        "←" to LARROW,
        "<:" to UPPER_BOUND,
        ">:" to LOWER_BOUND,
        "<%" to VIEW_BOUND,
        "#" to HASH,
        "@" to AT,
    )

    private val PUNCTUATION: Map<Char, ScalaTokenType> = mapOf(
        '(' to LPAREN,
        ')' to RPAREN,
        '{' to LBRACE,
        '}' to RBRACE,
        '[' to LBRACKET,
        ']' to RBRACKET,
        '.' to DOT,
        ',' to COMMA,
        ';' to SEMI,
    )

    val KEYWORD_SET = TokenSet.create(*KEYWORDS.values.toTypedArray())

    val COMMENTS = TokenSet.create(
        BLOCK_COMMENT,
        DOC_COMMENT,
        LINE_COMMENT,
        SHEBANG,
    )

    val STRINGS = TokenSet.create(CHAR, ISTRING_TEXT, STRING)

    val NAMES = TokenSet.create(IDENT, OP)

    val OPERATORS = TokenSet.create(
        ARROW,
        ASSIGN,
        AT,
        COLON,
        HASH,
        LARROW,
        LOWER_BOUND,
        OP,
        UPPER_BOUND,
        VIEW_BOUND,
    )

    fun kw(text: String): ScalaTokenType {
        return KEYWORDS.getValue(text)
    }

    internal fun operator(text: String): ScalaTokenType {
        return RESERVED_OPS[text] ?: OP
    }

    internal fun punctuation(c: Char): ScalaTokenType? {
        return PUNCTUATION[c]
    }

    private fun t(name: String): ScalaTokenType {
        return ScalaTokenType(name)
    }
}

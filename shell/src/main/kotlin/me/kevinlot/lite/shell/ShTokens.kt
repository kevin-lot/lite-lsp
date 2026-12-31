package me.kevinlot.lite.shell

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

class ShTokenType(
    debugName: String,
) : IElementType(
    debugName,
    ShLanguage,
)

object ShTokens {
    /** `=`, `+=`, and in `(( … ))` the others (`*=`, `<<=`). */
    val ASSIGN = ShTokenType("ASSIGN")
    val ARITHMETIC_CLOSE = ShTokenType("))")
    val ARITHMETIC_OPEN = ShTokenType("((")

    /** An operator of `(( … ))` or `[[ … ]]` that has no color. */
    val ARITHMETIC_OPERATOR = ShTokenType("ARITHMETIC_OPERATOR")
    val ARITH_SQUARE_LEFT = ShTokenType("$[")
    val ARITH_SQUARE_RIGHT = ShTokenType("closing ]")
    val BANG = ShTokenType("!")

    /** `;;`, `;&`, `;;&`. */
    val CASE_END = ShTokenType("CASE_END")
    val CLOSE_BACKQUOTE = ShTokenType("closing `")
    val CLOSE_QUOTE = ShTokenType("closing \"")
    val COMMENT = ShTokenType("COMMENT")

    /** `|`, `|&`, `&&`, `||`: a command follows. */
    val CONNECTOR = ShTokenType("CONNECTOR")
    val DOLLAR = ShTokenType("$")
    val HEREDOC_CONTENT = ShTokenType("HEREDOC_CONTENT")
    val HEREDOC_MARKER_END = ShTokenType("HEREDOC_MARKER_END")
    val HEREDOC_MARKER_START = ShTokenType("HEREDOC_MARKER_START")
    val HEREDOC_MARKER_TAG = ShTokenType("HEREDOC_MARKER_TAG")

    /** The body after a quoted marker (`<<'EOF'`): it expands nothing. */
    val HEREDOC_RAW = ShTokenType("HEREDOC_RAW")
    val LEFT_CURLY = ShTokenType("{")
    val LEFT_DOUBLE_BRACKET = ShTokenType("[[")
    val LEFT_PAREN = ShTokenType("(")
    val LEFT_SQUARE = ShTokenType("[")
    val LINEFEED = ShTokenType("LINEFEED")
    val NUMBER = ShTokenType("NUMBER")
    val OPEN_BACKQUOTE = ShTokenType("OPEN_BACKQUOTE")
    val OPEN_QUOTE = ShTokenType("OPEN_QUOTE")

    /** The operator of `${x:-y}`, or its prefix (`#`, `!`). */
    val PARAM_SEPARATOR = ShTokenType("PARAM_SEPARATOR")

    /** `<(` or `>(`. */
    val PROCESS_OPEN = ShTokenType("PROCESS_OPEN")
    val RAW_STRING = ShTokenType("RAW_STRING")
    val REDIRECT = ShTokenType("REDIRECT")
    val RIGHT_CURLY = ShTokenType("}")
    val RIGHT_DOUBLE_BRACKET = ShTokenType("]]")
    val RIGHT_PAREN = ShTokenType(")")
    val RIGHT_SQUARE = ShTokenType("]")

    /** `;` or `&`: the end of a command. */
    val SEPARATOR = ShTokenType("SEPARATOR")
    val SHEBANG = ShTokenType("SHEBANG")
    val STRING_CONTENT = ShTokenType("STRING_CONTENT")
    val VAR = ShTokenType("VAR")
    val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE
    val WORD = ShTokenType("WORD")

    /**
     * Keywords only where a command starts, except `in`, which comes after the name of a loop or the subject of a
     * `case`.
     */
    val KEYWORDS: Map<String, ShTokenType> = listOf(
        "case",
        "do",
        "done",
        "elif",
        "else",
        "esac",
        "eval",
        "fi",
        "for",
        "function",
        "if",
        "in",
        "let",
        "select",
        "then",
        "until",
        "while",
    )
        .associateWith { ShTokenType(it.uppercase() + "_KEYWORD") }

    val ARITHMETIC_OPERATORS: Map<String, ShTokenType> = mapOf(
        ARITHMETIC_OPERATOR to "! != % * ** + ++ , - -- / : << <= == >= ? ^ ~",
        ASSIGN to "%= &= *= **= += -= /= <<= = >>= ^= |=",
        CONNECTOR to "&& | ||",
        REDIRECT to "< > >>",
        SEPARATOR to "& ;",
    ).byText()

    val CODE_OPERATORS: Map<String, ShTokenType> = mapOf(
        CASE_END to ";& ;; ;;& ;|",
        CONNECTOR to "&& | |& ||",
        HEREDOC_MARKER_TAG to "<< <<-",
        PROCESS_OPEN to "<( >(",
        REDIRECT to "&> &>> < <& <<< <> > >& >> >|",
        SEPARATOR to "& &! ;",
    ).byText()

    val PARAMETER_OPERATORS: Map<String, ShTokenType> = mapOf(
        PARAM_SEPARATOR to "! # ## % %% * + , ,, - / /# /% // : :+ :- := :? = ? @ ^ ^^",
    ).byText()

    val COMMENTS = TokenSet.create(COMMENT, SHEBANG)
    val KEYWORD_SET: TokenSet = TokenSet.create(*KEYWORDS.values.toTypedArray())
    val NAMES = TokenSet.create(WORD, VAR)
    val STRINGS = TokenSet.create(
        HEREDOC_CONTENT,
        HEREDOC_RAW,
        RAW_STRING,
        STRING_CONTENT,
    )

    fun kw(word: String): ShTokenType {
        return KEYWORDS.getValue(word)
    }

    private fun Map<ShTokenType, String>.byText(): Map<String, ShTokenType> {
        return entries
            .flatMap { (type, texts) -> texts.split(' ').map { it to type } }
            .toMap()
    }
}

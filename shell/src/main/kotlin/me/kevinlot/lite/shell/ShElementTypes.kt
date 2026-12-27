package me.kevinlot.lite.shell

import com.intellij.psi.tree.IElementType

class ShElementType(
    debugName: String,
) : IElementType(
    debugName,
    ShLanguage,
)

/** The nodes that the PSI reads: the rest of a script has no node. */
object ShElementTypes {
    /** `NAME=value`, `NAME[index]+=(…)`. */
    val ASSIGNMENT_COMMAND = ShElementType("ASSIGNMENT_COMMAND")

    /** `NAME =` in `(( NAME = 1 ))`, without the value. */
    val ASSIGNMENT_EXPRESSION = ShElementType("ASSIGNMENT_EXPRESSION")
    val FOR_CLAUSE = ShElementType("FOR_CLAUSE")
    val FUNCTION_DEFINITION = ShElementType("FUNCTION_DEFINITION")

    /** The body of a heredoc and its end marker. */
    val HEREDOC = ShElementType("HEREDOC")
    val INCLUDE_COMMAND = ShElementType("INCLUDE_COMMAND")
    val INCLUDE_PATH = ShElementType("INCLUDE_PATH")

    /** A word of a command, or its start (`a` of `a"b"`). */
    val LITERAL = ShElementType("LITERAL")

    /** A name in `(( … ))`. */
    val LITERAL_EXPRESSION = ShElementType("LITERAL_EXPRESSION")

    /** `{…}` after a `$`. */
    val PARAMETER_EXPANSION = ShElementType("PARAMETER_EXPANSION")
    val REDIRECTION = ShElementType("REDIRECTION")
    val SELECT_COMMAND = ShElementType("SELECT_COMMAND")
    val SIMPLE_COMMAND = ShElementType("SIMPLE_COMMAND")
    val STRING = ShElementType("STRING")

    /** The commands in backquotes, or in the parentheses after a `$`. */
    val SUBSTITUTION = ShElementType("SUBSTITUTION")
    val VARIABLE = ShElementType("VARIABLE")
}

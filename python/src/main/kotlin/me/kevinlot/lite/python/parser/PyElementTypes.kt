package me.kevinlot.lite.python.parser

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.python.PyLanguage

class PyElementType(
    debugName: String,
) : IElementType(
    debugName,
    PyLanguage,
)

/** The nodes of the tree. What navigation does not read has a common node: [STATEMENT], [LITERAL], [PATTERN]. */
object PyElementTypes {
    // declarations
    val CLASS_DECLARATION = PyElementType("CLASS_DECLARATION")
    val FUNCTION_DECLARATION = PyElementType("FUNCTION_DECLARATION")
    val IMPORT_ELEMENT = PyElementType("IMPORT_ELEMENT")
    val NAMED_PARAMETER = PyElementType("NAMED_PARAMETER")
    val TARGET_EXPRESSION = PyElementType("TARGET_EXPRESSION")
    val TYPE_PARAMETER = PyElementType("TYPE_PARAMETER")

    // statements and their parts
    val ANNOTATION = PyElementType("ANNOTATION")
    val ARGUMENT_LIST = PyElementType("ARGUMENT_LIST")
    val ASSIGNMENT_STATEMENT = PyElementType("ASSIGNMENT_STATEMENT")
    val DECORATOR_CALL = PyElementType("DECORATOR_CALL")
    val DECORATOR_LIST = PyElementType("DECORATOR_LIST")
    val FOR_PART = PyElementType("FOR_PART")
    val FROM_IMPORT_STATEMENT = PyElementType("FROM_IMPORT_STATEMENT")
    val IMPORT_STATEMENT = PyElementType("IMPORT_STATEMENT")
    val PARAMETER_LIST = PyElementType("PARAMETER_LIST")
    val PATTERN = PyElementType("PATTERN")
    val STAR_IMPORT_ELEMENT = PyElementType("STAR_IMPORT_ELEMENT")
    val STATEMENT = PyElementType("STATEMENT")
    val STATEMENT_LIST = PyElementType("STATEMENT_LIST")
    val TYPE_DECLARATION_STATEMENT = PyElementType("TYPE_DECLARATION_STATEMENT")
    val TYPE_PARAMETER_LIST = PyElementType("TYPE_PARAMETER_LIST")
    val WITH_ITEM = PyElementType("WITH_ITEM")

    // expressions
    val ASSIGNMENT_EXPRESSION = PyElementType("ASSIGNMENT_EXPRESSION")
    val BINARY_EXPRESSION = PyElementType("BINARY_EXPRESSION")
    val CALL_EXPRESSION = PyElementType("CALL_EXPRESSION")
    val CONDITIONAL_EXPRESSION = PyElementType("CONDITIONAL_EXPRESSION")
    val DICT_COMP_EXPRESSION = PyElementType("DICT_COMP_EXPRESSION")
    val DICT_LITERAL_EXPRESSION = PyElementType("DICT_LITERAL_EXPRESSION")
    val FSTRING = PyElementType("FSTRING")
    val FSTRING_FRAGMENT = PyElementType("FSTRING_FRAGMENT")
    val GENERATOR_EXPRESSION = PyElementType("GENERATOR_EXPRESSION")
    val KEYWORD_ARGUMENT = PyElementType("KEYWORD_ARGUMENT")
    val KEY_VALUE = PyElementType("KEY_VALUE")
    val LAMBDA_EXPRESSION = PyElementType("LAMBDA_EXPRESSION")
    val LIST_COMP_EXPRESSION = PyElementType("LIST_COMP_EXPRESSION")
    val LIST_LITERAL_EXPRESSION = PyElementType("LIST_LITERAL_EXPRESSION")
    val LITERAL = PyElementType("LITERAL")
    val PARENTHESIZED_EXPRESSION = PyElementType("PARENTHESIZED_EXPRESSION")
    val PREFIX_EXPRESSION = PyElementType("PREFIX_EXPRESSION")
    val REFERENCE_EXPRESSION = PyElementType("REFERENCE_EXPRESSION")
    val SET_COMP_EXPRESSION = PyElementType("SET_COMP_EXPRESSION")
    val SET_LITERAL_EXPRESSION = PyElementType("SET_LITERAL_EXPRESSION")
    val SLICE = PyElementType("SLICE")
    val STAR_EXPRESSION = PyElementType("STAR_EXPRESSION")
    val STRING_LITERAL_EXPRESSION = PyElementType("STRING_LITERAL_EXPRESSION")
    val SUBSCRIPTION_EXPRESSION = PyElementType("SUBSCRIPTION_EXPRESSION")
    val TUPLE_EXPRESSION = PyElementType("TUPLE_EXPRESSION")
    val YIELD_EXPRESSION = PyElementType("YIELD_EXPRESSION")

    val COMPREHENSIONS = TokenSet.create(
        DICT_COMP_EXPRESSION,
        GENERATOR_EXPRESSION,
        LIST_COMP_EXPRESSION,
        SET_COMP_EXPRESSION,
    )
}

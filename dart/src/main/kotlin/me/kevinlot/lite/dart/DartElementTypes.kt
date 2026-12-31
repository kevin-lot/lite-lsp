package me.kevinlot.lite.dart

import com.intellij.psi.tree.IElementType

class DartElementType(
    debugName: String,
) : IElementType(
    debugName,
    DartLanguage,
)

/** The nodes of the tree. What navigation does not read has a common node: [EXPRESSION], [PATTERN] or [STATEMENT]. */
object DartElementTypes {
    // declarations and their parts
    val CATCH_PART = DartElementType("CATCH_PART")
    val CLASS_BODY = DartElementType("CLASS_BODY") // with its braces, and with the values of an enum
    val CLASS_DEFINITION = DartElementType("CLASS_DEFINITION")
    val COMPONENT_NAME = DartElementType("COMPONENT_NAME") // a declared name
    val ENUM_CONSTANT_DECLARATION = DartElementType("ENUM_CONSTANT_DECLARATION")
    val ENUM_DEFINITION = DartElementType("ENUM_DEFINITION")
    val EXPORT_STATEMENT = DartElementType("EXPORT_STATEMENT")
    val EXTENSION_DECLARATION = DartElementType("EXTENSION_DECLARATION")
    val EXTENSION_TYPE_DECLARATION = DartElementType("EXTENSION_TYPE_DECLARATION")
    val FACTORY_CONSTRUCTOR_DECLARATION = DartElementType("FACTORY_CONSTRUCTOR_DECLARATION")
    val FIELD_FORMAL_PARAMETER = DartElementType("FIELD_FORMAL_PARAMETER") // `this.x` or `super.x`
    val FORMAL_PARAMETER_LIST = DartElementType("FORMAL_PARAMETER_LIST")
    val FUNCTION_BODY = DartElementType("FUNCTION_BODY") // also of a closure
    val FUNCTION_DECLARATION = DartElementType("FUNCTION_DECLARATION")
    val FUNCTION_FORMAL_PARAMETER = DartElementType("FUNCTION_FORMAL_PARAMETER") // `R name(A a)`
    val FUNCTION_TYPE_ALIAS = DartElementType("FUNCTION_TYPE_ALIAS")
    val GETTER_DECLARATION = DartElementType("GETTER_DECLARATION")
    val IMPORT_STATEMENT = DartElementType("IMPORT_STATEMENT")
    val INITIALIZER = DartElementType("INITIALIZER") // `super(a)`, `this.named(a)` or `x = a` of a constructor
    val INTERFACES = DartElementType("INTERFACES")
    val LABEL = DartElementType("LABEL") // the name of an extension or of a record field
    val METADATA = DartElementType("METADATA")
    val METHOD_DECLARATION = DartElementType("METHOD_DECLARATION")
    val MIXINS = DartElementType("MIXINS")
    val MIXIN_APPLICATION = DartElementType("MIXIN_APPLICATION")
    val MIXIN_DECLARATION = DartElementType("MIXIN_DECLARATION")
    val NAMED_CONSTRUCTOR_DECLARATION = DartElementType("NAMED_CONSTRUCTOR_DECLARATION")
    val ON_MIXINS = DartElementType("ON_MIXINS")
    val RETURN_TYPE = DartElementType("RETURN_TYPE")
    val SETTER_DECLARATION = DartElementType("SETTER_DECLARATION")
    val SHOWN_NAME = DartElementType("SHOWN_NAME") // a name of `show` or `hide`
    val SIMPLE_FORMAL_PARAMETER = DartElementType("SIMPLE_FORMAL_PARAMETER")
    val SUPERCLASS = DartElementType("SUPERCLASS")
    val TYPE_PARAMETER = DartElementType("TYPE_PARAMETER")
    val TYPE_PARAMETERS = DartElementType("TYPE_PARAMETERS")
    val URI_ELEMENT = DartElementType("URI_ELEMENT")
    // the first variable, with the modifiers and the type
    val VAR_ACCESS_DECLARATION = DartElementType("VAR_ACCESS_DECLARATION")
    val VAR_DECLARATION_LIST = DartElementType("VAR_DECLARATION_LIST")
    val VAR_DECLARATION_LIST_PART = DartElementType("VAR_DECLARATION_LIST_PART")
    val VAR_INIT = DartElementType("VAR_INIT") // also the default value of a parameter

    // types
    val FUNCTION_TYPE = DartElementType("FUNCTION_TYPE")
    val PARAMETER_TYPE = DartElementType("PARAMETER_TYPE")
    val PARAMETER_TYPE_LIST = DartElementType("PARAMETER_TYPE_LIST")
    val PARAMETER_TYPE_NAMED = DartElementType("PARAMETER_TYPE_NAMED")
    val RECORD_TYPE = DartElementType("RECORD_TYPE")
    val RECORD_TYPE_FIELD = DartElementType("RECORD_TYPE_FIELD")
    val RECORD_TYPE_NAMED_FIELD = DartElementType("RECORD_TYPE_NAMED_FIELD")
    val SIMPLE_TYPE = DartElementType("SIMPLE_TYPE")
    val TYPE = DartElementType("TYPE")
    val TYPE_ARGUMENTS = DartElementType("TYPE_ARGUMENTS")

    // patterns
    val CONSTANT_PATTERN = DartElementType("CONSTANT_PATTERN")
    val LIST_PATTERN = DartElementType("LIST_PATTERN")
    val LIST_PATTERN_ELEMENT = DartElementType("LIST_PATTERN_ELEMENT")
    val MAP_PATTERN = DartElementType("MAP_PATTERN")
    val MAP_PATTERN_ENTRY = DartElementType("MAP_PATTERN_ENTRY")
    val OBJECT_PATTERN = DartElementType("OBJECT_PATTERN")
    val PATTERN = DartElementType("PATTERN") // around another one: `a && b`, `a?`, `(a)`
    val PATTERN_FIELD = DartElementType("PATTERN_FIELD")
    val PATTERN_VARIABLE_DECLARATION = DartElementType("PATTERN_VARIABLE_DECLARATION")
    val RECORD_PATTERN = DartElementType("RECORD_PATTERN")
    val REST_PATTERN = DartElementType("REST_PATTERN")
    val VARIABLE_PATTERN = DartElementType("VARIABLE_PATTERN")

    // statements
    val BLOCK = DartElementType("BLOCK") // also the statements of a `case`
    val FOR_IN_PART = DartElementType("FOR_IN_PART")
    val FOR_STATEMENT = DartElementType("FOR_STATEMENT")
    val IF_STATEMENT = DartElementType("IF_STATEMENT")
    val ON_PART = DartElementType("ON_PART")
    val RETURN_STATEMENT = DartElementType("RETURN_STATEMENT")
    val STATEMENT = DartElementType("STATEMENT")
    val SWITCH_CASE = DartElementType("SWITCH_CASE")

    // expressions
    val ARGUMENTS = DartElementType("ARGUMENTS")
    val ARGUMENT_NAME = DartElementType("ARGUMENT_NAME")
    val ARRAY_ACCESS_EXPRESSION = DartElementType("ARRAY_ACCESS_EXPRESSION")
    val ASSIGN_EXPRESSION = DartElementType("ASSIGN_EXPRESSION")
    val AS_EXPRESSION = DartElementType("AS_EXPRESSION")
    val AWAIT_EXPRESSION = DartElementType("AWAIT_EXPRESSION")
    val BINARY_EXPRESSION = DartElementType("BINARY_EXPRESSION") // with the type that its operator gives
    val CALL_EXPRESSION = DartElementType("CALL_EXPRESSION")
    val CASCADE_REFERENCE_EXPRESSION = DartElementType("CASCADE_REFERENCE_EXPRESSION")
    val COMPARE_EXPRESSION = DartElementType("COMPARE_EXPRESSION") // with the type `bool`
    val ELEMENT = DartElementType("ELEMENT")
    val EXPRESSION = DartElementType("EXPRESSION")
    val FOR_ELEMENT = DartElementType("FOR_ELEMENT")
    val FUNCTION_EXPRESSION = DartElementType("FUNCTION_EXPRESSION")
    val IF_ELEMENT = DartElementType("IF_ELEMENT")
    val IF_NULL_EXPRESSION = DartElementType("IF_NULL_EXPRESSION")
    val LIST_LITERAL_EXPRESSION = DartElementType("LIST_LITERAL_EXPRESSION")
    val LITERAL_EXPRESSION = DartElementType("LITERAL_EXPRESSION")
    val MAP_ENTRY = DartElementType("MAP_ENTRY")
    val NAMED_ARGUMENT = DartElementType("NAMED_ARGUMENT")
    val NEW_EXPRESSION = DartElementType("NEW_EXPRESSION")
    val OPERATOR = DartElementType("OPERATOR")
    val PARENTHESIZED_EXPRESSION = DartElementType("PARENTHESIZED_EXPRESSION")
    val PREFIX_EXPRESSION = DartElementType("PREFIX_EXPRESSION")
    val RECORD = DartElementType("RECORD")
    val RECORD_FIELD = DartElementType("RECORD_FIELD")
    val REFERENCE_EXPRESSION = DartElementType("REFERENCE_EXPRESSION") // a name, or a qualified name around two
    val SET_OR_MAP_LITERAL_EXPRESSION = DartElementType("SET_OR_MAP_LITERAL_EXPRESSION")
    val SPREAD_ELEMENT = DartElementType("SPREAD_ELEMENT")
    val STRING_LITERAL_EXPRESSION = DartElementType("STRING_LITERAL_EXPRESSION")
    val SUFFIX_EXPRESSION = DartElementType("SUFFIX_EXPRESSION")
    val SUPER_EXPRESSION = DartElementType("SUPER_EXPRESSION")
    val SWITCH_EXPRESSION = DartElementType("SWITCH_EXPRESSION")
    val SWITCH_EXPRESSION_CASE = DartElementType("SWITCH_EXPRESSION_CASE")
    val TERNARY_EXPRESSION = DartElementType("TERNARY_EXPRESSION")
    val THIS_EXPRESSION = DartElementType("THIS_EXPRESSION")
    val VALUE_EXPRESSION = DartElementType("VALUE_EXPRESSION") // with its cascades, its `!` or its type arguments
}

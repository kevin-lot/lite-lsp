package me.kevinlot.lite.kotlin.parser

import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.kotlin.KtLanguage

class KtElementType(
    debugName: String,
) : IElementType(
    debugName,
    KtLanguage,
)

/** The nodes of the tree. What navigation does not read has a common node: [EXPRESSION], [STATEMENT] or [TYPE]. */
object KtElementTypes {
    // declarations and their parts
    val ANNOTATION_ENTRY = KtElementType("ANNOTATION_ENTRY")
    val CLASS = KtElementType("CLASS") // also an interface or an enum
    val CLASS_BODY = KtElementType("CLASS_BODY")
    val DESTRUCTURING_DECLARATION = KtElementType("DESTRUCTURING_DECLARATION")
    val DESTRUCTURING_DECLARATION_ENTRY = KtElementType("DESTRUCTURING_DECLARATION_ENTRY")
    val ENUM_ENTRY = KtElementType("ENUM_ENTRY")
    val FUN = KtElementType("FUN") // also without a name
    val IMPORT_ALIAS = KtElementType("IMPORT_ALIAS")
    val IMPORT_DIRECTIVE = KtElementType("IMPORT_DIRECTIVE")
    val IMPORT_LIST = KtElementType("IMPORT_LIST")
    val MODIFIER_LIST = KtElementType("MODIFIER_LIST") // with the annotations
    val OBJECT_DECLARATION = KtElementType("OBJECT_DECLARATION")
    val PACKAGE_DIRECTIVE = KtElementType("PACKAGE_DIRECTIVE")
    val PRIMARY_CONSTRUCTOR = KtElementType("PRIMARY_CONSTRUCTOR")
    val PROPERTY = KtElementType("PROPERTY")
    val PROPERTY_ACCESSOR = KtElementType("PROPERTY_ACCESSOR")
    val PROPERTY_DELEGATE = KtElementType("PROPERTY_DELEGATE")
    val SECONDARY_CONSTRUCTOR = KtElementType("SECONDARY_CONSTRUCTOR")
    val SUPER_TYPE_CALL_ENTRY = KtElementType("SUPER_TYPE_CALL_ENTRY")
    val SUPER_TYPE_LIST = KtElementType("SUPER_TYPE_LIST")
    val TYPEALIAS = KtElementType("TYPEALIAS")
    val VALUE_PARAMETER = KtElementType("VALUE_PARAMETER") // also the variable of a loop or of a `catch`
    val VALUE_PARAMETER_LIST = KtElementType("VALUE_PARAMETER_LIST")

    // types
    val CONSTRUCTOR_CALLEE = KtElementType("CONSTRUCTOR_CALLEE")
    val DYNAMIC_TYPE = KtElementType("DYNAMIC_TYPE")
    val FUNCTION_TYPE = KtElementType("FUNCTION_TYPE")
    val NULLABLE_TYPE = KtElementType("NULLABLE_TYPE")
    val TYPE = KtElementType("TYPE")
    val TYPE_ARGUMENT_LIST = KtElementType("TYPE_ARGUMENT_LIST")
    val TYPE_PARAMETER = KtElementType("TYPE_PARAMETER")
    val TYPE_PARAMETER_LIST = KtElementType("TYPE_PARAMETER_LIST")
    val TYPE_PROJECTION = KtElementType("TYPE_PROJECTION")
    val TYPE_REFERENCE = KtElementType("TYPE_REFERENCE")
    val USER_TYPE = KtElementType("USER_TYPE")

    // statements and their parts
    val BLOCK = KtElementType("BLOCK")
    val BODY = KtElementType("BODY") // of a loop
    val CATCH = KtElementType("CATCH")
    val CONDITION = KtElementType("CONDITION")
    val ELSE = KtElementType("ELSE")
    val FOR = KtElementType("FOR")
    val IF = KtElementType("IF")
    val LOOP_RANGE = KtElementType("LOOP_RANGE")
    val STATEMENT = KtElementType("STATEMENT")
    val THEN = KtElementType("THEN")
    val TRY = KtElementType("TRY")
    val WHEN = KtElementType("WHEN")
    val WHEN_CONDITION_EXPRESSION = KtElementType("WHEN_CONDITION_EXPRESSION")
    val WHEN_CONDITION_IS_PATTERN = KtElementType("WHEN_CONDITION_IS_PATTERN")
    val WHEN_ENTRY = KtElementType("WHEN_ENTRY")

    // expressions and their parts
    val ANNOTATED_EXPRESSION = KtElementType("ANNOTATED_EXPRESSION")
    val ARRAY_ACCESS_EXPRESSION = KtElementType("ARRAY_ACCESS_EXPRESSION")
    val BINARY_EXPRESSION = KtElementType("BINARY_EXPRESSION")
    val BINARY_WITH_TYPE = KtElementType("BINARY_WITH_TYPE") // `a as B`
    val BOOLEAN_CONSTANT = KtElementType("BOOLEAN_CONSTANT")
    val BREAK = KtElementType("BREAK")
    val CALLABLE_REFERENCE_EXPRESSION = KtElementType("CALLABLE_REFERENCE_EXPRESSION")
    val CALL_EXPRESSION = KtElementType("CALL_EXPRESSION")
    val CHARACTER_CONSTANT = KtElementType("CHARACTER_CONSTANT")
    val CONTINUE = KtElementType("CONTINUE")
    val DOT_QUALIFIED_EXPRESSION = KtElementType("DOT_QUALIFIED_EXPRESSION")
    val EXPRESSION = KtElementType("EXPRESSION")
    val FLOAT_CONSTANT = KtElementType("FLOAT_CONSTANT")
    val FUNCTION_LITERAL = KtElementType("FUNCTION_LITERAL")
    val INTEGER_CONSTANT = KtElementType("INTEGER_CONSTANT")
    val IS_EXPRESSION = KtElementType("IS_EXPRESSION")
    val LABEL = KtElementType("LABEL")
    val LABELED_EXPRESSION = KtElementType("LABELED_EXPRESSION")
    val LAMBDA_ARGUMENT = KtElementType("LAMBDA_ARGUMENT")
    val LAMBDA_EXPRESSION = KtElementType("LAMBDA_EXPRESSION")
    val OPERATION_REFERENCE = KtElementType("OPERATION_REFERENCE")
    val PARENTHESIZED = KtElementType("PARENTHESIZED")
    val POSTFIX_EXPRESSION = KtElementType("POSTFIX_EXPRESSION")
    val PREFIX_EXPRESSION = KtElementType("PREFIX_EXPRESSION")
    val REFERENCE_EXPRESSION = KtElementType("REFERENCE_EXPRESSION") // a name in an expression, a type or an import
    val RETURN = KtElementType("RETURN")
    val SAFE_ACCESS_EXPRESSION = KtElementType("SAFE_ACCESS_EXPRESSION")
    val STRING_TEMPLATE = KtElementType("STRING_TEMPLATE")
    val THIS_EXPRESSION = KtElementType("THIS_EXPRESSION")
    val THROW = KtElementType("THROW")
    val VALUE_ARGUMENT = KtElementType("VALUE_ARGUMENT")
    val VALUE_ARGUMENT_LIST = KtElementType("VALUE_ARGUMENT_LIST")
    val VALUE_ARGUMENT_NAME = KtElementType("VALUE_ARGUMENT_NAME")
}

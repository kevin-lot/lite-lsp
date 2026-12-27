package me.kevinlot.lite.groovy

import com.intellij.psi.tree.IElementType

class GroovyElementType(
    debugName: String,
) : IElementType(
    debugName,
    GroovyLanguage,
)

/** The nodes of the tree. What navigation does not read has a common node: [EXPRESSION] or [STATEMENT]. */
object GroovyElementTypes {
    // declarations and their parts
    val CLASS = GroovyElementType("CLASS") // also an interface, a trait, an enum, a record, an annotation
    val CLASS_BODY = GroovyElementType("CLASS_BODY")
    val ENUM_CONSTANT = GroovyElementType("ENUM_CONSTANT")
    val FIELD = GroovyElementType("FIELD")
    val IMPORT = GroovyElementType("IMPORT")
    val IMPORT_ALIAS = GroovyElementType("IMPORT_ALIAS")
    val METHOD = GroovyElementType("METHOD") // also a constructor
    val MODIFIERS = GroovyElementType("MODIFIERS") // with the annotations
    val PACKAGE = GroovyElementType("PACKAGE")
    val PARAMETER = GroovyElementType("PARAMETER") // also the variable of a loop or of a `catch`
    val PARAMETER_LIST = GroovyElementType("PARAMETER_LIST")
    val SUPER_TYPES = GroovyElementType("SUPER_TYPES")
    val VARIABLE = GroovyElementType("VARIABLE")
    val VARIABLE_DECLARATION = GroovyElementType("VARIABLE_DECLARATION")

    // types
    val ANNOTATION = GroovyElementType("ANNOTATION")
    val TYPE = GroovyElementType("TYPE")
    val TYPE_LIST = GroovyElementType("TYPE_LIST") // `<A, B>`, `throws A`, `permits A`

    // statements and their parts
    val BLOCK = GroovyElementType("BLOCK")
    val CASE = GroovyElementType("CASE")
    val CATCH = GroovyElementType("CATCH")
    val FOR = GroovyElementType("FOR")
    val HEADER = GroovyElementType("HEADER") // the parentheses of `for` and `try`
    val LABELED_STATEMENT = GroovyElementType("LABELED_STATEMENT")
    val STATEMENT = GroovyElementType("STATEMENT")
    val TRY = GroovyElementType("TRY")

    // expressions and their parts
    val ARGUMENT_LABEL = GroovyElementType("ARGUMENT_LABEL")
    val ARGUMENT_LIST = GroovyElementType("ARGUMENT_LIST")
    val ASSIGNMENT = GroovyElementType("ASSIGNMENT")
    val CALL = GroovyElementType("CALL")
    val CLOSURE = GroovyElementType("CLOSURE")
    val EXPRESSION = GroovyElementType("EXPRESSION")
    val INJECTION = GroovyElementType("INJECTION") // `$name` or `${expr}` in a string
    val LAMBDA = GroovyElementType("LAMBDA")
    val LITERAL = GroovyElementType("LITERAL")
    val MEMBER = GroovyElementType("MEMBER")
    val NAME = GroovyElementType("NAME")
    val NAMED_ARGUMENT = GroovyElementType("NAMED_ARGUMENT")
    val NEW = GroovyElementType("NEW")
    val PARENTHESES = GroovyElementType("PARENTHESES")
}

package me.kevinlot.lite.proto.parser

import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.proto.PbLanguage

class PbElementType(
    debugName: String,
) : IElementType(
    debugName,
    PbLanguage,
)

/** The nodes of the tree. The statements that navigation does not read have a common node: [STATEMENT]. */
object PbElementTypes {
    // declarations
    val ENUM_DEFINITION = PbElementType("ENUM_DEFINITION")
    val ENUM_VALUE = PbElementType("ENUM_VALUE")
    val GROUP_DEFINITION = PbElementType("GROUP_DEFINITION")
    val MAP_FIELD = PbElementType("MAP_FIELD")
    val MESSAGE_DEFINITION = PbElementType("MESSAGE_DEFINITION")
    val ONEOF_DEFINITION = PbElementType("ONEOF_DEFINITION")
    val SERVICE_DEFINITION = PbElementType("SERVICE_DEFINITION")
    val SERVICE_METHOD = PbElementType("SERVICE_METHOD")
    val SIMPLE_FIELD = PbElementType("SIMPLE_FIELD")

    // statements and their parts
    val ENUM_BODY = PbElementType("ENUM_BODY")
    val EXTEND_BODY = PbElementType("EXTEND_BODY")
    val EXTEND_DEFINITION = PbElementType("EXTEND_DEFINITION")
    val IMPORT_STATEMENT = PbElementType("IMPORT_STATEMENT")
    val MESSAGE_BODY = PbElementType("MESSAGE_BODY")
    val METHOD_OPTIONS = PbElementType("METHOD_OPTIONS")
    val ONEOF_BODY = PbElementType("ONEOF_BODY")
    val OPTION_EXPRESSION = PbElementType("OPTION_EXPRESSION") // `name = value`
    val OPTION_LIST = PbElementType("OPTION_LIST")
    val OPTION_STATEMENT = PbElementType("OPTION_STATEMENT")
    val PACKAGE_STATEMENT = PbElementType("PACKAGE_STATEMENT")
    val SERVICE_BODY = PbElementType("SERVICE_BODY")
    val STATEMENT = PbElementType("STATEMENT") // `syntax`, `reserved`, `extensions`

    // names: `a.b.C` is a node in a node, one for each of `a`, `a.b` and `a.b.C`
    val EXTENSION_NAME = PbElementType("EXTENSION_NAME")
    val IMPORT_NAME = PbElementType("IMPORT_NAME")
    val MESSAGE_TYPE_NAME = PbElementType("MESSAGE_TYPE_NAME")
    val OPTION_NAME = PbElementType("OPTION_NAME")
    val PACKAGE_NAME = PbElementType("PACKAGE_NAME")
    val SYMBOL_PATH = PbElementType("SYMBOL_PATH")
    val TYPE_NAME = PbElementType("TYPE_NAME")
}

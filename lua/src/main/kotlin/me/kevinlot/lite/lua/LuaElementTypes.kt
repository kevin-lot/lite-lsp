package me.kevinlot.lite.lua

import com.intellij.psi.tree.IElementType

class LuaElementType(
    debugName: String,
) : IElementType(
    debugName,
    LuaLanguage,
)

/** The nodes of the tree. The statements that navigation does not read have a common node: [STATEMENT]. */
object LuaElementTypes {
    // declarations
    val LABEL_STATEMENT = LuaElementType("LABEL_STATEMENT")
    val LOCAL_FUNCTION = LuaElementType("LOCAL_FUNCTION")
    val LOCAL_NAME = LuaElementType("LOCAL_NAME")
    val PARAMETER = LuaElementType("PARAMETER") // of a function, or the variable of a loop

    // statements and their parts
    val ASSIGNMENT = LuaElementType("ASSIGNMENT")
    val BLOCK = LuaElementType("BLOCK")
    val FOR_STATEMENT = LuaElementType("FOR_STATEMENT")
    val FUNCTION = LuaElementType("FUNCTION") // `function a()`
    val FUNCTION_BODY = LuaElementType("FUNCTION_BODY")
    val GOTO_STATEMENT = LuaElementType("GOTO_STATEMENT")
    val LOCAL_STATEMENT = LuaElementType("LOCAL_STATEMENT")
    val METHOD = LuaElementType("METHOD") // `function a.b()`, `function a:b()`
    val METHOD_NAME = LuaElementType("METHOD_NAME")
    val NAME_LIST = LuaElementType("NAME_LIST")
    val REPEAT_STATEMENT = LuaElementType("REPEAT_STATEMENT")
    val RETURN_STATEMENT = LuaElementType("RETURN_STATEMENT")
    val STATEMENT = LuaElementType("STATEMENT")
    val TARGET_LIST = LuaElementType("TARGET_LIST")

    // expressions
    val ARGUMENTS = LuaElementType("ARGUMENTS")
    val BINARY_EXPRESSION = LuaElementType("BINARY_EXPRESSION")
    val CALL_EXPRESSION = LuaElementType("CALL_EXPRESSION")
    val CLOSURE_EXPRESSION = LuaElementType("CLOSURE_EXPRESSION")
    val EXPRESSION_LIST = LuaElementType("EXPRESSION_LIST")
    val INDEX_EXPRESSION = LuaElementType("INDEX_EXPRESSION")
    val LITERAL = LuaElementType("LITERAL")
    val NAME_EXPRESSION = LuaElementType("NAME_EXPRESSION")
    val PARENTHESIZED_EXPRESSION = LuaElementType("PARENTHESIZED_EXPRESSION")
    val TABLE = LuaElementType("TABLE")
    val TABLE_FIELD = LuaElementType("TABLE_FIELD")
    val UNARY_EXPRESSION = LuaElementType("UNARY_EXPRESSION")
}

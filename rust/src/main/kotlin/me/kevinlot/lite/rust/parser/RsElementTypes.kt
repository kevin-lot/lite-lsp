package me.kevinlot.lite.rust.parser

import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.rust.RsLanguage

class RsElementType(
    debugName: String,
) : IElementType(
    debugName,
    RsLanguage,
)

/** The nodes of the tree. What navigation does not read has a common node: [EXPR], [PAT] or [TYPE]. */
object RsElementTypes {
    // items and their parts
    val ALIAS = RsElementType("ALIAS") // `as a`
    val BLOCK_FIELDS = RsElementType("BLOCK_FIELDS") // `{ a: A }`
    val CONSTANT = RsElementType("CONSTANT") // also a `static`
    val CONST_PARAMETER = RsElementType("CONST_PARAMETER")
    val ENUM_BODY = RsElementType("ENUM_BODY")
    val ENUM_ITEM = RsElementType("ENUM_ITEM")
    val ENUM_VARIANT = RsElementType("ENUM_VARIANT")
    val EXTERN_CRATE_ITEM = RsElementType("EXTERN_CRATE_ITEM")
    val FOREIGN_MOD_ITEM = RsElementType("FOREIGN_MOD_ITEM") // `extern "C" { … }`
    val FUNCTION = RsElementType("FUNCTION")
    val IMPL_ITEM = RsElementType("IMPL_ITEM")
    val INNER_ATTR = RsElementType("INNER_ATTR")
    val MACRO = RsElementType("MACRO") // `macro_rules! a { … }`
    val MACRO_2 = RsElementType("MACRO_2") // `macro a() { … }`
    val MACRO_CALL = RsElementType("MACRO_CALL")
    val MEMBERS = RsElementType("MEMBERS")
    val META_ITEM = RsElementType("META_ITEM") // what an attribute has between its brackets
    val MOD_DECL_ITEM = RsElementType("MOD_DECL_ITEM") // `mod a;`
    val MOD_ITEM = RsElementType("MOD_ITEM")
    val NAMED_FIELD_DECL = RsElementType("NAMED_FIELD_DECL")
    val OUTER_ATTR = RsElementType("OUTER_ATTR")
    val RET_TYPE = RsElementType("RET_TYPE")
    val SELF_PARAMETER = RsElementType("SELF_PARAMETER")
    val STRUCT_ITEM = RsElementType("STRUCT_ITEM") // also a `union`
    val TRAIT_ALIAS = RsElementType("TRAIT_ALIAS")
    val TRAIT_ITEM = RsElementType("TRAIT_ITEM")
    val TUPLE_FIELDS = RsElementType("TUPLE_FIELDS") // `(A, B)`
    val TUPLE_FIELD_DECL = RsElementType("TUPLE_FIELD_DECL")
    val TYPE_ALIAS = RsElementType("TYPE_ALIAS")
    val TYPE_PARAMETER = RsElementType("TYPE_PARAMETER")
    val TYPE_PARAMETER_LIST = RsElementType("TYPE_PARAMETER_LIST")
    val TYPE_PARAM_BOUNDS = RsElementType("TYPE_PARAM_BOUNDS") // `: A + B`
    val USE_GROUP = RsElementType("USE_GROUP")
    val USE_ITEM = RsElementType("USE_ITEM")
    val USE_SPECK = RsElementType("USE_SPECK") // `a::b as c`, `a::*` or `a::{b, c}`
    val VALUE_PARAMETER = RsElementType("VALUE_PARAMETER")
    val VALUE_PARAMETER_LIST = RsElementType("VALUE_PARAMETER_LIST")
    val VIS_RESTRICTION = RsElementType("VIS_RESTRICTION")
    val WHERE_CLAUSE = RsElementType("WHERE_CLAUSE")
    val WHERE_PRED = RsElementType("WHERE_PRED")

    // paths and types
    val ARRAY_TYPE = RsElementType("ARRAY_TYPE")
    val ASSOC_TYPE_BINDING = RsElementType("ASSOC_TYPE_BINDING") // `Item = A`
    val BOUND = RsElementType("BOUND")
    val PAREN_TYPE = RsElementType("PAREN_TYPE")
    val PATH = RsElementType("PATH")
    val PATH_TYPE = RsElementType("PATH_TYPE")
    val POLYBOUND = RsElementType("POLYBOUND") // a [BOUND], with its `for<'a>` or its `?`
    val REF_LIKE_TYPE = RsElementType("REF_LIKE_TYPE") // `&A` or `*const A`
    val TRAIT_REF = RsElementType("TRAIT_REF")
    val TRAIT_TYPE = RsElementType("TRAIT_TYPE") // `dyn A + B`
    val TUPLE_TYPE = RsElementType("TUPLE_TYPE")
    val TYPE = RsElementType("TYPE")
    val TYPE_ARGUMENT_LIST = RsElementType("TYPE_ARGUMENT_LIST")
    val TYPE_QUAL = RsElementType("TYPE_QUAL") // `<A as B>::`
    val UNIT_TYPE = RsElementType("UNIT_TYPE")

    // patterns
    val BINDING_MODE = RsElementType("BINDING_MODE") // `ref` or `mut`
    val PAT = RsElementType("PAT")
    val PAT_BINDING = RsElementType("PAT_BINDING")
    val PAT_IDENT = RsElementType("PAT_IDENT") // a [PAT_BINDING], with its `@ b`
    val PAT_STRUCT = RsElementType("PAT_STRUCT")
    val PAT_TUPLE_STRUCT = RsElementType("PAT_TUPLE_STRUCT")

    // statements and expressions, with their parts
    val ARRAY_EXPR = RsElementType("ARRAY_EXPR")
    val BLOCK = RsElementType("BLOCK")
    val BLOCK_EXPR = RsElementType("BLOCK_EXPR")
    val CALL_EXPR = RsElementType("CALL_EXPR")
    val CAST_EXPR = RsElementType("CAST_EXPR")
    val CONDITION = RsElementType("CONDITION")
    val DOT_EXPR = RsElementType("DOT_EXPR")
    val EMPTY_STMT = RsElementType("EMPTY_STMT")
    val EXPR = RsElementType("EXPR")
    val EXPR_STMT = RsElementType("EXPR_STMT")
    val FIELD_LOOKUP = RsElementType("FIELD_LOOKUP")
    val FOR_EXPR = RsElementType("FOR_EXPR")
    val IF_EXPR = RsElementType("IF_EXPR")
    val INDEX_EXPR = RsElementType("INDEX_EXPR")
    val LAMBDA_EXPR = RsElementType("LAMBDA_EXPR")
    val LET_DECL = RsElementType("LET_DECL")
    val LET_EXPR = RsElementType("LET_EXPR") // `let a = b` in a condition
    val LIT_EXPR = RsElementType("LIT_EXPR")
    val MACRO_EXPR = RsElementType("MACRO_EXPR")
    val MATCH_ARM = RsElementType("MATCH_ARM")
    val MATCH_ARM_GUARD = RsElementType("MATCH_ARM_GUARD")
    val MATCH_BODY = RsElementType("MATCH_BODY")
    val MATCH_EXPR = RsElementType("MATCH_EXPR")
    val METHOD_CALL = RsElementType("METHOD_CALL")
    val PAREN_EXPR = RsElementType("PAREN_EXPR")
    val PATH_EXPR = RsElementType("PATH_EXPR")
    val STRUCT_LITERAL = RsElementType("STRUCT_LITERAL")
    val STRUCT_LITERAL_FIELD = RsElementType("STRUCT_LITERAL_FIELD")
    val TRY_EXPR = RsElementType("TRY_EXPR")
    val TUPLE_EXPR = RsElementType("TUPLE_EXPR")
    val UNARY_EXPR = RsElementType("UNARY_EXPR")
    val UNIT_EXPR = RsElementType("UNIT_EXPR")
    val VEC_MACRO_ARGUMENT = RsElementType("VEC_MACRO_ARGUMENT")
    val WHILE_EXPR = RsElementType("WHILE_EXPR")
}

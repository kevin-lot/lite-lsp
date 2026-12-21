package me.kevinlot.lite.rust.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.ide.projectView.PresentationData
import com.intellij.lang.ASTNode
import com.intellij.navigation.ItemPresentation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiReference
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.util.IncorrectOperationException
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.core.localUseScope
import me.kevinlot.lite.rust.psi.RsElementTypes as T
import me.kevinlot.lite.rust.resolve.RsFieldReference
import me.kevinlot.lite.rust.resolve.RsInheritance
import me.kevinlot.lite.rust.resolve.RsMethodReference
import me.kevinlot.lite.rust.resolve.RsModDeclReference
import me.kevinlot.lite.rust.resolve.RsOverrideReference
import me.kevinlot.lite.rust.resolve.RsPatBindingReference
import me.kevinlot.lite.rust.resolve.RsPathReference
import me.kevinlot.lite.rust.resolve.RsStructLiteralFieldReference

// The families the grammar groups with `extends(…)`: a child of one of these types is "the" expression, pattern, type or statement of its
// parent, as the generated accessors (`findChildByClass(RsExpr.class)`) read it.
val RS_EXPRS: TokenSet = TokenSet.create(
    T.EXPR,
    T.ARRAY_EXPR,
    T.BINARY_EXPR,
    T.BLOCK_EXPR,
    T.BREAK_EXPR,
    T.CALL_EXPR,
    T.CAST_EXPR,
    T.CONT_EXPR,
    T.DOT_EXPR,
    T.FOR_EXPR,
    T.IF_EXPR,
    T.INDEX_EXPR,
    T.LAMBDA_EXPR,
    T.LET_EXPR,
    T.LIT_EXPR,
    T.LOOP_EXPR,
    T.MACRO_EXPR,
    T.MATCH_EXPR,
    T.PAREN_EXPR,
    T.PATH_EXPR,
    T.POSTFIX_DEC_EXPR,
    T.POSTFIX_INC_EXPR,
    T.PREFIX_INC_EXPR,
    T.RANGE_EXPR,
    T.RET_EXPR,
    T.STRUCT_LITERAL,
    T.TRY_EXPR,
    T.TUPLE_EXPR,
    T.UNARY_EXPR,
    T.UNDERSCORE_EXPR,
    T.UNIT_EXPR,
    T.WHILE_EXPR,
    T.YIELD_EXPR,
)

val RS_PATS: TokenSet = TokenSet.create(
    T.PAT,
    T.OR_PAT,
    T.PAT_BOX,
    T.PAT_CONST,
    T.PAT_IDENT,
    T.PAT_MACRO,
    T.PAT_RANGE,
    T.PAT_REF,
    T.PAT_REST,
    T.PAT_SLICE,
    T.PAT_STRUCT,
    T.PAT_TUP,
    T.PAT_TUPLE_STRUCT,
    T.PAT_WILD,
)

val RS_TYPES: TokenSet = TokenSet.create(
    T.TYPE_REFERENCE,
    T.ARRAY_TYPE,
    T.FN_POINTER_TYPE,
    T.FOR_IN_TYPE,
    T.INFER_TYPE,
    T.MACRO_TYPE,
    T.NEVER_TYPE,
    T.PAREN_TYPE,
    T.PATH_TYPE,
    T.REF_LIKE_TYPE,
    T.TRAIT_TYPE,
    T.TUPLE_TYPE,
    T.UNIT_TYPE,
)

val RS_STMTS: TokenSet = TokenSet.create(T.STMT, T.EXPR_STMT, T.LET_DECL, T.EMPTY_STMT)

/** An item, binding, field… that can be the target of Ctrl+Click and can be renamed. */
interface RsNamedElement : PsiNameIdentifierOwner

open class RsElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
)

open class RsNamedElementImpl(
    node: ASTNode,
) : RsElement(
    node,
), RsNamedElement {
    override fun getName(): String? = nameIdentifier?.text?.removePrefix("r#")

    // `macro_rules! name`: "macro_rules" is itself lexed as an identifier.
    override fun getNameIdentifier(): PsiElement? = if (elementType == T.MACRO) children(T.IDENTIFIER).lastOrNull() else child(T.IDENTIFIER)

    override fun getReference(): PsiReference? = RsOverrideReference(this).takeIf { RsInheritance.implementsTrait(this) }

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    /** Bindings and items declared inside a function body are only visible there. */
    override fun getUseScope(): SearchScope {
        val local = when {
            isA(T.PAT_BINDING) || isA(T.TYPE_PARAMETER) -> {
                ancestor(T.LAMBDA_EXPR, T.FUNCTION, T.IMPL_ITEM, T.TRAIT_ITEM, T.STRUCT_ITEM, T.ENUM_ITEM)
            }
            parent.isA(T.BLOCK) -> parent
            else -> null
        }
        return localUseScope(local) ?: super.getUseScope()
    }

    override fun setName(name: String): PsiElement {
        val id = nameIdentifier ?: throw IncorrectOperationException("No name identifier")
        val identifier = RsPsiFactory(project).createIdentifier(name)
        id.replace(identifier)
        return this
    }
}

/** `.foo` or `.0` */
class RsFieldLookup(
    node: ASTNode,
) : RsElement(
    node,
) {
    val nameElement: PsiElement?
        get() = child(T.IDENTIFIER) ?: child(T.INTEGER_LITERAL)

    override fun getReference(): PsiReference? = nameElement?.let { RsFieldReference(this) }
}

/** `impl Trait for Type`: a target of Go to Implementation, listed by its header. */
class RsImplItem(
    node: ASTNode,
) : RsElement(
    node,
) {
    private companion object {
        val SPACES = Regex("\\s+")
    }

    val header: String
        get() {
            val start = offsetOf(T.IMPL)
            val end = offsetOf(T.MEMBERS)
            return text
                .substring(start, end)
                .trim()
                .replace(SPACES, " ")
        }

    override fun getPresentation(): ItemPresentation = PresentationData(header, containingFile.name, null, null)

    override fun getTextOffset(): Int = child(T.IMPL)?.textOffset ?: super.getTextOffset()

    /** The offset in this impl of its child of [type], or its end when it has none. */
    private fun offsetOf(type: IElementType): Int = child(type)?.startOffsetInParent ?: textLength
}

/** `.foo(...)` */
class RsMethodCall(
    node: ASTNode,
) : RsElement(
    node,
) {
    val nameElement: PsiElement?
        get() = child(T.IDENTIFIER)

    override fun getReference(): PsiReference? = nameElement?.let { RsMethodReference(this) }
}

/** `mod foo;`: Ctrl+Click on the name opens `foo.rs` / `foo/mod.rs`. */
class RsModDeclItem(
    node: ASTNode,
) : RsNamedElementImpl(
    node,
) {
    override fun getReference(): PsiReference? = nameIdentifier?.let { RsModDeclReference(this) }
}

/**
 * `let x = …`, `|x| …`, `Some(x)`: a binding declaration, except when the identifier names an existing unit variant or const (`None`,
 * `MAX`): then it is a reference.
 */
class RsPatBinding(
    node: ASTNode,
) : RsNamedElementImpl(
    node,
) {
    /** `ref x`, `mut x`: such a binding is never a path. */
    val bindingMode: PsiElement?
        get() = child(T.BINDING_MODE)

    override fun getReference(): PsiReference? = RsPatBindingReference(this)
}

/** `a::b::c`: the reference is on the last segment of each (nested) path node. */
class RsPath(
    node: ASTNode,
) : RsElement(
    node,
) {
    private companion object {
        val SEGMENTS = TokenSet.create(T.IDENTIFIER, T.SELF, T.SUPER, T.CRATE, T.CSELF)
    }

    val identifier: PsiElement?
        get() = child(T.IDENTIFIER)

    /** The qualifier, `a::b` in `a::b::c`. */
    val qualifier: RsPath?
        get() = child(T.PATH) as RsPath?

    val referenceName: String?
        get() = referenceNameElement?.text?.removePrefix("r#")

    /** The segment token: identifier, `self`, `super`, `crate` or `Self`. */
    val referenceNameElement: PsiElement?
        get() = child(SEGMENTS)

    override fun getReference(): PsiReference? = referenceNameElement?.let { RsPathReference(this) }
}

/** `Foo { bar: 1, baz }` */
class RsStructLiteralField(
    node: ASTNode,
) : RsElement(
    node,
) {
    val nameElement: PsiElement?
        get() = child(T.IDENTIFIER) ?: child(T.INTEGER_LITERAL)

    override fun getReference(): PsiReference? = nameElement?.let { RsStructLiteralFieldReference(this) }
}

/**
 * The Rust tree: generic nodes ([RsElement]); declarations ([RsNamedElement]) and references ([RsPath]…) get a class. [create] chooses the
 * class from the element type.
 */
object RsPsi {
    /** Declarations: the target of Ctrl+Click, renamed and searched by Find Usages. */
    val NAMED: TokenSet = TokenSet.create(
        T.FUNCTION,
        T.CONSTANT,
        T.STRUCT_ITEM,
        T.ENUM_ITEM,
        T.ENUM_VARIANT,
        T.NAMED_FIELD_DECL,
        T.TRAIT_ITEM,
        T.TYPE_ALIAS,
        T.MOD_ITEM,
        T.MOD_DECL_ITEM,
        T.TYPE_PARAMETER,
        T.CONST_PARAMETER,
        T.PAT_BINDING,
        T.ALIAS,
        T.EXTERN_CRATE_ITEM,
        T.TRAIT_ALIAS,
        T.MACRO,
        T.MACRO_2,
    )

    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            T.PATH -> RsPath(node)
            T.METHOD_CALL -> RsMethodCall(node)
            T.FIELD_LOOKUP -> RsFieldLookup(node)
            T.IMPL_ITEM -> RsImplItem(node)
            T.STRUCT_LITERAL_FIELD -> RsStructLiteralField(node)
            T.PAT_BINDING -> RsPatBinding(node)
            T.MOD_DECL_ITEM -> RsModDeclItem(node)
            in NAMED -> RsNamedElementImpl(node)
            else -> RsElement(node)
        }
    }
}

val PsiElement.elementType: IElementType?
    get() = node?.elementType

/** The `self` parameter of a function. */
val PsiElement.selfParameter: PsiElement?
    get() = child(T.VALUE_PARAMETER_LIST)?.child(T.SELF_PARAMETER)

/** The trait path of an `impl Trait for X`, of a `<X as Trait>` or of a bound: the path of its `TRAIT_REF` child. */
val PsiElement.traitPath: RsPath?
    get() = child(T.TRAIT_REF)?.child(T.PATH) as RsPath?

/** The nearest ancestor of one of [types], not crossing the file (`PsiTreeUtil.getParentOfType`). */
fun PsiElement.ancestor(vararg types: IElementType): PsiElement? {
    var cur = parent
    while (cur != null && cur !is PsiFile) {
        if (cur.elementType in types) return cur
        cur = cur.parent
    }
    return null
}

/** The first child of [type] (a node or a token). */
fun PsiElement.child(type: IElementType): PsiElement? = node?.findChildByType(type)?.psi

/** The first child whose type is in [types]: [RS_EXPRS] for the expression of a node, [RS_TYPES] for its type… */
fun PsiElement.child(types: TokenSet): PsiElement? = node?.findChildByType(types)?.psi

fun PsiElement.children(type: IElementType): List<PsiElement> = children(TokenSet.create(type))

fun PsiElement.children(types: TokenSet): List<PsiElement> = node?.getChildren(types).orEmpty().map { it.psi }

/** The first node of [type] below this one (`PsiTreeUtil.findChildOfType`). */
fun PsiElement.descendant(type: IElementType): PsiElement? = descendants(type).firstOrNull()

/** Every node of [type] below this one, in document order (`PsiTreeUtil.findChildrenOfType`). */
fun PsiElement.descendants(type: IElementType): List<PsiElement> = descendants(TokenSet.create(type))

/** Every node whose type is in [types] below this one, in document order (`PsiTreeUtil.findChildrenOfAnyType`). */
fun PsiElement.descendants(types: TokenSet): List<PsiElement> {
    val out = mutableListOf<PsiElement>()

    fun visit(e: PsiElement) {
        var c = e.firstChild
        while (c != null) {
            if (c.isAny(types)) out += c
            visit(c)
            c = c.nextSibling
        }
    }
    visit(this)
    return out
}

fun PsiElement.isAny(types: TokenSet): Boolean = node?.elementType in types

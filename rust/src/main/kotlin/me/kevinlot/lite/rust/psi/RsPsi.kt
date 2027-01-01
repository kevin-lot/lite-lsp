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
import me.kevinlot.lite.core.LiteOverrideReference
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.core.localUseScope
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.resolve.RsFieldReference
import me.kevinlot.lite.rust.resolve.RsInheritance
import me.kevinlot.lite.rust.resolve.RsMethodReference
import me.kevinlot.lite.rust.resolve.RsModDeclReference
import me.kevinlot.lite.rust.resolve.RsPatBindingReference
import me.kevinlot.lite.rust.resolve.RsPathReference
import me.kevinlot.lite.rust.resolve.RsStructLiteralFieldReference

// The families of nodes: the first child of one of these types is "the" expression, pattern, type or statement of its
// parent.
val RS_EXPRS: TokenSet = TokenSet.create(
    E.ARRAY_EXPR,
    E.BLOCK_EXPR,
    E.CALL_EXPR,
    E.CAST_EXPR,
    E.DOT_EXPR,
    E.EXPR,
    E.FOR_EXPR,
    E.IF_EXPR,
    E.INDEX_EXPR,
    E.LAMBDA_EXPR,
    E.LET_EXPR,
    E.LIT_EXPR,
    E.MACRO_EXPR,
    E.MATCH_EXPR,
    E.PAREN_EXPR,
    E.PATH_EXPR,
    E.STRUCT_LITERAL,
    E.TRY_EXPR,
    E.TUPLE_EXPR,
    E.UNARY_EXPR,
    E.UNIT_EXPR,
    E.WHILE_EXPR,
)

val RS_PATS: TokenSet = TokenSet.create(
    E.PAT,
    E.PAT_IDENT,
    E.PAT_STRUCT,
    E.PAT_TUPLE_STRUCT,
)

val RS_TYPES: TokenSet = TokenSet.create(
    E.ARRAY_TYPE,
    E.PAREN_TYPE,
    E.PATH_TYPE,
    E.REF_LIKE_TYPE,
    E.TRAIT_TYPE,
    E.TUPLE_TYPE,
    E.TYPE,
    E.UNIT_TYPE,
)

val RS_STMTS: TokenSet = TokenSet.create(E.EMPTY_STMT, E.EXPR_STMT, E.LET_DECL)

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
    override fun getName(): String? {
        return nameIdentifier
            ?.text
            ?.removePrefix("r#")
    }

    override fun getNameIdentifier(): PsiElement? {
        return child(T.IDENT)
    }

    override fun getReference(): PsiReference? {
        return LiteOverrideReference(this, RsInheritance).takeIf { RsInheritance.implementsTrait(this) }
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    /** Bindings and items declared inside a function body are only visible there. */
    override fun getUseScope(): SearchScope {
        val local = when {
            isA(E.PAT_BINDING) || isA(E.TYPE_PARAMETER) -> {
                ancestor(
                    E.LAMBDA_EXPR,
                    E.FUNCTION,
                    E.IMPL_ITEM,
                    E.TRAIT_ITEM,
                    E.STRUCT_ITEM,
                    E.ENUM_ITEM,
                )
            }
            parent.isA(E.BLOCK) -> parent
            else -> null
        }
        return localUseScope(local) ?: super.getUseScope()
    }

    override fun setName(name: String): PsiElement {
        nameIdentifier.renameLeaf(name)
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
        get() {
            return child(T.IDENT) ?: child(T.INTEGER)
        }

    override fun getReference(): PsiReference? {
        return nameElement?.let { RsFieldReference(this) }
    }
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
            val start = offsetOf(T.kw("impl"))
            val end = offsetOf(E.MEMBERS)
            return text
                .substring(start, end)
                .trim()
                .replace(SPACES, " ")
        }

    override fun getPresentation(): ItemPresentation {
        return PresentationData(header, containingFile.name, null, null)
    }

    override fun getTextOffset(): Int {
        return child(T.kw("impl"))?.textOffset ?: super.getTextOffset()
    }

    /** The offset in this impl of its child of [type], or its end when it has none. */
    private fun offsetOf(type: IElementType): Int {
        return child(type)?.startOffsetInParent ?: textLength
    }
}

/** `.foo(...)` */
class RsMethodCall(
    node: ASTNode,
) : RsElement(
    node,
) {
    val nameElement: PsiElement?
        get() {
            return child(T.IDENT)
        }

    override fun getReference(): PsiReference? {
        return nameElement?.let { RsMethodReference(this) }
    }
}

/** `mod foo;`: Ctrl+Click on the name opens `foo.rs` / `foo/mod.rs`. */
class RsModDeclItem(
    node: ASTNode,
) : RsNamedElementImpl(
    node,
) {
    override fun getReference(): PsiReference? {
        return nameIdentifier?.let { RsModDeclReference(this) }
    }
}

/**
 * `let x = …`, `|x| …`, `Some(x)`: a binding declaration, except when the identifier names an existing unit variant or
 * const (`None`, `MAX`): then it is a reference.
 */
class RsPatBinding(
    node: ASTNode,
) : RsNamedElementImpl(
    node,
) {
    /** `ref x`, `mut x`: such a binding is never a path. */
    val bindingMode: PsiElement?
        get() {
            return child(E.BINDING_MODE)
        }

    override fun getReference(): PsiReference? {
        return RsPatBindingReference(this)
    }
}

/** `a::b::c`: the reference is on the last segment of each (nested) path node. */
class RsPath(
    node: ASTNode,
) : RsElement(
    node,
) {
    private companion object {
        val SEGMENTS = TokenSet.create(
            T.IDENT,
            T.kw("self"),
            T.kw("super"),
            T.kw("crate"),
            T.kw("Self"),
        )
    }

    val identifier: PsiElement?
        get() {
            return child(T.IDENT)
        }

    /** The qualifier, `a::b` in `a::b::c`. */
    val qualifier: RsPath?
        get() {
            return child(E.PATH) as RsPath?
        }

    val referenceName: String?
        get() {
            return referenceNameElement
                ?.text
                ?.removePrefix("r#")
        }

    /** The segment token: identifier, `self`, `super`, `crate` or `Self`. */
    val referenceNameElement: PsiElement?
        get() {
            return child(SEGMENTS)
        }

    override fun getReference(): PsiReference? {
        return referenceNameElement?.let { RsPathReference(this) }
    }
}

/** `Foo { bar: 1, baz }` */
class RsStructLiteralField(
    node: ASTNode,
) : RsElement(
    node,
) {
    val nameElement: PsiElement?
        get() {
            return child(T.IDENT) ?: child(T.INTEGER)
        }

    override fun getReference(): PsiReference? {
        return nameElement?.let { RsStructLiteralFieldReference(this) }
    }
}

/**
 * The Rust tree: generic nodes ([RsElement]); declarations ([RsNamedElement]) and references ([RsPath]…) get a class.
 * [create] chooses the class from the element type.
 */
object RsPsi {
    /** Declarations: the target of Ctrl+Click, renamed and searched by Find Usages. */
    val NAMED: TokenSet = TokenSet.create(
        E.FUNCTION,
        E.CONSTANT,
        E.STRUCT_ITEM,
        E.ENUM_ITEM,
        E.ENUM_VARIANT,
        E.NAMED_FIELD_DECL,
        E.TRAIT_ITEM,
        E.TYPE_ALIAS,
        E.MOD_ITEM,
        E.MOD_DECL_ITEM,
        E.TYPE_PARAMETER,
        E.CONST_PARAMETER,
        E.PAT_BINDING,
        E.ALIAS,
        E.EXTERN_CRATE_ITEM,
        E.TRAIT_ALIAS,
        E.MACRO,
        E.MACRO_2,
    )

    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            E.PATH -> RsPath(node)
            E.METHOD_CALL -> RsMethodCall(node)
            E.FIELD_LOOKUP -> RsFieldLookup(node)
            E.IMPL_ITEM -> RsImplItem(node)
            E.STRUCT_LITERAL_FIELD -> RsStructLiteralField(node)
            E.PAT_BINDING -> RsPatBinding(node)
            E.MOD_DECL_ITEM -> RsModDeclItem(node)
            in NAMED -> RsNamedElementImpl(node)
            else -> RsElement(node)
        }
    }
}

val PsiElement.elementType: IElementType?
    get() {
        return node?.elementType
    }

/** The `self` parameter of a function. */
val PsiElement.selfParameter: PsiElement?
    get() {
        return child(E.VALUE_PARAMETER_LIST)?.child(E.SELF_PARAMETER)
    }

/** The trait path of an `impl Trait for X`, of a `<X as Trait>` or of a bound: the path of its `TRAIT_REF` child. */
val PsiElement.traitPath: RsPath?
    get() {
        return child(E.TRAIT_REF)?.child(E.PATH) as RsPath?
    }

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
fun PsiElement.child(type: IElementType): PsiElement? {
    return node
        ?.findChildByType(type)
        ?.psi
}

/** The first child whose type is in [types]: [RS_EXPRS] for the expression of a node, [RS_TYPES] for its type… */
fun PsiElement.child(types: TokenSet): PsiElement? {
    return node
        ?.findChildByType(types)
        ?.psi
}

fun PsiElement.children(type: IElementType): List<PsiElement> {
    return children(TokenSet.create(type))
}

fun PsiElement.children(types: TokenSet): List<PsiElement> {
    return node
        ?.getChildren(types)
        .orEmpty()
        .map { it.psi }
}

/** The first node of [type] below this one (`PsiTreeUtil.findChildOfType`). */
fun PsiElement.descendant(type: IElementType): PsiElement? {
    return descendants(type).firstOrNull()
}

/** Every node of [type] below this one, in document order (`PsiTreeUtil.findChildrenOfType`). */
fun PsiElement.descendants(type: IElementType): List<PsiElement> {
    return descendants(TokenSet.create(type))
}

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

fun PsiElement.isAny(types: TokenSet): Boolean {
    return node?.elementType in types
}

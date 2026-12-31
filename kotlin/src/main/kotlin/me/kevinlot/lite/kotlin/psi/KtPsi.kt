package me.kevinlot.lite.kotlin.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiReference
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.core.localUseScope
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.kotlin.KtFile
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.parser.KtElementTypes as E
import me.kevinlot.lite.kotlin.resolve.KtOverrideReference
import me.kevinlot.lite.kotlin.resolve.KtSimpleNameReference

private val SPACES_AND_BACKTICKS = Regex("[\\s`]")

/** Declaration with a name: Ctrl+Click target, rename subject. */
abstract class KtNamedDeclaration(
    node: ASTNode,
) : KtElement(
    node,
), PsiNameIdentifierOwner {
    val modifierList: PsiElement?
        get() {
            return child(E.MODIFIER_LIST)
        }

    val typeParameters: List<KtTypeParameter>
        get() {
            return (child(E.TYPE_PARAMETER_LIST) as? KtElement)
                ?.childrenOf<KtTypeParameter>()
                .orEmpty()
        }

    override fun getName(): String? {
        return nameIdentifier
            ?.text
            ?.removeSurrounding("`")
    }

    override fun getNameIdentifier(): PsiElement? {
        return child(T.IDENT)
    }

    override fun getReference(): PsiReference? {
        return KtOverrideReference(this).takeIf { nameIdentifier != null && hasModifier(T.kw("override")) }
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    /**
     * Locals, parameters, type parameters and `private` declarations are only visible in their container: Find Usages /
     * rename search there (intersected with the scope chosen by the user).
     */
    override fun getUseScope(): SearchScope {
        val container = visibilityContainer()
        return localUseScope(container) ?: super.getUseScope()
    }

    fun hasModifier(token: IElementType): Boolean {
        return modifierList?.node?.findChildByType(token) != null
    }

    override fun setName(name: String): PsiElement {
        nameIdentifier.renameLeaf(KtNames.written(name))
        return this
    }

    private fun visibilityContainer(): PsiElement? {
        val p = parent ?: return null
        return when {
            this is KtTypeParameter -> p.parent
            this is KtParameter && !(isProperty && p.parent?.node?.elementType == E.PRIMARY_CONSTRUCTOR) ->
                p.parent // fun, lambda, catch, for
            this is KtDestructuringEntry -> p.parent
            p.node.elementType == E.BLOCK -> p // local val/fun/class
            p.node.elementType == E.FOR -> p
            hasModifier(T.kw("private")) -> p as? KtFile ?: p.parent // private top-level: file; member: class
            else -> null
        }
    }
}

/**
 * Hand-written, minimal PSI over the tree of the parser: only what highlighting, navigation, rename and imports need.
 * Every other node is a plain [KtElement].
 */
open class KtElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    fun child(type: IElementType): PsiElement? {
        return node
            .findChildByType(type)
            ?.psi
    }

    inline fun <reified T : PsiElement> childrenOf(): List<T> {
        return children.filterIsInstance<T>()
    }

    fun childrenOf(type: IElementType): List<PsiElement> {
        return node
            .getChildren(TokenSet.create(type))
            .map { it.psi }
    }
}

class KtClass(
    node: ASTNode,
) : KtNamedDeclaration(
    node,
) {
    val body: KtElement?
        get() {
            return child(E.CLASS_BODY) as? KtElement
        }

    val isEnum: Boolean
        get() {
            return hasModifier(T.kw("enum"))
        }

    val isInterface: Boolean
        get() {
            return node.findChildByType(T.kw("interface")) != null
        }

    val primaryConstructorParameters: List<KtParameter>
        get() {
            val constructor = child(E.PRIMARY_CONSTRUCTOR) as? KtElement
            val parameters = constructor?.child(E.VALUE_PARAMETER_LIST) as? KtElement
            return parameters
                ?.childrenOf<KtParameter>()
                .orEmpty()
        }

    val superTypeReferences: List<KtElement>
        get() {
            return superTypes(this)
        }
}

/** `val (a, b) = pair` */
class KtDestructuringEntry(
    node: ASTNode,
) : KtNamedDeclaration(
    node,
) {
    val typeReference: KtElement?
        get() {
            return child(E.TYPE_REFERENCE) as? KtElement
        }
}

class KtEnumEntry(
    node: ASTNode,
) : KtNamedDeclaration(
    node,
)

class KtFunction(
    node: ASTNode,
) : KtNamedDeclaration(
    node,
) {
    val bodyExpression: PsiElement?
        get() {
            return child(E.BLOCK)
                ?: children.lastOrNull {
                    it.node.elementType != E.TYPE_REFERENCE && it is KtElement && it.prevSiblingIs(T.ASSIGN)
                }
        }

    /** `fun Foo.bar()`: the type reference before the name. */
    val receiverTypeReference: KtElement?
        get() {
            return typeRefBeforeName(this)
        }

    /** `fun bar(): Foo`: the type reference after the parameter list. */
    val returnTypeReference: KtElement?
        get() {
            return typeRefAfter(this, E.VALUE_PARAMETER_LIST)
        }

    val valueParameters: List<KtParameter>
        get() {
            return (child(E.VALUE_PARAMETER_LIST) as? KtElement)
                ?.childrenOf<KtParameter>()
                .orEmpty()
        }
}

class KtImportDirective(
    node: ASTNode,
) : KtElement(
    node,
) {
    val aliasName: String?
        get() {
            return (child(E.IMPORT_ALIAS) as? KtElement)
                ?.child(T.IDENT)
                ?.text
        }

    /** `a.b.C` (without `.*` and alias). */
    val importedPath: QualifiedName?
        get() {
            return pathOf(this)?.let(::QualifiedName)
        }

    val isAllUnder: Boolean
        get() {
            return node.findChildByType(T.STAR) != null
        }
}

/** A simple name in an expression, a type, an import or a package directive. */
class KtNameReferenceExpression(
    node: ASTNode,
) : KtElement(
    node,
) {
    val identifier: PsiElement?
        get() {
            return child(T.IDENT)
        }

    val referencedName: String?
        get() {
            return identifier
                ?.text
                ?.removeSurrounding("`")
        }

    override fun getReference(): PsiReference? {
        return identifier?.let { KtSimpleNameReference(this) }
    }
}

class KtObjectDeclaration(
    node: ASTNode,
) : KtNamedDeclaration(
    node,
) {
    val body: KtElement?
        get() {
            return child(E.CLASS_BODY) as? KtElement
        }

    val isCompanion: Boolean
        get() {
            return hasModifier(T.kw("companion"))
        }

    val superTypeReferences: List<KtElement>
        get() {
            return superTypes(this)
        }

    /** `companion object` without a name is called `Companion`. */
    override fun getName(): String? {
        return super.getName() ?: "Companion".takeIf { isCompanion }
    }
}

class KtPackageDirective(
    node: ASTNode,
) : KtElement(
    node,
) {
    val packageName: PackageName
        get() {
            return PackageName(pathOf(this).orEmpty())
        }
}

class KtParameter(
    node: ASTNode,
) : KtNamedDeclaration(
    node,
) {
    /** `class A(val x: Int)` */
    val isProperty: Boolean
        get() {
            return node.findChildByType(T.VAL_VAR) != null
        }

    val typeReference: KtElement?
        get() {
            return child(E.TYPE_REFERENCE) as? KtElement
        }
}

class KtProperty(
    node: ASTNode,
) : KtNamedDeclaration(
    node,
) {
    val delegateExpression: PsiElement?
        get() {
            return (child(E.PROPERTY_DELEGATE) as? KtElement)
                ?.children
                ?.lastOrNull()
        }

    val initializer: PsiElement?
        get() {
            return children.firstOrNull { it is KtElement && it.prevSiblingIs(T.ASSIGN) }
        }

    val isLocal: Boolean
        get() {
            return parent !is KtFile && parent?.node?.elementType != E.CLASS_BODY
        }

    val receiverTypeReference: KtElement?
        get() {
            return typeRefBeforeName(this)
        }

    val typeReference: KtElement?
        get() {
            return typeRefAfter(this, T.IDENT)
        }
}

class KtTypeAlias(
    node: ASTNode,
) : KtNamedDeclaration(
    node,
) {
    val typeReference: KtElement?
        get() {
            return child(E.TYPE_REFERENCE) as? KtElement
        }
}

class KtTypeParameter(
    node: ASTNode,
) : KtNamedDeclaration(
    node,
) {
    val boundTypeReference: KtElement?
        get() {
            return child(E.TYPE_REFERENCE) as? KtElement
        }
}

/** Element type -> PSI class. */
object KtPsiFactoryImpl {
    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            E.CLASS -> KtClass(node)
            E.DESTRUCTURING_DECLARATION_ENTRY -> KtDestructuringEntry(node)
            E.ENUM_ENTRY -> KtEnumEntry(node)
            E.FUN -> KtFunction(node)
            E.IMPORT_DIRECTIVE -> KtImportDirective(node)
            E.OBJECT_DECLARATION -> KtObjectDeclaration(node)
            E.PACKAGE_DIRECTIVE -> KtPackageDirective(node)
            E.PROPERTY -> KtProperty(node)
            E.REFERENCE_EXPRESSION -> KtNameReferenceExpression(node)
            E.TYPE_PARAMETER -> KtTypeParameter(node)
            E.TYPEALIAS -> KtTypeAlias(node)
            E.VALUE_PARAMETER -> KtParameter(node)
            else -> KtElement(node)
        }
    }
}

private fun PsiElement.prevSiblingIs(token: IElementType): Boolean {
    var p = prevSibling
    while (p != null && (p.node.elementType in T.WHITESPACES || p.node.elementType in T.COMMENTS)) p = p.prevSibling
    return p?.node?.elementType == token
}

/** `a . b.`c`` -> `a.b.c` */
internal fun compactPath(text: String): String {
    return text.replace(SPACES_AND_BACKTICKS, "")
}

/** `a.b.C` of an import or package directive, without spaces and backticks. */
private fun pathOf(directive: KtElement): String? {
    return directive
        .children
        .firstOrNull { it.node.elementType == E.DOT_QUALIFIED_EXPRESSION || it is KtNameReferenceExpression }
        ?.text
        ?.let(::compactPath)
}

/** `object : Runnable { … }` expression body. */
private fun superTypes(e: KtElement): List<KtElement> {
    return (e.child(E.SUPER_TYPE_LIST) as? KtElement)
        ?.childrenOf<KtElement>()
        .orEmpty()
        .mapNotNull { entry ->
            entry.child(E.TYPE_REFERENCE) as? KtElement
                ?: (entry.child(E.CONSTRUCTOR_CALLEE) as? KtElement)?.child(E.TYPE_REFERENCE) as? KtElement
        }
}

private fun typeRefAfter(
    decl: KtElement,
    anchor: IElementType,
): KtElement? {
    var n = decl
        .node
        .findChildByType(anchor)
        ?.treeNext
    while (n != null) {
        when (n.elementType) {
            T.ASSIGN,
            E.BLOCK,
            E.PROPERTY_ACCESSOR,
            T.kw("by") -> return null
            E.TYPE_REFERENCE -> return n.psi as? KtElement
        }
        n = n.treeNext
    }
    return null
}

private fun typeRefBeforeName(decl: KtElement): KtElement? {
    var n = decl.node.firstChildNode
    while (n != null && n.elementType != T.IDENT) {
        if (n.elementType == E.TYPE_REFERENCE) return n.psi as? KtElement
        n = n.treeNext
    }
    return null
}

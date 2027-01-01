package me.kevinlot.lite.qml.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.qml.parser.QmlElementTypes as Q
import me.kevinlot.lite.qml.resolve.QmlPropertyReference
import me.kevinlot.lite.qml.resolve.QmlResolver
import me.kevinlot.lite.qml.resolve.QmlTypeReference
import me.kevinlot.lite.qml.resolve.QmlTypes
import me.kevinlot.lite.typescript.lexer.TsTokens as T
import me.kevinlot.lite.typescript.parser.TsElementTypes
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import me.kevinlot.lite.typescript.resolve.TsHostDecl
import me.kevinlot.lite.typescript.resolve.TsHostScope
import me.kevinlot.lite.typescript.resolve.TsType

private val IDENTIFIERS = TokenSet.create(T.IDENTIFIER)
private val SOFT_KEYWORDS = TokenSet.create(T.SOFT_KEYWORD)

open class QmlElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    private companion object {
        val MODIFIERS = TokenSet.orSet(SOFT_KEYWORDS, T.KEYWORD_SET)
    }

    val type: IElementType
        get() {
            return node.elementType
        }

    fun child(t: IElementType): PsiElement? {
        return node
            .findChildByType(t)
            ?.psi
    }

    /** Text of the soft keywords and keywords among the direct tokens (`readonly`, `default`…). */
    fun hasModifier(text: String): Boolean {
        return node
            .getChildren(MODIFIERS)
            .any { it.text == text }
    }
}

/** `a.b: value`. */
class QmlBinding(
    node: ASTNode,
) : QmlElement(
    node,
) {
    val path: String?
        get() {
            return target
                ?.text
                ?.replace(" ", "")
        }

    val target: QmlPropertyRef?
        get() {
            return child(Q.PROPERTY_REF) as? QmlPropertyRef
        }

    val value: PsiElement?
        get() {
            return children.lastOrNull { it !is QmlPropertyRef }
        }
}

/** `import QtQuick.Layouts 1.15 as L` / `import "dir"`; with an alias, a JavaScript namespace (`L.Layout`). */
class QmlImport(
    node: ASTNode,
) : QmlElement(
    node,
), TsHostDecl {
    val alias: String?
        get() {
            val asToken = node
                .getChildren(SOFT_KEYWORDS)
                .firstOrNull { it.text == "as" }
                ?: return null
            var n = asToken.treeNext
            while (n != null && n.elementType != T.IDENTIFIER) n = n.treeNext
            return n?.text
        }

    val path: LinkPath?
        get() {
            return node
                .findChildByType(T.STRING)
                ?.text
                ?.let { LinkPath(TsNamedDecl.unquote(it)) }
        }

    val uri: QmlModuleUri?
        get() {
            return child(Q.MODULE_URI)
                ?.text
                ?.let { QmlModuleUri(it.replace(" ", "")) }
        }

    override fun hostType(): TsType {
        return QmlTypes.namespace(this)
    }
}

/**
 * `id:`, `property`, `signal`, `enum`, enum member, signal parameter, inline `component`: named by their first
 * identifier.
 */
class QmlNamed(
    node: ASTNode,
) : QmlElement(
    node,
), PsiNameIdentifierOwner, TsHostDecl {
    val isAlias: Boolean
        get() {
            return type == Q.PROPERTY && node.getChildren(SOFT_KEYWORDS).any { it.text == "alias" }
        }

    val typeRef: QmlTypeRef?
        get() {
            return PsiTreeUtil.getChildOfType(this, QmlTypeRef::class.java)
        }

    /** Binding value of a property (an object, or JavaScript). */
    val value: PsiElement?
        get() {
            return node
                .getChildren(null)
                .dropWhile { it.elementType != T.COLON }
                .firstOrNull { it.elementType != T.COLON && it.psi !is PsiWhiteSpace && it.elementType !in T.COMMENTS }
                ?.psi
        }

    override fun getName(): String? {
        return nameIdentifier?.text
    }

    override fun getNameIdentifier(): PsiElement? {
        return node
            .findChildByType(T.IDENTIFIER)
            ?.psi
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    /** `id`s are only visible in their document. */
    override fun getUseScope(): SearchScope {
        if (type == Q.ID) return LocalSearchScope(containingFile)
        return super.getUseScope()
    }

    override fun hostType(): TsType {
        return QmlTypes.ofDeclaration(this)
    }

    override fun setName(name: String): PsiElement {
        nameIdentifier.renameLeaf(name)
        return this
    }
}

/** `Type { members }`: also a JavaScript scope (ids, its properties, the document's root properties). */
class QmlObject(
    node: ASTNode,
) : QmlElement(
    node,
), TsHostScope, TsHostDecl {
    val body: PsiElement?
        get() {
            return child(Q.OBJECT_BODY)
        }

    val id: QmlNamed?
        get() {
            return members.firstOrNull { it.node.elementType == Q.ID } as? QmlNamed
        }

    val members: List<PsiElement>
        get() {
            return body
                ?.children
                ?.toList()
                .orEmpty()
        }

    val typeName: String?
        get() {
            return typeRef?.text
        }

    val typeRef: QmlTypeRef?
        get() {
            return child(Q.TYPE_REF) as? QmlTypeRef
        }

    fun binding(path: String): QmlBinding? {
        return members
            .filterIsInstance<QmlBinding>()
            .firstOrNull { it.path == path }
    }

    /** In a `.qmltypes` file: the value of `name: "…"` (and other string fields). */
    fun field(key: String): String? {
        return binding(key)
            ?.value
            ?.takeIf { it.node.elementType == TsElementTypes.LITERAL }
            ?.text
            ?.let { TsNamedDecl.unquote(it) }
    }

    override fun hostLookup(
        name: String,
        place: PsiElement,
    ): List<PsiElement> {
        return QmlResolver.javaScriptName(name, this)
    }

    override fun hostType(): TsType {
        return QmlTypes.ofObjectValue(this)
    }
}

/** A property name in a binding, a group or `on`: `anchors.fill`, `Layout.fillWidth`, `onClicked`. */
class QmlPropertyRef(
    node: ASTNode,
) : QmlElement(
    node,
) {
    val nameElement: PsiElement?
        get() {
            return node
                .getChildren(IDENTIFIERS)
                .lastOrNull()
                ?.psi
        }

    val qualifier: QmlPropertyRef?
        get() {
            return firstChild as? QmlPropertyRef
        }

    val referencedName: String?
        get() {
            return nameElement?.text
        }

    override fun getReference(): PsiReference? {
        return nameElement?.let { QmlPropertyReference(this) }
    }
}

/** A type name: `Rectangle`, `Controls.Button`, `list<Item>`'s `Item`. */
class QmlTypeRef(
    node: ASTNode,
) : QmlElement(
    node,
) {
    val nameElement: PsiElement?
        get() {
            return node
                .getChildren(IDENTIFIERS)
                .lastOrNull()
                ?.psi
        }

    /** `Controls` in `Controls.Button` (an import alias). */
    val qualifier: String?
        get() {
            return text
                .substringBeforeLast('.', "")
                .takeIf { it.isNotEmpty() }
        }

    val referencedName: String?
        get() {
            return nameElement?.text
        }

    override fun getReference(): PsiReference? {
        return nameElement?.let { QmlTypeReference(this) }
    }
}

object QmlPsiFactoryImpl {
    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            Q.OBJECT -> QmlObject(node)
            Q.BINDING -> QmlBinding(node)
            Q.PROPERTY_REF -> QmlPropertyRef(node)
            Q.TYPE_REF -> QmlTypeRef(node)
            Q.IMPORT -> QmlImport(node)
            in Q.DECLARATIONS -> QmlNamed(node)
            else -> QmlElement(node)
        }
    }
}

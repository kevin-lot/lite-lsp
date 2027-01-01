package me.kevinlot.lite.dart

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteOverrideReference
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.core.localUseScope
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.core.renamePath
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

open class DartElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    val type: IElementType
        get() {
            return node.elementType
        }
}

/** The label of a record literal is the field of the record type the literal is given to, when one is written. */
class DartFieldReference(
    element: DartName,
) : PsiReferenceBase<DartName>(
    element,
    TextRange(0, element.textLength),
    true,
) {
    override fun handleElementRename(newElementName: String): PsiElement {
        return element.setName(newElementName)
    }

    override fun resolve(): PsiElement? {
        return (DartTypes.expected(element.declaration.parent) as? DartType.Record)
            ?.let { DartPatterns.recordField(it, element.text) }
            ?.takeIf { it != element }
    }
}

/**
 * A declared name, also of a variable that a pattern binds (`final (a, b) = …`, `case int n`). The name of an extension
 * and the label of a record field (`({int n})`, `(n: 1)`) are labels.
 */
class DartName(
    node: ASTNode,
) : DartElement(
    node,
), PsiNameIdentifierOwner {
    private companion object {
        val LOCALS = setOf(
            E.VAR_ACCESS_DECLARATION,
            E.VAR_DECLARATION_LIST_PART,
            E.VARIABLE_PATTERN,
            E.CATCH_PART,
            E.FOR_IN_PART,
        )
    }

    /** What the name is the name of: a declaration, or the pattern around a bound variable. */
    val declaration: PsiElement
        get() {
            return parent
        }

    /**
     * The name of an extension or the label of a record field: no variable, whatever pattern or type it is written in.
     */
    val isLabel: Boolean
        get() {
            return isA(E.LABEL)
        }

    val isLocal: Boolean
        get() {
            return declaration.elementType in LOCALS && PsiTreeUtil.findFirstParent(this) { it.isA(E.BLOCK) } != null
        }

    override fun getName(): String {
        return text
    }

    override fun getNameIdentifier(): PsiElement {
        return PsiTreeUtil.getDeepestFirst(this)
    }

    override fun getReference(): PsiReference? {
        return takeIf { declaration.isA(E.RECORD_FIELD) }
            ?.let(::DartFieldReference)
            ?: LiteOverrideReference(this, DartInheritance).takeIf { DartInheritance.overridden(this).isNotEmpty() }
    }

    override fun getTextOffset(): Int {
        return textRange.startOffset
    }

    /** A variable of a body is used in that body only; a parameter is named by its callers (`f(x: 1)`). */
    override fun getUseScope(): SearchScope {
        val body = PsiTreeUtil
            .findFirstParent(this) { it.isA(E.FUNCTION_BODY) }
            ?.takeIf { isLocal }
        return localUseScope(body) ?: super.getUseScope()
    }

    override fun setName(name: String): PsiElement {
        return apply { nameIdentifier.renameLeaf(name) }
    }
}

/** A name that is used: `x`, the `b` of `a.b`, a named argument, a name of `show` / `hide`. */
class DartRef(
    node: ASTNode,
) : DartElement(
    node,
) {
    /** `a.b` is a reference around two: only the innermost ones carry a name. */
    val isName: Boolean
        get() {
            return children.none { it is DartRef || it is DartName }
        }

    /** The qualified name that holds this one and no other holds: `a.b.c` for `a`, `b` and `c`. */
    val outermost: PsiElement
        get() {
            return generateSequence<PsiElement>(
                this,
            ) { it.parent.takeIf { p -> p.isA(E.REFERENCE_EXPRESSION) } }.last()
        }

    val referencedName: String
        get() {
            return text
        }

    override fun getReference(): PsiReference? {
        return takeIf { isName }?.let(::DartReference)
    }
}

class DartReference(
    element: DartRef,
) : LiteReference<DartRef>(
    element,
    { PsiTreeUtil.getDeepestFirst(element) },
) {
    private companion object {
        val MESSAGE = Key.create<Boolean>("lite.dart.message")
    }

    /**
     * `A()` leads to the constructor and is a use of the class all the same. A use of a message is noted when it is
     * found: a rename then moves the key it is resolved by.
     */
    override fun isReferenceTo(element: PsiElement): Boolean {
        val found = super.isReferenceTo(element) || element in DartResolver.resolve(this.element)
        if (found && DartLocalizations.isEntry(element)) this.element.putUserData(MESSAGE, true)
        return found
    }

    override fun resolveTargets(): List<PsiElement> {
        val found = DartResolver.resolve(element)
        return DartResolver.constructed(element, found)
    }

    /** A message is read through its getter, whose name may differ from the key. */
    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String {
        val message = element.getUserData(MESSAGE) == true || resolveTargets().any(DartLocalizations::isEntry)
        element.putUserData(MESSAGE, null)
        return if (message) DartLocalizations.getter(newName) else newName
    }
}

/** The string of `import`, `export`, `part` and `part of`: the file it names. */
class DartUriLiteral(
    node: ASTNode,
) : DartElement(
    node,
) {
    val uri: DartUri
        get() {
            return DartUri(text.trim('\'', '"'))
        }

    override fun getReference(): PsiReference? {
        return takeIf { textLength > 2 }?.let(::DartUriReference)
    }
}

class DartUriReference(
    element: DartUriLiteral,
) : PsiPolyVariantReferenceBase<DartUriLiteral>(
    element,
    TextRange(1, element.textLength - 1),
    true,
) {
    /** A renamed file keeps its folder: only the last segment of the URI changes. */
    override fun handleElementRename(newElementName: String): PsiElement {
        val leaf = PsiTreeUtil
            .collectElements(element) { it.isA(T.STRING_TEXT) }
            .singleOrNull()
            ?: return element
        leaf.renamePath(newElementName)
        return element
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val file = DartLibraries.resolveUri(element.containingFile, element.uri)
        val files = listOfNotNull(file)
        return PsiElementResolveResult.createResults(files)
    }
}

object DartPsi {
    private val NAMES = setOf(E.COMPONENT_NAME, E.LABEL)
    private val REFERENCES = setOf(
        E.REFERENCE_EXPRESSION,
        E.ARGUMENT_NAME,
        E.SHOWN_NAME,
    )

    fun create(node: ASTNode): PsiElement {
        return when {
            node.elementType in NAMES -> DartName(node)
            node.elementType in REFERENCES -> DartRef(node)
            node.elementType == E.URI_ELEMENT -> DartUriLiteral(node)
            else -> DartElement(node)
        }
    }
}

internal val PsiElement.elementType: IElementType?
    get() {
        return node?.elementType
    }

internal fun PsiElement.child(type: IElementType): PsiElement? {
    return node
        ?.findChildByType(type)
        ?.psi
}

internal fun PsiElement.childrenOf(type: IElementType): List<PsiElement> {
    return node
        ?.getChildren(TokenSet.create(type))
        .orEmpty()
        .map { it.psi }
}

package me.kevinlot.lite.dart

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.core.localUseScope
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.dart.upstream.DartTokenTypes as T

open class DartElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    val type: IElementType
        get() = node.elementType
}

/** The label of a record literal is the field of the record type the literal is given to, when one is written. */
class DartFieldReference(
    element: DartName,
) : PsiReferenceBase<DartName>(
    element,
    TextRange(0, element.textLength),
    true,
) {
    override fun handleElementRename(newElementName: String): PsiElement = element.setName(newElementName)

    override fun resolve(): PsiElement? {
        return DartTypes
            .expected(element.declaration.parent?.parent)
            ?.let { DartPatterns.recordField(it, element.text) }
            ?.takeIf { it != element }
    }
}

/**
 * A declared name: a `componentName`, the variable a pattern binds (`final (a, b) = …`, `case int n`), the name of an extension, or the
 * label of a record field (`({int n})`, `(n: 1)`).
 */
class DartName(
    node: ASTNode,
) : DartElement(
    node,
), PsiNameIdentifierOwner {
    private companion object {
        val LOCALS = setOf(
            T.VAR_ACCESS_DECLARATION,
            T.VAR_DECLARATION_LIST_PART,
            T.VARIABLE_PATTERN,
            T.CONSTANT_PATTERN,
            T.CATCH_PART,
            T.FOR_IN_PART,
        )
    }

    /** What the name is the name of: the declaration around a `componentName`, the pattern around a bound variable. */
    val declaration: PsiElement
        get() = parent

    /** The name of an extension or the label of a record field: no variable, whatever pattern or type it is written in. */
    val isLabel: Boolean
        get() = isA(T.ID)

    val isLocal: Boolean
        get() = declaration.elementType in LOCALS && PsiTreeUtil.findFirstParent(this) { it.isA(T.STATEMENTS) } != null

    override fun getName(): String = text

    override fun getNameIdentifier(): PsiElement = PsiTreeUtil.getDeepestFirst(this)

    override fun getReference(): PsiReference? {
        return takeIf { declaration.isA(T.RECORD_FIELD) }
            ?.let(::DartFieldReference)
            ?: DartOverrideReference(this).takeIf { it.resolveTargets().isNotEmpty() }
    }

    override fun getTextOffset(): Int = textRange.startOffset

    /** A variable of a body is used in that body only; a parameter is named by its callers (`f(x: 1)`). */
    override fun getUseScope(): SearchScope {
        val body = PsiTreeUtil
            .findFirstParent(this) { it.isA(T.FUNCTION_BODY) || it.isA(T.FUNCTION_EXPRESSION_BODY) }
            ?.takeIf { isLocal }
        return localUseScope(body) ?: super.getUseScope()
    }

    override fun setName(name: String): PsiElement = apply { renameLeaf(nameIdentifier, name) }
}

/** A name that is used: `x`, the `b` of `a.b`, a named argument, a name of `show` / `hide`. */
class DartRef(
    node: ASTNode,
) : DartElement(
    node,
) {
    /** `a.b` is a reference around two: only the innermost ones carry a name. */
    val isName: Boolean
        get() = children.none { it is DartRef || it is DartName }

    /** The qualified name that holds this one and no other holds: `a.b.c` for `a`, `b` and `c`. */
    val outermost: PsiElement
        get() = generateSequence<PsiElement>(this) { it.parent.takeIf { p -> p.isA(T.REFERENCE_EXPRESSION) } }.last()

    val referencedName: String
        get() = text

    override fun getReference(): PsiReference? = takeIf { isName }?.let(::DartReference)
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
     * `A()` leads to the constructor and is a use of the class all the same. A use of a message is noted when it is found: a rename then
     * moves the key it is resolved by.
     */
    override fun isReferenceTo(element: PsiElement): Boolean {
        val found = super.isReferenceTo(element) || element in DartResolver.resolve(this.element)
        if (found && DartLocalizations.isEntry(element)) this.element.putUserData(MESSAGE, true)
        return found
    }

    /** A message is read through its getter, whose name may differ from the key. */
    override fun renameIdentifier(
        nameToken: PsiElement,
        newName: String,
    ): PsiElement? {
        val message = element.getUserData(MESSAGE) == true || resolveTargets().any(DartLocalizations::isEntry)
        element.putUserData(MESSAGE, null)
        val written = if (message) DartLocalizations.getter(newName) else newName
        return DartPsi.identifier(element, written)
    }

    override fun resolveTargets(): List<PsiElement> {
        val found = DartResolver.resolve(element)
        return DartResolver.constructed(element, found)
    }
}

/** The string of `import`, `export`, `part` and `part of`: the file it names. */
class DartUriLiteral(
    node: ASTNode,
) : DartElement(
    node,
) {
    val uri: DartUri
        get() = DartUri(text.trim('\'', '"'))

    override fun getReference(): PsiReference? = takeIf { textLength > 2 }?.let(::DartUriReference)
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
        val folder = element
            .uri
            .value
            .substringBeforeLast('/', "")
        val uri = if (folder.isEmpty()) newElementName else "$folder/$newElementName"
        val leaf = PsiTreeUtil
            .collectElements(element) { it.isA(T.REGULAR_STRING_PART) }
            .singleOrNull()
            ?: return element
        renameLeaf(leaf, uri)
        return element
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val file = DartLibraries.resolveUri(element.containingFile, element.uri)
        val files = listOfNotNull(file)
        return PsiElementResolveResult.createResults(files)
    }
}

object DartPsi {
    private val LABELLED = setOf(T.EXTENSION_DECLARATION, T.RECORD_FIELD, T.RECORD_TYPE_NAMED_FIELD)
    private val REFERENCES = setOf(T.REFERENCE_EXPRESSION, T.PARAMETER_NAME_REFERENCE_EXPRESSION, T.LIBRARY_COMPONENT_REFERENCE_EXPRESSION)

    fun create(node: ASTNode): PsiElement {
        return when {
            node.elementType == T.COMPONENT_NAME || binds(node) || labels(node) -> DartName(node)
            node.elementType in REFERENCES -> DartRef(node)
            node.elementType == T.URI_ELEMENT -> DartUriLiteral(node)
            else -> DartElement(node)
        }
    }

    fun identifier(
        context: PsiElement,
        name: String,
    ): PsiElement? {
        val file = PsiFileFactory
            .getInstance(context.project)
            .createFileFromText("a.dart", DartLanguage, "var $name;")
        return PsiTreeUtil
            .findChildOfType(file, DartName::class.java)
            ?.nameIdentifier
    }

    /** A reference a pattern declares: the variable of `var x` / `int x`, and the names of a destructuring declaration. */
    private fun binds(node: ASTNode): Boolean {
        if (node.elementType != T.REFERENCE_EXPRESSION) return false
        val parent = node.treeParent?.elementType
        if (parent == T.VARIABLE_PATTERN) return true
        if (parent != T.CONSTANT_PATTERN) return false
        return generateSequence(node.treeParent) { it.treeParent }
            .takeWhile { it.elementType != T.STATEMENTS }
            .any { it.elementType == T.PATTERN_VARIABLE_DECLARATION || it.elementType == T.FOR_IN_PART }
    }

    private fun labels(node: ASTNode): Boolean = node.elementType == T.ID && node.treeParent?.elementType in LABELLED
}

internal val PsiElement.elementType: IElementType?
    get() = node?.elementType

internal fun PsiElement.child(type: IElementType): PsiElement? = node?.findChildByType(type)?.psi

internal fun PsiElement.childrenOf(type: IElementType): List<PsiElement> = node?.getChildren(TokenSet.create(type)).orEmpty().map { it.psi }

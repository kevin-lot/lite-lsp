package me.kevinlot.lite.lua

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.PsiReference
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import me.kevinlot.lite.core.incorrectOperation
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.lua.LuaElementTypes as E
import me.kevinlot.lite.lua.LuaTokens as T

private val GLOBAL_TABLES = setOf("_G", "_ENV")

/** A field of a table by name, `a.b` or `a["b"]`: a read, or (assigned, `function a.b()`) a definition. */
sealed interface LuaFieldAccess : PsiNameIdentifierOwner {
    val base: PsiElement?
    val fieldName: String?
    val isDefinitionSite: Boolean
}

/** `_G.name` / `_ENV.name`: the global `name`. */
val LuaFieldAccess.isGlobalAccess: Boolean
    get() = (base as? LuaNameRef)?.let { it.name in GLOBAL_TABLES && LuaResolve.local(it, it.name) == null } == true

val LuaFieldAccess.isGlobalDefinition: Boolean
    get() = isDefinitionSite && fieldName != null && isGlobalAccess

abstract class LuaReference<T : PsiElement>(
    element: T,
    range: TextRange,
) : PsiPolyVariantReferenceBase<T>(
    element,
    range,
) {
    private companion object {
        val RESOLVER = ResolveCache.PolyVariantResolver<LuaReference<*>> { ref, _ ->
            ref
                .targets()
                .distinct()
                .map { PsiElementResolveResult(it) }
                .toTypedArray()
        }
    }

    abstract fun targets(): List<PsiElement>

    override fun getVariants(): Array<Any> = emptyArray()

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return ResolveCache
            .getInstance(element.project)
            .resolveWithCaching(this, RESOLVER, true, incompleteCode)
    }
}

open class LuaElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    val type
        get() = node.elementType
}

class LuaBlock(
    node: ASTNode,
) : LuaElement(
    node,
)

/** `a[b]`; with a string key that reads as a name, `a["b"]`, it is the field `a.b`. */
class LuaBracketIndex(
    node: ASTNode,
) : LuaElement(
    node,
), LuaFieldAccess {
    override val base: PsiElement?
        get() = firstChild

    override val fieldName: String?
        get() = key?.identifier

    override val isDefinitionSite: Boolean
        get() = parent.isA(E.TARGET_LIST)

    private val key: LuaLiteral?
        get() = (children.getOrNull(1) as? LuaLiteral)?.takeIf { it.identifier != null }

    override fun getName(): String? = fieldName

    override fun getNameIdentifier(): PsiElement? = key?.takeIf { isDefinitionSite }

    override fun getReference(): PsiReference? {
        val literal = key ?: return null
        val range = literal
            .contentRange
            .shiftRight(literal.startOffsetInParent)
        return LuaFieldReference(this, range)
    }

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    override fun getUseScope(): SearchScope = GlobalSearchScope.projectScope(project)

    override fun setName(name: String): PsiElement {
        key?.setStringValue(name) ?: incorrectOperation("No name")
        return this
    }
}

/** A call: `f(x)`, `o:m{…}`, `require "a.b"`. */
class LuaCall(
    node: ASTNode,
) : LuaElement(
    node,
) {
    /** `(a, b)`, or the table or string of `f{…}` / `f"…"`. */
    val argList: PsiElement?
        get() = children.firstOrNull { it.isA(E.ARGUMENTS) }

    val args: List<PsiElement>
        get() = argList?.children?.filter { it is LuaElement }.orEmpty()

    val callee: PsiElement?
        get() = firstChild
}

class LuaFieldReference(
    element: LuaFieldAccess,
    range: TextRange,
) : LuaReference<LuaFieldAccess>(
    element,
    range,
) {
    override fun handleElementRename(newElementName: String): PsiElement = element.setName(newElementName)

    override fun targets() = LuaResolve.resolveField(element).filter { it != element }
}

class LuaFuncBody(
    node: ASTNode,
) : LuaElement(
    node,
) {
    val block: LuaBlock?
        get() = findChildByClass(LuaBlock::class.java)

    val params: List<LuaNameDecl>
        get() = children.filterIsInstance<LuaNameDecl>()
}

/** `a.b` / `a:b`, and the name of `function a.b()` / `function a:b()`. */
class LuaIndexExpr(
    node: ASTNode,
) : LuaElement(
    node,
), LuaFieldAccess {
    override val base: PsiElement?
        get() = firstChild

    val field: PsiElement?
        get() = node.getChildren(null).lastOrNull { it.elementType == T.ID }?.psi?.takeIf { it != firstChild }

    override val fieldName: String?
        get() = this.field?.text

    override val isDefinitionSite: Boolean
        get() = isFunctionName || parent.isA(E.TARGET_LIST)

    /** The name of `function a.b()`. */
    val isFunctionName: Boolean
        get() = type == E.METHOD_NAME

    val isMethod: Boolean
        get() = node.findChildByType(T.COLON) != null

    override fun getName(): String? = fieldName

    override fun getNameIdentifier(): PsiElement? = field?.takeIf { isDefinitionSite }

    override fun getReference(): PsiReference? = field?.let { LuaFieldReference(this, it.textRangeInParent) }

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    override fun getUseScope(): SearchScope = GlobalSearchScope.projectScope(project)

    override fun setName(name: String): PsiElement {
        renameLeaf(field, name)
        return this
    }
}

/** A string, number, `nil`, `true`, `false` or `...`; the argument of `require` refers to its module file. */
class LuaLiteral(
    node: ASTNode,
) : LuaElement(
    node,
) {
    private companion object {
        val IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*")
    }

    /** What lies between the delimiters. */
    val contentRange: TextRange
        get() {
            val end = (textLength - quoteLength).coerceAtLeast(quoteLength)
            return TextRange(quoteLength, end)
        }

    /** The value when it reads as a name: `t["name"]` is `t.name`. */
    val identifier: String?
        get() = stringValue?.takeIf(IDENTIFIER::matches)

    /** Length of the opening delimiter: 1 for a quote, `level + 2` for `[==[`. */
    val quoteLength: Int
        get() {
            if (!text.startsWith("[")) return 1
            return text.indexOf('[', 1) + 1
        }

    val stringValue: String?
        get() {
            if (node.firstChildNode?.elementType != T.STRING) return null
            val t = text
            return when {
                t.startsWith("[") -> {
                    t
                        .substringAfter('[')
                        .dropWhile { it == '=' }
                        .removePrefix("[")
                        .let { s ->
                            val closing = s.lastIndexOf(']')
                            val end = s
                                .lastIndexOf(']', closing - 1)
                                .coerceAtLeast(0)
                            s.substring(0, end)
                        }
                        .removePrefix("\n")
                }
                t.length >= 2 && t.last() == t.first() -> t.substring(1, t.length - 1)
                else -> t.drop(1)
            }
        }

    override fun getReferences(): Array<PsiReference> = LuaRequire.referenceOf(this)?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY

    fun setStringValue(value: String) {
        val open = text.take(quoteLength)
        val close = open.replace('[', ']')
        renameLeaf(firstChild, open + value + close)
    }
}

/** A local (`local x`, `local function f`), a parameter, a loop variable or a label: visible in its scope only. */
class LuaNameDecl(
    node: ASTNode,
) : LuaElement(
    node,
), PsiNameIdentifierOwner {
    val isLabel
        get() = type == E.LABEL_STATEMENT

    val isLocalFunction
        get() = type == E.LOCAL_FUNCTION

    val isParameter
        get() = type == E.PARAMETER && parent.isA(E.FUNCTION_BODY)

    override fun getName(): String = nameIdentifier?.text.orEmpty()

    override fun getNameIdentifier(): PsiElement? = node.findChildByType(T.ID)?.psi

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    override fun getUseScope(): SearchScope {
        val container = when {
            isLabel -> LuaResolve.functionOf(this) ?: containingFile
            type == E.LOCAL_NAME -> parent?.parent?.parent // NAME_LIST, LOCAL_STATEMENT, then its block
            else -> parent // the function body, the loop, the block of `local function`
        }
        return container?.let { LocalSearchScope(it) } ?: super.getUseScope()
    }

    override fun setName(name: String): PsiElement {
        renameLeaf(nameIdentifier, name)
        return this
    }
}

/**
 * A name used: a local, else a global; `goto name`: a label. Global definitions (`x = …`, `function x()`) are named elements, so that Find
 * Usages and rename start from them.
 */
class LuaNameRef(
    node: ASTNode,
) : LuaElement(
    node,
), PsiNameIdentifierOwner {
    val isDefinitionSite: Boolean
        get() = isFunctionName || (type == E.NAME_EXPRESSION && parent.isA(E.TARGET_LIST))

    val isFunctionName: Boolean
        get() = type == E.FUNCTION

    val isGlobalDefinition: Boolean
        get() = isDefinitionSite && LuaResolve.local(this, name) == null

    val isGoto: Boolean
        get() = type == E.GOTO_STATEMENT

    /** The name token: the whole node for `x`, the name after `function` or `goto`. */
    val nameToken: PsiElement?
        get() = node.findChildByType(T.ID)?.psi

    override fun getName(): String = nameToken?.text.orEmpty()

    override fun getNameIdentifier(): PsiElement? = nameToken?.takeIf { isGlobalDefinition }

    override fun getReference(): PsiReference? = nameToken?.let { LuaNameReference(this, it.textRangeInParent) }

    override fun getTextOffset(): Int = nameToken?.textOffset ?: super.getTextOffset()

    override fun getUseScope(): SearchScope = GlobalSearchScope.projectScope(project)

    override fun setName(name: String): PsiElement {
        renameLeaf(nameToken, name)
        return this
    }
}

class LuaNameReference(
    element: LuaNameRef,
    range: TextRange,
) : LuaReference<LuaNameRef>(
    element,
    range,
) {
    override fun handleElementRename(newElementName: String): PsiElement = element.setName(newElementName)

    /** A definition is no use of itself (Ctrl+Click on it lists its usages). */
    override fun targets() = LuaResolve.resolveName(element).filter { it != element }
}

/** `require("a.b")`, `dofile("x.lua")` → the file; a rename of the file changes the module name. */
class LuaRequireReference(
    element: LuaLiteral,
    private val module: String,
    private val dotted: Boolean,
) : LuaReference<LuaLiteral>(
    element,
    element.contentRange,
) {
    override fun handleElementRename(newElementName: String): PsiElement {
        val replaced = when {
            !dotted -> sibling('/', newElementName)
            isInitFile() -> module // the folder names the module
            else -> {
                val fileModule = newElementName.removeSuffix(".lua")
                sibling('.', fileModule)
            }
        }
        element.setStringValue(replaced)
        return element
    }

    override fun targets(): List<PsiElement> {
        val file = LuaRequire.target(element.containingFile, module, dotted)
        return listOfNotNull(file)
    }

    private fun isInitFile(): Boolean = (multiResolve(false).firstOrNull()?.element as? PsiFileSystemItem)?.name == "init.lua"

    private fun sibling(
        separator: Char,
        name: String,
    ): String {
        val parent = module.substringBeforeLast(separator, "")
        if (parent.isEmpty()) return name
        return "$parent$separator$name"
    }
}

class LuaTable(
    node: ASTNode,
) : LuaElement(
    node,
)

/** `{ name = value }` / `{ ["name"] = value }`: a field definition. */
class LuaTableField(
    node: ASTNode,
) : LuaElement(
    node,
), PsiNameIdentifierOwner {
    val value: PsiElement?
        get() {
            if (id != null || head?.elementType == T.LBRACK) return children.lastOrNull { it is LuaElement }
            return children.firstOrNull { it is LuaElement }
        }

    private val head: ASTNode?
        get() = node.firstChildNode

    private val id: PsiElement?
        get() = head?.takeIf { it.elementType == T.ID && node.findChildByType(T.ASSIGN) != null }?.psi

    private val stringKey: LuaLiteral?
        get() = (children.firstOrNull() as? LuaLiteral)?.takeIf { head?.elementType == T.LBRACK && it.identifier != null }

    override fun getName(): String? = id?.text ?: stringKey?.identifier

    override fun getNameIdentifier(): PsiElement? = id ?: stringKey

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    override fun getUseScope(): SearchScope = GlobalSearchScope.projectScope(project)

    override fun setName(name: String): PsiElement {
        stringKey?.setStringValue(name) ?: renameLeaf(id, name)
        return this
    }
}

/**
 * The Lua tree: the nodes are generic ([LuaElement]); declarations and references, and the nodes resolution reads (blocks, function bodies,
 * calls, tables, literals), get a class, chosen from the element type by [create].
 */
object LuaPsi {
    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            E.BLOCK -> LuaBlock(node)
            E.FUNCTION_BODY -> LuaFuncBody(node)
            E.CALL_EXPRESSION -> LuaCall(node)
            E.TABLE -> LuaTable(node)
            E.TABLE_FIELD -> LuaTableField(node)
            E.LITERAL -> LuaLiteral(node)
            E.LABEL_STATEMENT,
            E.LOCAL_FUNCTION,
            E.LOCAL_NAME,
            E.PARAMETER -> LuaNameDecl(node)
            E.FUNCTION,
            E.GOTO_STATEMENT,
            E.NAME_EXPRESSION -> LuaNameRef(node)
            // `a.b` and `a[b]` are both an INDEX_EXPRESSION
            E.INDEX_EXPRESSION -> if (node.findChildByType(T.LBRACK) != null) LuaBracketIndex(node) else LuaIndexExpr(node)
            E.METHOD_NAME -> LuaIndexExpr(node)
            else -> LuaElement(node)
        }
    }
}

/** Name tokens are renamed in place. */
internal fun renameLeaf(
    id: PsiElement?,
    name: String,
) {
    (id?.node as? LeafElement)?.replaceWithText(name) ?: incorrectOperation("No name")
}

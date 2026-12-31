package me.kevinlot.lite.lua

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiReference
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.incorrectOperation
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.core.renamePath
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
    get() {
        return (base as? LuaNameRef)?.let { it.name in GLOBAL_TABLES && LuaResolve.local(it, it.name) == null } == true
    }

val LuaFieldAccess.isGlobalDefinition: Boolean
    get() {
        return isDefinitionSite && fieldName != null && isGlobalAccess
    }

abstract class LuaReference<T : PsiElement>(
    element: T,
    private val range: TextRange,
) : LiteReference<T>(
    element,
    { element },
) {
    override fun getRangeInElement(): TextRange {
        return range
    }
}

open class LuaElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    val type: IElementType
        get() {
            return node.elementType
        }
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
        get() {
            return firstChild
        }

    override val fieldName: String?
        get() {
            return key?.identifier
        }

    override val isDefinitionSite: Boolean
        get() {
            return parent.isA(E.TARGET_LIST)
        }

    private val key: LuaLiteral?
        get() {
            return (children.getOrNull(1) as? LuaLiteral)?.takeIf { it.identifier != null }
        }

    override fun getName(): String? {
        return fieldName
    }

    override fun getNameIdentifier(): PsiElement? {
        return key?.takeIf { isDefinitionSite }
    }

    override fun getReference(): PsiReference? {
        val literal = key ?: return null
        val range = literal
            .contentRange
            .shiftRight(literal.startOffsetInParent)
        return LuaFieldReference(this, range)
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    override fun getUseScope(): SearchScope {
        return GlobalSearchScope.projectScope(project)
    }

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
        get() {
            return children.firstOrNull { it.isA(E.ARGUMENTS) }
        }

    val args: List<PsiElement>
        get() {
            return argList
                ?.children
                ?.filter { it is LuaElement }
                .orEmpty()
        }

    val callee: PsiElement?
        get() {
            return firstChild
        }
}

class LuaFieldReference(
    element: LuaFieldAccess,
    range: TextRange,
) : LuaReference<LuaFieldAccess>(
    element,
    range,
) {
    override fun handleElementRename(newElementName: String): PsiElement {
        return element.setName(newElementName)
    }

    override fun resolveTargets(): List<PsiElement> {
        return LuaResolve
            .resolveField(element)
            .filter { it != element }
    }
}

class LuaFuncBody(
    node: ASTNode,
) : LuaElement(
    node,
) {
    val block: LuaBlock?
        get() {
            return findChildByClass(LuaBlock::class.java)
        }

    val params: List<LuaNameDecl>
        get() {
            return children.filterIsInstance<LuaNameDecl>()
        }
}

/** `a.b` / `a:b`, and the name of `function a.b()` / `function a:b()`. */
class LuaIndexExpr(
    node: ASTNode,
) : LuaElement(
    node,
), LuaFieldAccess {
    override val base: PsiElement?
        get() {
            return firstChild
        }

    val field: PsiElement?
        get() {
            return node
                .getChildren(null)
                .lastOrNull { it.elementType == T.ID }
                ?.psi
                ?.takeIf { it != firstChild }
        }

    override val fieldName: String?
        get() {
            return this.field?.text
        }

    override val isDefinitionSite: Boolean
        get() {
            return isFunctionName || parent.isA(E.TARGET_LIST)
        }

    /** The name of `function a.b()`. */
    val isFunctionName: Boolean
        get() {
            return type == E.METHOD_NAME
        }

    val isMethod: Boolean
        get() {
            return node.findChildByType(T.COLON) != null
        }

    override fun getName(): String? {
        return fieldName
    }

    override fun getNameIdentifier(): PsiElement? {
        return field?.takeIf { isDefinitionSite }
    }

    override fun getReference(): PsiReference? {
        return field?.let { LuaFieldReference(this, it.textRangeInParent) }
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    override fun getUseScope(): SearchScope {
        return GlobalSearchScope.projectScope(project)
    }

    override fun setName(name: String): PsiElement {
        field.renameLeaf(name)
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
        get() {
            return stringValue?.takeIf(IDENTIFIER::matches)
        }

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

    override fun getReferences(): Array<PsiReference> {
        return LuaRequire
            .referenceOf(this)
            ?.let { arrayOf(it) }
            ?: PsiReference.EMPTY_ARRAY
    }

    fun setStringValue(value: String) {
        val open = text.take(quoteLength)
        val close = open.replace('[', ']')
        firstChild.renameLeaf(open + value + close)
    }
}

/** A local (`local x`, `local function f`), a parameter, a loop variable or a label: visible in its scope only. */
class LuaNameDecl(
    node: ASTNode,
) : LuaElement(
    node,
), PsiNameIdentifierOwner {
    val isLabel: Boolean
        get() {
            return type == E.LABEL_STATEMENT
        }

    val isLocalFunction: Boolean
        get() {
            return type == E.LOCAL_FUNCTION
        }

    val isParameter: Boolean
        get() {
            return type == E.PARAMETER && parent.isA(E.FUNCTION_BODY)
        }

    override fun getName(): String {
        return nameIdentifier
            ?.text
            .orEmpty()
    }

    override fun getNameIdentifier(): PsiElement? {
        return node
            .findChildByType(T.ID)
            ?.psi
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    override fun getUseScope(): SearchScope {
        val container = when {
            isLabel -> LuaResolve.functionOf(this) ?: containingFile
            type == E.LOCAL_NAME -> parent?.parent?.parent // NAME_LIST, LOCAL_STATEMENT, then its block
            else -> parent // the function body, the loop, the block of `local function`
        }
        return container?.let { LocalSearchScope(it) } ?: super.getUseScope()
    }

    override fun setName(name: String): PsiElement {
        nameIdentifier.renameLeaf(name)
        return this
    }
}

/**
 * A name used: a local, else a global; `goto name`: a label. Global definitions (`x = …`, `function x()`) are named
 * elements, so that Find Usages and rename start from them.
 */
class LuaNameRef(
    node: ASTNode,
) : LuaElement(
    node,
), PsiNameIdentifierOwner {
    val isDefinitionSite: Boolean
        get() {
            return isFunctionName || (type == E.NAME_EXPRESSION && parent.isA(E.TARGET_LIST))
        }

    val isFunctionName: Boolean
        get() {
            return type == E.FUNCTION
        }

    val isGlobalDefinition: Boolean
        get() {
            return isDefinitionSite && LuaResolve.local(this, name) == null
        }

    val isGoto: Boolean
        get() {
            return type == E.GOTO_STATEMENT
        }

    /** The name token: the whole node for `x`, the name after `function` or `goto`. */
    val nameToken: PsiElement?
        get() {
            return node
                .findChildByType(T.ID)
                ?.psi
        }

    override fun getName(): String {
        return nameToken
            ?.text
            .orEmpty()
    }

    override fun getNameIdentifier(): PsiElement? {
        return nameToken?.takeIf { isGlobalDefinition }
    }

    override fun getReference(): PsiReference? {
        return nameToken?.let { LuaNameReference(this, it.textRangeInParent) }
    }

    override fun getTextOffset(): Int {
        return nameToken?.textOffset ?: super.getTextOffset()
    }

    override fun getUseScope(): SearchScope {
        return GlobalSearchScope.projectScope(project)
    }

    override fun setName(name: String): PsiElement {
        nameToken.renameLeaf(name)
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
    override fun handleElementRename(newElementName: String): PsiElement {
        return element.setName(newElementName)
    }

    /** A definition is no use of itself (Ctrl+Click on it lists its usages). */
    override fun resolveTargets(): List<PsiElement> {
        return LuaResolve
            .resolveName(element)
            .filter { it != element }
    }
}

/** `require("a.b")`, `dofile("x.lua")` → the file; a rename of the file changes the module name. */
class LuaRequireReference(
    element: LuaLiteral,
    private val required: LuaRequired,
) : LuaReference<LuaLiteral>(
    element,
    element.contentRange,
) {
    override fun handleElementRename(newElementName: String): PsiElement {
        when (required) {
            is LuaRequired.File -> element.firstChild.renamePath(newElementName, element.contentRange)
            // the folder of an `init.lua` names the module
            is LuaRequired.Module -> if (!isInitFile()) {
                element.setStringValue(required.name.renamed(newElementName).value)
            }
        }
        return element
    }

    override fun resolveTargets(): List<PsiElement> {
        val file = LuaRequire.target(element.containingFile, required)
        return listOfNotNull(file)
    }

    private fun isInitFile(): Boolean {
        return (multiResolve(false).firstOrNull()?.element as? PsiFileSystemItem)?.name == "init.lua"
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
        get() {
            return node.firstChildNode
        }

    private val id: PsiElement?
        get() {
            return head
                ?.takeIf { it.elementType == T.ID && node.findChildByType(T.ASSIGN) != null }
                ?.psi
        }

    private val stringKey: LuaLiteral?
        get() {
            return (children.firstOrNull() as? LuaLiteral)?.takeIf {
                head?.elementType == T.LBRACK && it.identifier != null
            }
        }

    override fun getName(): String? {
        return id?.text ?: stringKey?.identifier
    }

    override fun getNameIdentifier(): PsiElement? {
        return id ?: stringKey
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    override fun getUseScope(): SearchScope {
        return GlobalSearchScope.projectScope(project)
    }

    override fun setName(name: String): PsiElement {
        stringKey?.setStringValue(name) ?: id.renameLeaf(name)
        return this
    }
}

/**
 * The Lua tree: the nodes are generic ([LuaElement]); declarations and references, and the nodes resolution reads
 * (blocks, function bodies, calls, tables, literals), get a class, chosen from the element type by [create].
 */
object LuaPsi {
    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            E.BLOCK -> LuaBlock(node)
            E.CALL_EXPRESSION -> LuaCall(node)
            E.FUNCTION,
            E.GOTO_STATEMENT,
            E.NAME_EXPRESSION -> LuaNameRef(node)
            E.FUNCTION_BODY -> LuaFuncBody(node)
            // `a.b` and `a[b]` are both an INDEX_EXPRESSION
            E.INDEX_EXPRESSION -> if (node.findChildByType(T.LBRACK) != null) {
                LuaBracketIndex(node)
            } else {
                LuaIndexExpr(node)
            }
            E.LABEL_STATEMENT,
            E.LOCAL_FUNCTION,
            E.LOCAL_NAME,
            E.PARAMETER -> LuaNameDecl(node)
            E.LITERAL -> LuaLiteral(node)
            E.METHOD_NAME -> LuaIndexExpr(node)
            E.TABLE -> LuaTable(node)
            E.TABLE_FIELD -> LuaTableField(node)
            else -> LuaElement(node)
        }
    }
}

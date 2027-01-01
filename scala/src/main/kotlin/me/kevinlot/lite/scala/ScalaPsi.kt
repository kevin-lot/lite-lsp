package me.kevinlot.lite.scala

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiReference
import com.intellij.psi.ResolveResult
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.LiteResolveCache
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.core.localUseScope
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.scala.ScalaElementTypes as E
import me.kevinlot.lite.scala.ScalaTokens as T

private val MEMBER_NAMES = TokenSet.create(
    T.IDENT,
    T.OP,
    T.kw("super"),
    T.kw("this"),
    T.kw("type"),
)

private val PATTERN_PARTS = TokenSet.create(E.INFIX, E.PATTERN)

private val MEMBER_OWNERS = TokenSet.create(E.PACKAGE, E.TEMPLATE_BODY)

private val FUNCTION_OWNERS = TokenSet.create(
    E.ENUM_CASE,
    E.EXTENSION,
    E.FUNCTION,
    E.GIVEN,
)

/** A declaration: its name is the first name token directly under it. */
abstract class ScalaNamed(
    node: ASTNode,
) : ScalaElement(
    node,
), PsiNameIdentifierOwner {
    private val overrideReference = ScalaOverrideReference(this)

    /** The class, trait or object whose body declares this. */
    val containingClass: ScalaClass?
        get() {
            return PsiTreeUtil.getParentOfType(this, ScalaClass::class.java)
        }

    open val isPrivate: Boolean
        get() {
            return modifierList?.hasToken(T.kw("private")) == true
        }

    /** The statement list this is declared in. */
    protected open val container: PsiElement?
        get() {
            return parent
        }

    protected open val modifierList: PsiElement?
        get() {
            return children.firstOrNull { it.isA(E.MODIFIERS) }
        }

    override fun getName(): String? {
        return nameIdentifier
            ?.text
            ?.let(::unquoted)
    }

    override fun getNameIdentifier(): PsiElement? {
        return node
            .findChildByType(T.NAMES)
            ?.psi
    }

    override fun getReference(): PsiReference? {
        return overrideReference.takeIf { ScalaInheritance.mayOverride(this) && it.multiResolve(false).isNotEmpty() }
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    /** Private members are searched in their file (a companion sees them), locals in their block. */
    override fun getUseScope(): SearchScope {
        if (!container.declaresMembers()) return localUseScope(container) ?: super.getUseScope()
        val file = containingFile.takeIf { isPrivate }
        return localUseScope(file) ?: super.getUseScope()
    }

    override fun setName(name: String): PsiElement {
        nameIdentifier.renameLeaf(name)
        return this
    }
}

abstract class ScalaReference<P : PsiElement>(
    element: P,
    private val nameElement: () -> PsiElement?,
) : LiteReference<P>(
    element,
    nameElement,
) {
    companion object {
        /** Scala names depend on each other in cycles (a parent found through an import found through that parent). */
        fun resolve(reference: LiteReference<*>): Array<ResolveResult> {
            return LiteResolveCache.resolve(
                reference.element.project,
                reference,
            ) {
                reference
                    .resolveTargets()
                    .distinct()
                    .map<PsiElement, ResolveResult>(::PsiElementResolveResult)
                    .toTypedArray()
            }
        }
    }

    /** `Foo(x)` runs `Foo.apply`: the text names the object and its companion class, not the method. */
    override fun isReferenceTo(element: PsiElement): Boolean {
        val written = nameElement()
            ?.text
            ?.let(::unquoted)
        val implicit = multiResolve(false)
            .mapNotNull { it.element as? ScalaFunction }
            .filter { it.name != written }
        if (implicit.isEmpty()) return super.isReferenceTo(element)
        return implicit
            .mapNotNull { it.containingClass }
            .any { it == element || it.companion == element }
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return resolve(this)
    }

    /** In a string, `$` takes only a plain name: a name in backticks needs braces. */
    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String? {
        val isAfterDollar = PsiTreeUtil
            .prevLeaf(nameToken)
            .isA(T.DOLLAR)
        return if (isAfterDollar && newName.startsWith('`')) "{$newName}" else newName
    }
}

open class ScalaElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    val type: IElementType
        get() {
            return node.elementType
        }
}

/** `f(x)`, `f { … }`, `f(x)(y)`: each argument list is a call of what precedes it. */
class ScalaCall(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    val argumentCount: Int
        get() {
            return args?.children?.size ?: 1
        }

    val callee: PsiElement?
        get() {
            return firstChild
        }

    private val args: PsiElement?
        get() {
            return children.firstOrNull { it.isA(E.ARGS) }
        }
}

/** `class`, `case class`, `trait`, `object`, `enum` or `package object`. */
class ScalaClass(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    val body: PsiElement?
        get() {
            return children.firstOrNull { it.isA(E.TEMPLATE_BODY) }
        }

    /** The class and the object of the same name declared side by side. */
    val companion: ScalaClass?
        get() {
            return parent
                ?.children
                ?.filterIsInstance<ScalaClass>()
                ?.firstOrNull { it != this && it.name == name && it.isObject != isObject }
        }

    val isCase: Boolean
        get() {
            return modifierList?.hasToken(T.kw("case")) == true
        }

    val isEnum: Boolean
        get() {
            return !isObject && !isTrait && !hasToken(T.kw("class"))
        }

    val isObject: Boolean
        get() {
            return hasToken(T.kw("object"))
        }

    val isPackageObject: Boolean
        get() {
            return hasToken(T.kw("package"))
        }

    val isTrait: Boolean
        get() {
            return hasToken(T.kw("trait"))
        }

    /** What the body declares, with the constructor parameters. */
    val members: List<ScalaNamed>
        get() {
            return body?.let(ScalaScopes::declarations).orEmpty() + params
        }

    val params: List<ScalaVariable>
        get() {
            return paramsOf(this)
        }

    val qualifiedName: QualifiedName?
        get() {
            return name?.let { ScalaFiles.ownerName(this).child(it) }
        }

    val superTypes: List<ScalaType>
        get() {
            return superTypesOf(this)
        }
}

class ScalaEnumCase(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    val params: List<ScalaVariable>
        get() {
            return paramsOf(this)
        }

    val superTypes: List<ScalaType>
        get() {
            return superTypesOf(this)
        }
}

/** `def`: a method, a local function or a secondary constructor (which has no name). */
class ScalaFunction(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    /** What tells overloads apart: the number of parameters of the first clause. */
    val arity: Int
        get() {
            return paramClauses
                .firstOrNull()
                ?.children
                .orEmpty()
                .size
        }

    val body: PsiElement?
        get() {
            return valueAfterAssign(this)
        }

    /** A method of an `extension` belongs where the extension is declared. */
    override val container: PsiElement?
        get() {
            return generateSequence(parent) { it.parent }
                .firstOrNull { !it.isA(E.EXTENSION) && !it.parent.isA(E.EXTENSION) }
        }

    val paramClauses: List<PsiElement>
        get() {
            return children.filter { it.isA(E.PARAMS) }
        }

    val params: List<ScalaVariable>
        get() {
            return paramsOf(this)
        }

    /** The written result type, whatever its shape. */
    val resultType: PsiElement?
        get() {
            return children.firstOrNull { it is ScalaType || it.isA(E.COMPOUND_TYPE) }
        }

    /** Whether a call can give [count] arguments: a parameter with a value can stay out, and `T*` takes any number. */
    fun accepts(count: Int): Boolean {
        val params = paramClauses
            .firstOrNull()
            ?.children
            .orEmpty()
        val isOpen = params.lastOrNull()?.let(::isRepeated) == true
        val required = params.count { !isRepeated(it) && it.node.findChildByType(T.ASSIGN) == null }
        return count >= required && (isOpen || count <= params.size)
    }

    private fun isRepeated(param: PsiElement): Boolean {
        return param.node.findChildByType(T.OP)?.text == "*"
    }
}

/** `given name: Type …`; an anonymous given has no name. */
class ScalaGiven(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    val givenType: ScalaType?
        get() {
            return children.firstNotNullOfOrNull { it as? ScalaType }
        }

    override fun getNameIdentifier(): PsiElement? {
        return node
            .findChildByType(T.IDENT)
            ?.psi
    }
}

/** One import: a path, then nothing (its last name is imported), a wildcard or selectors. */
class ScalaImportExpr(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    val alias: String?
        get() {
            return node
                .findChildByType(T.SOFT_KEYWORD)
                ?.let { node.findChildByType(T.IDENT, it) }
                ?.text
                ?.let(::unquoted)
        }

    val isWildcard: Boolean
        get() {
            return !hasSelectors
                && (hasToken(T.UNDERSCORE) || node.findChildByType(T.OP)?.text == "*")
                && !hasToken(T.SOFT_KEYWORD)
        }

    /** The path whose members are imported. */
    val prefix: PsiElement?
        get() {
            return if (isSingle) (path as? ScalaMember)?.qualifier else path
        }

    val selectors: List<ScalaSelector>
        get() {
            return children
                .firstOrNull { it.isA(E.SELECTORS) }
                ?.children
                ?.filterIsInstance<ScalaSelector>()
                .orEmpty()
        }

    /** The single name the path ends with, when there is neither wildcard nor selectors. */
    val single: ScalaMember?
        get() {
            return (path as? ScalaMember)?.takeIf { isSingle }
        }

    private val hasSelectors: Boolean
        get() {
            return children.any { it.isA(E.SELECTORS) }
        }

    private val isSingle: Boolean
        get() {
            return !hasSelectors && !isWildcard && !hasToken(T.OP) && node.lastChildNode?.elementType != T.SOFT_KEYWORD
        }

    private val path: PsiElement?
        get() {
            return firstChild?.takeIf { it is ScalaRef || it is ScalaMember }
        }
}

/** `a.b`: also each step of an import path. */
class ScalaMember(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    private val cachedReference = ScalaMemberReference(this)
    val isCallee: Boolean
        get() {
            return callArity(this) != null
        }

    val isThis: Boolean
        get() {
            return nameElement.isA(T.kw("this"))
        }

    val nameElement: PsiElement?
        get() {
            return node
                .lastChildNode
                ?.takeIf { it.elementType in MEMBER_NAMES }
                ?.psi
        }

    val qualifier: PsiElement?
        get() {
            return firstChild
        }

    override fun getName(): String? {
        return nameElement
            ?.text
            ?.let(::unquoted)
    }

    override fun getReference(): PsiReference? {
        return cachedReference.takeIf { nameElement != null }
    }
}

class ScalaMemberReference(
    element: ScalaMember,
) : ScalaReference<ScalaMember>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return ScalaResolve.resolveMember(element)
    }
}

/** `name = value` in an argument list: the name refers to a parameter of what is called. */
class ScalaNamedArg(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    private val cachedReference = ScalaNamedArgReference(this)

    val nameElement: PsiElement?
        get() {
            return firstChild?.takeIf { it.isA(T.IDENT) }
        }

    override fun getName(): String? {
        return nameElement
            ?.text
            ?.let(::unquoted)
    }

    override fun getReference(): PsiReference? {
        return cachedReference.takeIf { nameElement != null }
    }
}

class ScalaNamedArgReference(
    element: ScalaNamedArg,
) : ScalaReference<ScalaNamedArg>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return ScalaResolve.resolveNamedArg(element)
    }
}

class ScalaNameReference(
    element: ScalaRef,
) : ScalaReference<ScalaRef>(
    element,
    { element.firstChild },
) {
    override fun resolveTargets(): List<PsiElement> {
        return ScalaResolve.resolveName(element)
    }
}

class ScalaOperatorReference(
    element: ScalaOpRef,
) : ScalaReference<ScalaOpRef>(
    element,
    { element.firstChild },
) {
    override fun resolveTargets(): List<PsiElement> {
        return ScalaResolve.resolveOperator(element)
    }
}

/** The operator of `a op b` or `a op`: a method of `a`, or of `b` when its name ends with a colon. */
class ScalaOpRef(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    private val cachedReference = ScalaOperatorReference(this)
    val isRightAssociative: Boolean
        get() {
            return text.endsWith(':')
        }

    val isSymbolic: Boolean
        get() {
            return node.firstChildNode?.elementType == T.OP
        }

    val left: PsiElement?
        get() {
            return parent
                ?.firstChild
                ?.takeIf { it != this }
        }

    val right: PsiElement?
        get() {
            return parent
                ?.lastChild
                ?.takeIf { it != this }
        }

    override fun getName(): String {
        return unquoted(text)
    }

    override fun getReference(): PsiReference {
        return cachedReference
    }
}

/** A name used: a variable, a member of an enclosing template, a class or an object; also `this` and `super`. */
class ScalaRef(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    // kept by its element: the platform caches what a reference resolves to by reference instance
    private val cachedReference = ScalaNameReference(this)

    val isCallee: Boolean
        get() {
            return callArity(this) != null
        }

    /** `case Name(…)`: the name of an extractor. */
    val isExtractor: Boolean
        get() {
            return parent?.node?.elementType in PATTERN_PARTS
                && PsiTreeUtil.skipWhitespacesAndCommentsForward(this).isA(T.LPAREN)
        }

    val isSuper: Boolean
        get() {
            return node.firstChildNode?.elementType == T.kw("super")
        }

    val isThis: Boolean
        get() {
            return node.firstChildNode?.elementType == T.kw("this")
        }

    override fun getName(): String {
        return unquoted(text)
    }

    override fun getReference(): PsiReference {
        return cachedReference
    }
}

/** `C`, `C => D`, `C as D`, `C => _` (hidden), `_` / `*` (the rest) between the braces of an import. */
class ScalaSelector(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    private val cachedReference = ScalaSelectorReference(this)

    /** The name the selector brings into scope. */
    val importedName: String?
        get() {
            return if (isHidden) null else renamed?.takeIf { it.isA(T.IDENT) }?.text?.let(::unquoted) ?: name
        }

    val isHidden: Boolean
        get() {
            return renamed.isA(T.UNDERSCORE)
        }

    val isWildcard: Boolean
        get() {
            return nameElement == null && firstChild?.node?.elementType != T.SOFT_KEYWORD
        }

    val nameElement: PsiElement?
        get() {
            return firstChild?.takeIf { it.isA(T.IDENT) }
        }

    private val renamed: PsiElement?
        get() {
            return lastChild?.takeIf { it != firstChild }
        }

    override fun getName(): String? {
        return nameElement
            ?.text
            ?.let(::unquoted)
    }

    override fun getReference(): PsiReference? {
        return cachedReference.takeIf { nameElement != null }
    }
}

class ScalaSelectorReference(
    element: ScalaSelector,
) : ScalaReference<ScalaSelector>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return ScalaResolve.resolveSelector(element)
    }
}

/** A named type: `Foo`, `a.b.Foo`, `List[Foo]`, `x.type`; the last name refers to its class. */
class ScalaType(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    private val cachedReference = ScalaTypeReference(this)
    val isSingleton: Boolean
        get() {
            return hasToken(T.kw("type"))
        }

    val nameElement: PsiElement?
        get() {
            return names.lastOrNull()
        }

    val names: List<PsiElement>
        get() {
            return node
                .getChildren(TokenSet.create(T.IDENT))
                .map { it.psi }
        }

    val path: List<String>
        get() {
            return names.map { unquoted(it.text) }
        }

    override fun getReference(): PsiReference? {
        return cachedReference.takeIf { nameElement != null }
    }
}

class ScalaTypeAlias(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    val aliased: ScalaType?
        get() {
            return children.firstNotNullOfOrNull { it as? ScalaType }
        }
}

class ScalaTypeParam(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    override fun getNameIdentifier(): PsiElement? {
        return node
            .findChildByType(T.IDENT)
            ?.psi
    }

    override fun getUseScope(): SearchScope {
        return localUseScope(parent?.parent) ?: super.getUseScope()
    }
}

class ScalaTypeReference(
    element: ScalaType,
) : ScalaReference<ScalaType>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return ScalaResolve.resolveType(element)
    }
}

/** A `val` / `var`, a parameter, or a name bound by a pattern, a generator or a self type. */
class ScalaVariable(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    /**
     * What binds the name: a VAL_DECL, CASE_CLAUSE, GENERATOR or SELF_TYPE; for a parameter its function, class or
     * lambda.
     */
    val binder: PsiElement?
        get() {
            return if (isParam) {
                parent?.parent
            } else {
                generateSequence(parent) { it.parent }.firstOrNull { it.node.elementType !in PATTERN_PARTS }
            }
        }

    override val container: PsiElement?
        get() {
            return declaration?.parent
        }

    /** The written type, whatever its shape: its own (`x: T`) or the one of its `val`. */
    val declaredType: PsiElement?
        get() {
            return ownType(this) ?: declaration?.takeIf { parent == it }?.let(::ownType)
        }

    /** The value after `=`, of a variable declared alone. */
    val initializer: PsiElement?
        get() {
            return declaration
                ?.takeIf { parent == it && it.children.count { c -> c is ScalaVariable || c.isA(E.PATTERN) } == 1 }
                ?.let(::valueAfterAssign)
        }

    val isClassParam: Boolean
        get() {
            return isParam && binder is ScalaClass
        }

    /** A parameter that is also a member: `val` / `var`, or any parameter of a case class or of an enum case. */
    val isFieldParam: Boolean
        get() {
            val owner = binder
            if (!isParam || owner is ScalaEnumCase) return isParam
            return owner is ScalaClass && (hasToken(T.kw("val")) || hasToken(T.kw("var")) || owner.isCase)
        }

    val isMember: Boolean
        get() {
            return isClassParam || declaration?.parent.declaresMembers()
        }

    val isParam: Boolean
        get() {
            return type == E.PARAM
        }

    override val isPrivate: Boolean
        get() {
            return hasToken(T.kw("private")) || super.isPrivate
        }

    val isSelf: Boolean
        get() {
            return binder.isA(E.SELF_TYPE)
        }

    override val modifierList: PsiElement?
        get() {
            return declaration
                ?.children
                ?.firstOrNull { it.isA(E.MODIFIERS) }
        }

    private val declaration: PsiElement?
        get() {
            return binder?.takeIf { it.isA(E.VAL_DECL) }
        }

    private val isPublicParam: Boolean
        get() {
            return isClassParam && !isPrivate && isFieldParam
        }

    /** Named arguments reach the parameters of a public function from anywhere. */
    override fun getUseScope(): SearchScope {
        val owner = binder
        return when {
            isPublicParam -> super.getUseScope()
            isClassParam -> localUseScope(containingFile) ?: super.getUseScope()
            isParam && owner is ScalaNamed && owner.node.elementType in FUNCTION_OWNERS -> owner.useScope
            isParam -> localUseScope(owner) ?: super.getUseScope()
            declaration == null -> {
                val scopeOwner = owner
                    ?.parent
                    .takeIf { owner.isA(E.GENERATOR) || isSelf }
                    ?: owner
                localUseScope(scopeOwner) ?: super.getUseScope()
            }
            else -> super.getUseScope()
        }
    }

    private fun ownType(owner: PsiElement): PsiElement? {
        return owner
            .children
            .firstOrNull { it is ScalaType || it.isA(E.COMPOUND_TYPE) }
    }
}

internal fun PsiElement.hasToken(type: IElementType): Boolean {
    return node.findChildByType(type) != null
}

/** Whether the element sits where members are declared: a template body, a package or the file. */
internal fun PsiElement?.declaresMembers(): Boolean {
    return this is PsiFile || (this != null && node.elementType in MEMBER_OWNERS)
}

/** The expression a call applies, under the type arguments: the `f` of `f[T](x)`. */
internal fun applied(e: PsiElement?): PsiElement? {
    return generateSequence(
        e,
    ) { it.firstChild.takeIf { _ -> it.isA(E.TYPE_APPLY) } }.lastOrNull()
}

/** Number of arguments the name is called with, when it is called. */
internal fun callArity(name: PsiElement): Int? {
    val callee = generateSequence(
        name,
    ) { it.parent.takeIf { p -> p.isA(E.TYPE_APPLY) } }.last()
    return (callee.parent as? ScalaCall)
        ?.takeIf { it.callee == callee }
        ?.argumentCount
}

/** A name as written in the language: `` `type` `` is the name `type`. */
internal fun unquoted(name: String): String {
    return name.removeSurrounding("`")
}

private fun paramsOf(owner: PsiElement): List<ScalaVariable> {
    return owner
        .children
        .filter { it.isA(E.PARAMS) }
        .flatMap { it.children.filterIsInstance<ScalaVariable>() }
}

private fun superTypesOf(owner: PsiElement): List<ScalaType> {
    return owner
        .children
        .firstOrNull { it.isA(E.EXTENDS) }
        ?.children
        ?.filterIsInstance<ScalaType>()
        .orEmpty()
}

private fun valueAfterAssign(owner: PsiElement): PsiElement? {
    val assign = owner
        .node
        .findChildByType(T.ASSIGN)
        ?.psi
        ?: return null
    return PsiTreeUtil.getNextSiblingOfType(assign, ScalaElement::class.java)
}

package me.kevinlot.lite.scala

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiReference
import com.intellij.psi.ResolveResult
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.LiteResolveCache
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.core.localUseScope
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.scala.ScalaElementTypes as E
import me.kevinlot.lite.scala.ScalaTokens as T

private val MEMBER_NAMES = TokenSet.create(T.IDENT, T.OP, T.kw("super"), T.kw("this"), T.kw("type"))

private val PATTERN_PARTS = TokenSet.create(E.INFIX, E.PATTERN)

private val MEMBER_OWNERS = TokenSet.create(E.PACKAGE, E.TEMPLATE_BODY)

private val FUNCTION_OWNERS = TokenSet.create(E.ENUM_CASE, E.EXTENSION, E.FUNCTION, E.GIVEN)

/** A declaration: its name is the first name token directly under it. */
abstract class ScalaNamed(
    node: ASTNode,
) : ScalaElement(
    node,
), PsiNameIdentifierOwner {
    private val overrideReference = ScalaOverrideReference(this)

    /** The class, trait or object whose body declares this. */
    val containingClass: ScalaClass?
        get() = PsiTreeUtil.getParentOfType(this, ScalaClass::class.java)

    open val isPrivate: Boolean
        get() = modifierList?.hasToken(T.kw("private")) == true

    /** The statement list this is declared in. */
    protected open val container: PsiElement?
        get() = parent

    protected open val modifierList: PsiElement?
        get() = children.firstOrNull { it.isA(E.MODIFIERS) }

    override fun getName(): String? = nameIdentifier?.text?.let(::unquoted)

    override fun getNameIdentifier(): PsiElement? = node.findChildByType(T.NAMES)?.psi

    override fun getReference(): PsiReference? {
        return overrideReference.takeIf { ScalaInheritance.mayOverride(this) && it.multiResolve(false).isNotEmpty() }
    }

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    /** Private members are searched in their file (a companion sees them), locals in their block. */
    override fun getUseScope(): SearchScope {
        if (!container.declaresMembers()) return localUseScope(container) ?: super.getUseScope()
        val file = containingFile.takeIf { isPrivate }
        return localUseScope(file) ?: super.getUseScope()
    }

    override fun setName(name: String): PsiElement {
        renameLeaf(nameIdentifier, name)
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

    /** Scala names depend on each other in cycles (a parent found through an import found through that parent). */
    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return LiteResolveCache.resolve(
            element.project,
            this,
        ) { resolveTargets().distinct().map<PsiElement, ResolveResult>(::PsiElementResolveResult).toTypedArray() }
    }

    override fun renameIdentifier(
        nameToken: PsiElement,
        newName: String,
    ): PsiElement? = identifier(nameToken.project, newName)
}

open class ScalaElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    val type: IElementType
        get() = node.elementType
}

/** `f(x)`, `f { … }`, `f(x)(y)`: each argument list is a call of what precedes it. */
class ScalaCall(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    val argumentCount: Int
        get() = args?.children?.size ?: 1

    val callee: PsiElement?
        get() = firstChild

    private val args: PsiElement?
        get() = children.firstOrNull { it.isA(E.ARGS) }
}

/** `class`, `case class`, `trait`, `object`, `enum` or `package object`. */
class ScalaClass(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    val body: PsiElement?
        get() = children.firstOrNull { it.isA(E.TEMPLATE_BODY) }

    /** The class and the object of the same name declared side by side. */
    val companion: ScalaClass?
        get() = parent?.children?.filterIsInstance<ScalaClass>()?.firstOrNull { it != this && it.name == name && it.isObject != isObject }

    val isCase: Boolean
        get() = modifierList?.hasToken(T.kw("case")) == true

    val isEnum: Boolean
        get() = !isObject && !isTrait && !hasToken(T.kw("class"))

    val isObject: Boolean
        get() = hasToken(T.kw("object"))

    val isPackageObject: Boolean
        get() = hasToken(T.kw("package"))

    val isTrait: Boolean
        get() = hasToken(T.kw("trait"))

    /** What the body declares, with the constructor parameters. */
    val members: List<ScalaNamed>
        get() = body?.let(ScalaScopes::declarations).orEmpty() + params

    val params: List<ScalaVariable>
        get() = paramsOf(this)

    val qualifiedName: String?
        get() = name?.let {
            val owner = ScalaFiles.ownerName(this)
            listOf(owner, it)
                .filter(String::isNotEmpty)
                .joinToString(".")
        }

    val superTypes: List<ScalaType>
        get() = superTypesOf(this)
}

class ScalaEnumCase(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    val params: List<ScalaVariable>
        get() = paramsOf(this)

    val superTypes: List<ScalaType>
        get() = superTypesOf(this)
}

/** `def`: a method, a local function or a secondary constructor (which has no name). */
class ScalaFunction(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    /** What tells overloads apart: the number of parameters of the first clause. */
    val arity: Int
        get() = paramClauses.firstOrNull()?.children.orEmpty().size

    val body: PsiElement?
        get() = valueAfterAssign(this)

    /** A method of an `extension` belongs where the extension is declared. */
    override val container: PsiElement?
        get() = generateSequence(parent) { it.parent }.firstOrNull { !it.isA(E.EXTENSION) && !it.parent.isA(E.EXTENSION) }

    val paramClauses: List<PsiElement>
        get() = children.filter { it.isA(E.PARAMS) }

    val params: List<ScalaVariable>
        get() = paramsOf(this)

    /** The written result type, whatever its shape. */
    val resultType: PsiElement?
        get() = children.firstOrNull { it is ScalaType || it.isA(E.COMPOUND_TYPE) }
}

/** `given name: Type …`; an anonymous given has no name. */
class ScalaGiven(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    val givenType: ScalaType?
        get() = children.firstNotNullOfOrNull { it as? ScalaType }

    override fun getNameIdentifier(): PsiElement? = node.findChildByType(T.IDENT)?.psi
}

/** One import: a path, then nothing (its last name is imported), a wildcard or selectors. */
class ScalaImportExpr(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    val alias: String?
        get() = node.findChildByType(T.SOFT_KEYWORD)?.let { node.findChildByType(T.IDENT, it) }?.text?.let(::unquoted)

    val isWildcard: Boolean
        get() = !hasSelectors && (hasToken(T.UNDERSCORE) || node.findChildByType(T.OP)?.text == "*") && !hasToken(T.SOFT_KEYWORD)

    /** The path whose members are imported. */
    val prefix: PsiElement?
        get() = if (isSingle) (path as? ScalaMember)?.qualifier else path

    val selectors: List<ScalaSelector>
        get() = children.firstOrNull { it.isA(E.SELECTORS) }?.children?.filterIsInstance<ScalaSelector>().orEmpty()

    /** The single name the path ends with, when there is neither wildcard nor selectors. */
    val single: ScalaMember?
        get() = (path as? ScalaMember)?.takeIf { isSingle }

    private val hasSelectors: Boolean
        get() = children.any { it.isA(E.SELECTORS) }

    private val isSingle: Boolean
        get() = !hasSelectors && !isWildcard && !hasToken(T.OP) && node.lastChildNode?.elementType != T.SOFT_KEYWORD

    private val path: PsiElement?
        get() = firstChild?.takeIf { it is ScalaRef || it is ScalaMember }
}

/** `a.b`: also each step of an import path. */
class ScalaMember(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    private val cachedReference = ScalaMemberReference(this)
    val isCallee: Boolean
        get() = callArity(this) != null

    val isThis: Boolean
        get() = nameElement.isA(T.kw("this"))

    val nameElement: PsiElement?
        get() = node.lastChildNode?.takeIf { it.elementType in MEMBER_NAMES }?.psi

    val qualifier: PsiElement?
        get() = firstChild

    override fun getName(): String? = nameElement?.text?.let(::unquoted)

    override fun getReference(): PsiReference? = cachedReference.takeIf { nameElement != null }

    override fun getReferences(): Array<PsiReference> = reference?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY
}

class ScalaMemberReference(
    element: ScalaMember,
) : ScalaReference<ScalaMember>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> = ScalaResolve.resolveMember(element)
}

/** `name = value` in an argument list: the name refers to a parameter of what is called. */
class ScalaNamedArg(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    private val cachedReference = ScalaNamedArgReference(this)

    val nameElement: PsiElement?
        get() = firstChild?.takeIf { it.isA(T.IDENT) }

    override fun getName(): String? = nameElement?.text?.let(::unquoted)

    override fun getReference(): PsiReference? = cachedReference.takeIf { nameElement != null }

    override fun getReferences(): Array<PsiReference> = reference?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY
}

class ScalaNamedArgReference(
    element: ScalaNamedArg,
) : ScalaReference<ScalaNamedArg>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> = ScalaResolve.resolveNamedArg(element)
}

class ScalaNameReference(
    element: ScalaRef,
) : ScalaReference<ScalaRef>(
    element,
    { element.firstChild },
) {
    override fun resolveTargets(): List<PsiElement> = ScalaResolve.resolveName(element)
}

class ScalaOperatorReference(
    element: ScalaOpRef,
) : ScalaReference<ScalaOpRef>(
    element,
    { element.firstChild },
) {
    override fun resolveTargets(): List<PsiElement> = ScalaResolve.resolveOperator(element)
}

/** The operator of `a op b` or `a op`: a method of `a`, or of `b` when its name ends with a colon. */
class ScalaOpRef(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    private val cachedReference = ScalaOperatorReference(this)
    val isRightAssociative: Boolean
        get() = text.endsWith(':')

    val isSymbolic: Boolean
        get() = node.firstChildNode?.elementType == T.OP

    val left: PsiElement?
        get() = parent?.firstChild?.takeIf { it != this }

    val right: PsiElement?
        get() = parent?.lastChild?.takeIf { it != this }

    override fun getName(): String = unquoted(text)

    override fun getReference(): PsiReference = cachedReference

    override fun getReferences(): Array<PsiReference> = arrayOf(reference)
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
        get() = callArity(this) != null

    /** `case Name(…)`: the name of an extractor. */
    val isExtractor: Boolean
        get() = parent?.node?.elementType in PATTERN_PARTS && PsiTreeUtil.skipWhitespacesAndCommentsForward(this).isA(T.LPAREN)

    val isSuper: Boolean
        get() = node.firstChildNode?.elementType == T.kw("super")

    val isThis: Boolean
        get() = node.firstChildNode?.elementType == T.kw("this")

    override fun getName(): String = unquoted(text)

    override fun getReference(): PsiReference = cachedReference

    override fun getReferences(): Array<PsiReference> = arrayOf(reference)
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
        get() = if (isHidden) null else renamed?.takeIf { it.isA(T.IDENT) }?.text?.let(::unquoted) ?: name

    val isHidden: Boolean
        get() = renamed.isA(T.UNDERSCORE)

    val isWildcard: Boolean
        get() = nameElement == null && firstChild?.node?.elementType != T.SOFT_KEYWORD

    val nameElement: PsiElement?
        get() = firstChild?.takeIf { it.isA(T.IDENT) }

    private val renamed: PsiElement?
        get() = lastChild?.takeIf { it != firstChild }

    override fun getName(): String? = nameElement?.text?.let(::unquoted)

    override fun getReference(): PsiReference? = cachedReference.takeIf { nameElement != null }

    override fun getReferences(): Array<PsiReference> = reference?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY
}

class ScalaSelectorReference(
    element: ScalaSelector,
) : ScalaReference<ScalaSelector>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> = ScalaResolve.resolveSelector(element)
}

/** A named type: `Foo`, `a.b.Foo`, `List[Foo]`, `x.type`; the last name refers to its class. */
class ScalaType(
    node: ASTNode,
) : ScalaElement(
    node,
) {
    private val cachedReference = ScalaTypeReference(this)
    val isSingleton: Boolean
        get() = hasToken(T.kw("type"))

    val nameElement: PsiElement?
        get() = names.lastOrNull()

    val names: List<PsiElement>
        get() = node.getChildren(TokenSet.create(T.IDENT)).map { it.psi }

    val path: List<String>
        get() = names.map { unquoted(it.text) }

    override fun getReference(): PsiReference? = cachedReference.takeIf { nameElement != null }

    override fun getReferences(): Array<PsiReference> = reference?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY
}

class ScalaTypeAlias(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    val aliased: ScalaType?
        get() = children.firstNotNullOfOrNull { it as? ScalaType }
}

class ScalaTypeParam(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    override fun getNameIdentifier(): PsiElement? = node.findChildByType(T.IDENT)?.psi

    override fun getUseScope(): SearchScope = localUseScope(parent?.parent) ?: super.getUseScope()
}

class ScalaTypeReference(
    element: ScalaType,
) : ScalaReference<ScalaType>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> = ScalaResolve.resolveType(element)
}

/** A `val` / `var`, a parameter, or a name bound by a pattern, a generator or a self type. */
class ScalaVariable(
    node: ASTNode,
) : ScalaNamed(
    node,
) {
    /** What binds the name: a VAL_DECL, CASE_CLAUSE, GENERATOR or SELF_TYPE; for a parameter its function, class or lambda. */
    val binder: PsiElement?
        get() {
            return if (isParam) {
                parent?.parent
            } else {
                generateSequence(parent) { it.parent }.firstOrNull { it.node.elementType !in PATTERN_PARTS }
            }
        }

    override val container: PsiElement?
        get() = declaration?.parent

    /** The written type, whatever its shape: its own (`x: T`) or the one of its `val`. */
    val declaredType: PsiElement?
        get() = ownType(this) ?: declaration?.takeIf { parent == it }?.let(::ownType)

    /** The value after `=`, of a variable declared alone. */
    val initializer: PsiElement?
        get() {
            return declaration
                ?.takeIf { parent == it && it.children.count { c -> c is ScalaVariable || c.isA(E.PATTERN) } == 1 }
                ?.let(::valueAfterAssign)
        }

    val isClassParam: Boolean
        get() = isParam && binder is ScalaClass

    /** A parameter that is also a member: `val` / `var`, or any parameter of a case class or of an enum case. */
    val isFieldParam: Boolean
        get() {
            val owner = binder
            if (!isParam || owner is ScalaEnumCase) return isParam
            return owner is ScalaClass && (hasToken(T.kw("val")) || hasToken(T.kw("var")) || owner.isCase)
        }

    val isMember: Boolean
        get() = isClassParam || declaration?.parent.declaresMembers()

    val isParam: Boolean
        get() = type == E.PARAM

    override val isPrivate: Boolean
        get() = hasToken(T.kw("private")) || super.isPrivate

    val isSelf: Boolean
        get() = binder.isA(E.SELF_TYPE)

    override val modifierList: PsiElement?
        get() = declaration?.children?.firstOrNull { it.isA(E.MODIFIERS) }

    private val declaration: PsiElement?
        get() = binder?.takeIf { it.isA(E.VAL_DECL) }

    private val isPublicParam: Boolean
        get() = isClassParam && !isPrivate && isFieldParam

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

    private fun ownType(owner: PsiElement): PsiElement? = owner.children.firstOrNull { it is ScalaType || it.isA(E.COMPOUND_TYPE) }
}

internal fun PsiElement.hasToken(type: IElementType): Boolean = node.findChildByType(type) != null

/** Whether the element sits where members are declared: a template body, a package or the file. */
internal fun PsiElement?.declaresMembers(): Boolean = this is PsiFile || (this != null && node.elementType in MEMBER_OWNERS)

/** The expression a call applies, under the type arguments: the `f` of `f[T](x)`. */
internal fun applied(e: PsiElement?): PsiElement? = generateSequence(e) { it.firstChild.takeIf { _ -> it.isA(E.TYPE_APPLY) } }.lastOrNull()

/** Number of arguments the name is called with, when it is called. */
internal fun callArity(name: PsiElement): Int? {
    val callee = generateSequence(name) { it.parent.takeIf { p -> p.isA(E.TYPE_APPLY) } }.last()
    return (callee.parent as? ScalaCall)
        ?.takeIf { it.callee == callee }
        ?.argumentCount
}

internal fun identifier(
    project: Project,
    name: String,
): PsiElement? {
    return PsiFileFactory
        .getInstance(project)
        .createFileFromText("name.scala", ScalaFileType, name)
        .let(PsiTreeUtil::getDeepestFirst)
        .takeIf { it.node.elementType in T.NAMES && it.textLength == name.length }
}

/** A name as written in the language: `` `type` `` is the name `type`. */
internal fun unquoted(name: String): String = name.removeSurrounding("`")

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

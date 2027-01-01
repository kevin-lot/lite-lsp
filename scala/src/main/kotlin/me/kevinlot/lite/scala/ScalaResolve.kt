package me.kevinlot.lite.scala

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.indexing.ID
import me.kevinlot.lite.core.LiteChain
import me.kevinlot.lite.core.LiteKeysIndex
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.core.ProjectLayout
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.scala.ScalaElementTypes as E

/** A declaration at the top of [packageName], or in its package object. */
data class ScalaTopLevel(
    val packageName: PackageName,
    val declaration: ScalaNamed,
)

/** name -> files declaring it at the top of a package or in a package object. */
class ScalaNameIndex : LiteKeysIndex<ScalaFile>(
    ScalaFileType,
    ScalaFile::class.java,
) {
    companion object {
        val KEY = ID.create<String, Void>("lite.scala.name")
    }

    override fun getName(): ID<String, Void> {
        return KEY
    }

    override fun keys(file: ScalaFile): Collection<String> {
        return ScalaFiles
            .collect(file, PackageName.ROOT)
            .mapNotNull { it.declaration.name }
            .toSet()
    }
}

object ScalaFiles {
    private val TOP_LEVEL = Key.create<CachedValue<List<ScalaTopLevel>>>("lite.scala.topLevel")

    fun collect(
        container: PsiElement,
        packageName: PackageName,
    ): List<ScalaTopLevel> {
        return container
            .children
            .fold(
                Collected(packageName, emptyList()),
            ) { (current, found), child ->
                when {
                    isClause(child) -> {
                        val name = nameOf(child)
                        Collected(inner(current, name), found)
                    }
                    child.isA(E.PACKAGE) -> {
                        val packageOfChild = inner(current, nameOf(child))
                        Collected(
                            current,
                            found + collect(child, packageOfChild),
                        )
                    }
                    else -> Collected(
                        current,
                        found + ScalaScopes.declared(child).flatMap { withPackageObject(current, it) },
                    )
                }
            }
            .found
    }

    /** Qualified name of what holds [cls]: its outer class, else its package. */
    fun ownerName(cls: ScalaClass): PackageName {
        return cls
            .containingClass
            ?.qualifiedName
            ?.asPackage()
            ?: packageOf(cls)
    }

    fun packageOf(e: PsiElement): PackageName {
        return packageChain(e).fold(PackageName.ROOT, ::inner)
    }

    fun topLevel(file: PsiFile): List<ScalaTopLevel> {
        return CachedValuesManager.getCachedValue(
            file,
            TOP_LEVEL,
        ) {
            val found = collect(file, PackageName.ROOT)
            CachedValueProvider.Result.create(found, file)
        }
    }

    /** The packages whose members are visible at [e], innermost first, the root package last. */
    fun visiblePackages(e: PsiElement): List<PackageName> {
        return packageChain(e)
            .runningFold(PackageName.ROOT, ::inner)
            .asReversed()
    }

    private fun clausesBefore(level: PsiElement): List<String> {
        val container = level
            .parent
            ?.takeIf { it is PsiFile || it.isA(E.PACKAGE) }
            ?: return emptyList()
        return container
            .children
            .takeWhile { it != level }
            .filter(::isClause)
            .map(::nameOf)
    }

    /** The package [name] in [outer]; [outer] when the name is not written yet. */
    private fun inner(
        outer: PackageName,
        name: String?,
    ): PackageName {
        if (name.isNullOrEmpty()) return outer
        return outer
            .child(name)
            .asPackage()
    }

    /** `package a.b` without a body: it holds the rest of its container. */
    private fun isClause(e: PsiElement): Boolean {
        return e.isA(E.PACKAGE) && e.lastChild.isA(E.PACKAGE_NAME)
    }

    private fun nameOf(pkg: PsiElement): String {
        return pkg
            .children
            .firstOrNull { it.isA(E.PACKAGE_NAME) }
            ?.text
            .orEmpty()
            .filterNot(Char::isWhitespace)
    }

    /**
     * The package names that apply to [e] as written, outermost first: `package a.b` then `package c` gives [a.b, c].
     */
    private fun packageChain(e: PsiElement): List<String> {
        return generateSequence(e) { it.parent }
            .takeWhile { it !is PsiFile }
            .toList()
            .asReversed()
            .flatMap { level ->
                val own = nameOf(level).takeIf { level.isA(E.PACKAGE) && level != e }
                clausesBefore(level) + listOfNotNull(own)
            }
    }

    private fun withPackageObject(
        packageName: PackageName,
        declaration: ScalaNamed,
    ): List<ScalaTopLevel> {
        val own = listOf(ScalaTopLevel(packageName, declaration))
        if (declaration !is ScalaClass || !declaration.isPackageObject) return own
        val objectPackage = inner(packageName, declaration.name)
        return own + declaration.members.map { ScalaTopLevel(objectPackage, it) }
    }

    /** The declarations [found] so far in a container, and the package that applies after them. */
    private data class Collected(
        val packageName: PackageName,
        val found: List<ScalaTopLevel>,
    )
}

/**
 * Scala's project boundaries ([ProjectLayout]): an sbt or Gradle build (multi-module), else a Maven or Gradle module.
 */
object ScalaProject {
    val LAYOUT = ProjectLayout(
        moduleManifests = listOf(
            "pom.xml",
            "build.gradle",
            "build.gradle.kts",
        ),
        outputDirs = setOf(
            ".bloop",
            ".metals",
            "build",
            "out",
            "target",
        ),
        rootManifests = listOf(
            "build.sbt",
            "settings.gradle",
            "settings.gradle.kts",
        ),
    )
    private val SCOPE = Key.create<CachedValue<GlobalSearchScope>>("lite.scala.scope")

    fun scopeOf(e: PsiElement): GlobalSearchScope {
        return LAYOUT.scopeOf(e, SCOPE)
    }
}

/*
 * Scala resolution is lexical: the nearest scope that declares the name, with its imports, then the packages of the
 * file. A member `a.b` resolves only where the type of `a` is written. A path that names no value is a qualified name.
 */
object ScalaResolve {
    private const val COPY = "copy"
    private val CHAIN = LiteChain(::receiver)
    private val GUARD = RecursionGuard()
    private val INDEX = ScalaNameIndex()
    private val STATEMENT_LISTS = setOf(
        E.BLOCK,
        E.INJECTION,
        E.PACKAGE,
        E.TEMPLATE_BODY,
    )
    private val PARAMETER_OWNERS = setOf(
        E.CLASS,
        E.ENUM_CASE,
        E.EXTENSION,
        E.FUNCTION,
        E.GIVEN,
        E.LAMBDA,
        E.TYPE_ALIAS,
    )

    fun classOfType(type: PsiElement?): ScalaClass? {
        return (type as? ScalaType)
            ?.let(::targets)
            ?.firstNotNullOfOrNull(::asClass)
    }

    /** Members [name] of [cls]: its own, else those of the first parent that has some. */
    fun members(
        cls: ScalaClass,
        name: String,
        seen: MutableSet<ScalaClass> = HashSet(),
    ): List<ScalaNamed> {
        if (!seen.add(cls)) return emptyList()
        return named(cls.members, name).ifEmpty {
            parents(cls)
                .firstNotNullOfOrNull { members(it, name, seen).ifEmpty { null } }
                .orEmpty()
        }
    }

    fun resolveMember(member: ScalaMember): List<PsiElement> {
        val name = member.name ?: return emptyList()
        if (member.isThis) return listOfNotNull(typeOf(member))
        val found = membersOfPath(member.qualifier, name)
        if (member.parent is ScalaImportExpr) return found
        val arity = callArity(member)
        return choose(found, arity)
    }

    fun resolveName(ref: ScalaRef): List<PsiElement> {
        if (ref.isThis) return listOfNotNull(enclosingClass(ref))
        if (ref.isSuper) return enclosingClass(ref)?.let(::parents).orEmpty().take(1)
        val found = lookup(ref, ref.name, ::isTerm)
        val arity = callArity(ref)
        return choose(found, arity, ref.isExtractor)
    }

    fun resolveNamedArg(arg: ScalaNamedArg): List<PsiElement> {
        val name = arg.name ?: return emptyList()
        val parameters = calledBy(arg.parent).flatMap(::parametersOf)
        return named(parameters, name)
    }

    fun resolveOperator(op: ScalaOpRef): List<PsiElement> {
        val operand = if (op.isRightAssociative) op.right else op.left
        val owner = typeOf(operand) ?: return emptyList()
        val found = members(owner, op.name)
        val arity = if (op.parent.isA(E.INFIX)) 1 else 0
        return choose(found, arity)
    }

    fun resolveSelector(selector: ScalaSelector): List<PsiElement> {
        val name = selector.name ?: return emptyList()
        val prefix = (selector.parent?.parent as? ScalaImportExpr)?.prefix
        return membersOfPath(prefix, name)
    }

    fun resolveType(type: ScalaType): List<PsiElement> {
        val path = type.path
        val name = path.lastOrNull() ?: return emptyList()
        if (type.isSingleton) return valuePath(type, path)
        if (path.size == 1) return lookup(type, name, ::isType).ifEmpty { lookup(type, name) { it is ScalaClass } }
        val owners = path.dropLast(1)
        val nested = valuePath(type, owners)
            .mapNotNull(::typeOfTarget)
            .flatMap { members(it, name) }
        return nested
            .filter(::isType)
            .ifEmpty { nested }
            .ifEmpty {
                val qualifiedName = QualifiedName(path.joinToString("."))
                qualified(type, qualifiedName)
            }
    }

    /** The class or object of an expression whose type is written down; null for anything that would need inference. */
    fun typeOf(e: PsiElement?): ScalaClass? {
        e ?: return null
        return CHAIN.read(
            e,
        ) { GUARD.run<ScalaClass?>(null) { typeOfExpression(it) } }
    }

    fun typeOfTarget(target: PsiElement): ScalaClass? {
        return when (target) {
            is ScalaClass -> target.takeIf { it.isObject || it.isEnum }
            is ScalaEnumCase -> target.containingClass
            is ScalaFunction -> resultClass(target)
            is ScalaGiven -> classOfType(target.givenType)
            is ScalaVariable -> valueClass(target)
            else -> null
        }
    }

    private fun afterApply(
        cls: ScalaClass?,
        calls: Int,
    ): ScalaClass? {
        if (cls == null || calls <= 0) return cls
        val apply = members(cls, "apply").filterIsInstance<ScalaFunction>()
        return apply.firstNotNullOfOrNull { applyTo(it, calls) } ?: cls.companion?.takeIf { cls.isObject }
    }

    private fun applyTo(
        target: PsiElement,
        calls: Int,
    ): ScalaClass? {
        return when (target) {
            is ScalaFunction -> {
                val result = resultClass(target)
                val clauses = maxOf(target.paramClauses.size, 1)
                afterApply(result, calls - clauses)
            }
            is ScalaClass -> {
                val remaining = if (target.isObject) calls else calls - 1
                afterApply(target, remaining)
            }
            else -> {
                val type = typeOfTarget(target)
                afterApply(type, calls)
            }
        }
    }

    private fun asClass(target: PsiElement): ScalaClass? {
        return when (target) {
            is ScalaClass -> target
            is ScalaTypeAlias -> GUARD.run<ScalaClass?>(null) { classOfType(target.aliased) }
            else -> null
        }
    }

    /** Overloads are told apart by their number of arguments only, the exact number first, and never all dropped. */
    private fun bestArity(
        functions: List<ScalaFunction>,
        arity: Int?,
    ): List<ScalaFunction> {
        arity ?: return functions
        return functions
            .filter { it.arity == arity }
            .ifEmpty { functions.filter { it.accepts(arity) } }
            .ifEmpty { functions }
    }

    /**
     * What the argument list [args] is given to: the callee of a call, or the class of `new C(…)`, `extends C(…)`,
     * `@C(…)`.
     */
    private fun calledBy(args: PsiElement?): List<PsiElement> {
        val call = args?.parent
        if (call is ScalaCall) {
            return applied(call.callee)
                ?.let { callee ->
                    targets(callee).ifEmpty {
                        val copiedClass = copied(callee)
                        listOfNotNull(copiedClass)
                    }
                }
                .orEmpty()
        }
        return generateSequence(args?.prevSibling) { it.prevSibling }
            .firstNotNullOfOrNull { it as? ScalaType }
            ?.let(::targets)
            .orEmpty()
    }

    private fun choose(
        found: List<ScalaNamed>,
        arity: Int?,
        extractor: Boolean = false,
    ): List<PsiElement> {
        val classes = found.filterIsInstance<ScalaClass>()
        if (classes.isNotEmpty()) return chooseClass(classes, arity, extractor)
        val functions = found.filterIsInstance<ScalaFunction>()
        return bestArity(functions, arity) + found.filter { it !is ScalaFunction }
    }

    /**
     * A value names the object; `C(…)` its `apply`, `case C(…)` its `unapply`, and the class when the object writes
     * none.
     */
    private fun chooseClass(
        classes: List<ScalaClass>,
        arity: Int?,
        extractor: Boolean,
    ): List<PsiElement> {
        val objects = classes.filter { it.isObject }
        val others = classes - objects.toSet()
        val method = when {
            arity != null -> "apply"
            extractor -> "unapply"
            else -> return objects.ifEmpty { others }
        }
        val written = objects
            .flatMap { members(it, method) }
            .filterIsInstance<ScalaFunction>()
        return bestArity(written, arity)
            .ifEmpty { others }
            .ifEmpty { objects }
    }

    /** `x.copy(name = …)` and `copy(name = …)`: the case class whose parameters are copied. */
    private fun copied(callee: PsiElement): ScalaClass? {
        return when {
            callee is ScalaRef && callee.name == COPY -> enclosingClass(callee)
            callee is ScalaMember && callee.name == COPY -> typeOf(callee.qualifier)
            else -> null
        }?.takeIf { it.isCase }
    }

    /** What [scope] declares under [name] for its part [child]. */
    private fun declared(
        scope: PsiElement,
        child: PsiElement,
        name: String,
    ): List<ScalaNamed> {
        val type = scope.node.elementType
        return when {
            type == E.TEMPLATE_BODY -> {
                val selves = selfNames(scope)
                named(selves, name).ifEmpty { templateMembers(scope, name) }
            }
            scope is PsiFile || type == E.PACKAGE -> {
                val declarations = ScalaScopes.declarations(scope)
                named(declarations, name)
            }
            type == E.BLOCK || type == E.INJECTION -> {
                val declarations = ScalaScopes.declarations(scope)
                named(declarations, name).filter { declaredBefore(it, child) }
            }
            type == E.CASE_CLAUSE -> {
                val others = scope
                    .children
                    .filter { it != child }
                val variables = patternVariables(others)
                named(variables, name)
            }
            type == E.FOR -> {
                val generators = scope
                    .children
                    .takeWhile { it != child }
                    .filter { it.isA(E.GENERATOR) }
                val variables = patternVariables(generators)
                named(variables, name)
            }
            type in PARAMETER_OWNERS -> {
                val parameters = ScalaScopes.parameters(scope)
                named(parameters, name)
            }
            else -> emptyList()
        }
    }

    /** In a block a `val` is visible after its declaration; functions and classes are visible everywhere. */
    private fun declaredBefore(
        declaration: ScalaNamed,
        child: PsiElement,
    ): Boolean {
        return declaration !is ScalaVariable || declaration.textOffset < child.textRange.startOffset
    }

    private fun enclosingClass(e: PsiElement): ScalaClass? {
        return PsiTreeUtil.getParentOfType(e, ScalaClass::class.java)
    }

    /** What the imports of [scope] written before [child] bring in under [name], the nearest import first. */
    private fun imported(
        scope: PsiElement,
        child: PsiElement,
        name: String,
    ): List<ScalaNamed> {
        if (scope !is PsiFile && scope.node.elementType !in STATEMENT_LISTS) return emptyList()
        return scope
            .children
            .takeWhile { it != child }
            .filter { it.isA(E.IMPORT) }
            .asReversed()
            .flatMap { it.children.filterIsInstance<ScalaImportExpr>().asReversed() }
            .firstNotNullOfOrNull { importedBy(it, name).ifEmpty { null } }
            .orEmpty()
    }

    private fun importedBy(
        import: ScalaImportExpr,
        name: String,
    ): List<ScalaNamed> {
        val single = import.single
        if (single != null) {
            val importedName = import.alias ?: single.name
            return targets(single)
                .filterIsInstance<ScalaNamed>()
                .takeIf { importedName == name }
                .orEmpty()
        }
        val selectors = import.selectors
        val explicit = selectors.firstOrNull { it.importedName == name }
        if (explicit != null) return targets(explicit).filterIsInstance<ScalaNamed>()
        val wildcard = import.isWildcard || selectors.any { it.isWildcard }
        if (!wildcard || selectors.any { it.name == name }) return emptyList()
        return membersOfPath(import.prefix, name)
    }

    /** Declarations called [name] at the top of [packageName] in the project of [place], in path order. */
    private fun inPackage(
        place: PsiElement,
        packageName: PackageName,
        name: String,
    ): List<ScalaNamed> {
        return INDEX
            .psiFiles(
                place.project,
                name,
                ScalaProject.scopeOf(place),
            )
            .flatMap(ScalaFiles::topLevel)
            .filter { it.packageName == packageName && it.declaration.name == name }
            .map { it.declaration }
    }

    private fun isTerm(d: ScalaNamed): Boolean {
        return d !is ScalaTypeAlias && d !is ScalaTypeParam && !(d is ScalaClass && d.isTrait)
    }

    private fun isType(d: ScalaNamed): Boolean {
        return d is ScalaTypeAlias || d is ScalaTypeParam || (d is ScalaClass && !d.isObject)
    }

    private fun lexical(
        place: PsiElement,
        name: String,
        accepted: (ScalaNamed) -> Boolean,
    ): List<ScalaNamed> {
        return generateSequence(place) { it.parent }
            .takeWhile { it !is PsiFile }
            .firstNotNullOfOrNull { child -> visible(child.parent, child, name, accepted).ifEmpty { null } }
            .orEmpty()
    }

    /** The declarations called [name] of the nearest scope that has some [accepted] ones. */
    private fun lookup(
        place: PsiElement,
        name: String,
        accepted: (ScalaNamed) -> Boolean,
    ): List<ScalaNamed> {
        return lexical(place, name, accepted).ifEmpty {
            ScalaFiles
                .visiblePackages(place)
                .firstNotNullOfOrNull { inPackage(place, it, name).filter(accepted).ifEmpty { null } }
                .orEmpty()
        }
    }

    /** [name] in what [path] denotes: a member of its object or value, else the qualified name `path.name`. */
    private fun membersOfPath(
        path: PsiElement?,
        name: String,
    ): List<ScalaNamed> {
        path ?: return emptyList()
        val ofValue = typeOf(path)
            ?.let { members(it, name) }
            .orEmpty()
        return ofValue.ifEmpty { pathText(path)?.let { qualified(path, PackageName(it).child(name)) }.orEmpty() }
    }

    private fun named(
        declarations: List<ScalaNamed>,
        name: String,
    ): List<ScalaNamed> {
        return declarations.filter { it.name == name }
    }

    private fun parametersOf(target: PsiElement): List<ScalaVariable> {
        return when (target) {
            is ScalaClass -> target.params
            is ScalaEnumCase -> target.params
            is ScalaFunction -> target.params
            else -> emptyList()
        }
    }

    /** The parents found in the project, the last one written first (it wins in the linearization). */
    private fun parents(cls: ScalaClass): List<ScalaClass> {
        return cls
            .superTypes
            .mapNotNull(::classOfType)
            .asReversed()
    }

    private fun pathText(path: PsiElement): String? {
        return path
            .text
            .filterNot(Char::isWhitespace)
            .takeIf { text -> text.all { it.isLetterOrDigit() || it in "._$`" } }
            ?.removePrefix("_root_.")
    }

    private fun patternVariables(holders: List<PsiElement>): List<ScalaNamed> {
        return holders
            .flatMap { holder -> (listOf(holder) + holder.children).filter { it.isA(E.PATTERN) } }
            .flatMap(ScalaScopes::patternVariables)
    }

    /** Declarations of that qualified name; the first package may be relative to an enclosing one. */
    private fun qualified(
        place: PsiElement,
        qualifiedName: QualifiedName,
    ): List<ScalaNamed> {
        val name = unquoted(qualifiedName.name)
        val owner = PackageName(qualifiedName.owner.value.replace("`", ""))
        val relative = ScalaFiles
            .visiblePackages(place)
            .filterNot { it.isRoot }
            .map { it.child(owner.value).asPackage() }
        val owners = listOf(owner) + relative
        return owners
            .firstNotNullOfOrNull { inPackage(place, it, name).ifEmpty { null } }
            .orEmpty()
    }

    /** The expression whose type [e] needs first: `a` for `a.b`, `a()` and `(a)`. The references keep the results. */
    private fun receiver(e: PsiElement): PsiElement? {
        return when {
            e is ScalaCall -> e.callee
            e is ScalaMember -> e.qualifier
            e.isA(E.PAREN) -> e.children.singleOrNull()
            e.isA(E.TYPE_APPLY) -> e.firstChild
            else -> null
        }
    }

    /** The written result type; without one, the value when its own type is written (`= new C(…)`). */
    private fun resultClass(function: ScalaFunction): ScalaClass? {
        val written = function.resultType
        return if (written == null) typeOf(function.body) else classOfType(written)
    }

    private fun selfNames(body: PsiElement): List<ScalaNamed> {
        return body
            .children
            .filter { it.isA(E.SELF_TYPE) }
            .flatMap { it.children.filterIsInstance<ScalaVariable>() }
    }

    private fun targets(e: PsiElement): List<PsiElement> {
        return (e.reference as? PsiPolyVariantReference)
            ?.multiResolve(false)
            ?.mapNotNull { it.element }
            .orEmpty()
    }

    /** Members of the template that owns [body]: a class, an anonymous class or a given. */
    private fun templateMembers(
        body: PsiElement,
        name: String,
    ): List<ScalaNamed> {
        val owner = body.parent
        if (owner is ScalaClass) return members(owner, name)
        val declarations = ScalaScopes.declarations(body)
        return named(declarations, name).ifEmpty {
            owner
                ?.children
                .orEmpty()
                .filterIsInstance<ScalaType>()
                .mapNotNull(::classOfType)
                .firstNotNullOfOrNull { members(it, name).ifEmpty { null } }
                .orEmpty()
        }
    }

    /** `f(a)`, `f(a)(b)`, `C(a)`, `obj(a)`: the calls beyond the parameter lists of what is called go to `apply`. */
    private fun typeOfCall(call: ScalaCall): ScalaClass? {
        val calls = generateSequence(
            call,
        ) { applied(it.callee) as? ScalaCall }.toList()
        val root = applied(calls.last().callee) ?: return null
        val isName = (root is ScalaRef && !root.isThis && !root.isSuper) || root is ScalaMember
        if (!isName) {
            val type = typeOf(root)
            return afterApply(type, calls.size)
        }
        return targets(root).firstNotNullOfOrNull { applyTo(it, calls.size) }
    }

    private fun typeOfExpression(e: PsiElement): ScalaClass? {
        return when {
            e is ScalaRef && e.isThis -> enclosingClass(e)
            e is ScalaRef && e.isSuper -> enclosingClass(e)?.let(::parents)?.firstOrNull()
            e is ScalaMember && e.isThis -> {
                val inner = enclosingClass(e)
                generateSequence(inner, ::enclosingClass).firstOrNull { it.name == e.qualifier?.text }
            }
            e is ScalaRef || e is ScalaMember -> targets(e).firstNotNullOfOrNull(::typeOfTarget)
            e is ScalaCall -> typeOfCall(e)
            e.isA(E.NEW) -> {
                val type = e
                    .children
                    .firstOrNull { it is ScalaType }
                classOfType(type)
            }
            e.isA(E.ASCRIPTION) -> classOfType(e.lastChild)
            e.isA(E.TYPE_APPLY) -> typeOf(e.firstChild)
            e.isA(E.PAREN) -> {
                val inner = e
                    .children
                    .singleOrNull()
                typeOf(inner)
            }
            e.isA(E.BLOCK) -> {
                val last = e
                    .children
                    .lastOrNull()
                typeOf(last)
            }
            else -> null
        }
    }

    private fun valueClass(variable: ScalaVariable): ScalaClass? {
        if (variable.isSelf) return variable.containingClass
        val written = variable.declaredType
        return if (written == null) typeOf(variable.initializer) else classOfType(written)
    }

    /** `a.b.c` read as a value: `a` by its name, then members. */
    private fun valuePath(
        place: PsiElement,
        path: List<String>,
    ): List<ScalaNamed> {
        val first = path.first()
        val roots = lookup(place, first, ::isTerm)
        return path
            .drop(1)
            .fold(
                roots,
            ) { owners, segment -> owners.mapNotNull(::typeOfTarget).flatMap { members(it, segment) } }
    }

    private fun visible(
        scope: PsiElement,
        child: PsiElement,
        name: String,
        accepted: (ScalaNamed) -> Boolean,
    ): List<ScalaNamed> {
        return declared(scope, child, name)
            .filter(accepted)
            .ifEmpty { imported(scope, child, name).filter(accepted) }
    }
}

/** What statements declare in their scope. */
object ScalaScopes {
    private val DECLARATIONS = Key.create<CachedValue<List<ScalaNamed>>>("lite.scala.declarations")

    fun declarations(container: PsiElement): List<ScalaNamed> {
        return CachedValuesManager.getCachedValue(
            container,
            DECLARATIONS,
        ) {
            val found = container
                .children
                .flatMap(::declared)
            val dependency = container.containingFile ?: container
            CachedValueProvider.Result.create(found, dependency)
        }
    }

    fun declared(statement: PsiElement): List<ScalaNamed> {
        return when {
            statement.isA(E.VAL_DECL) -> variablesOf(statement)
            statement.isA(E.EXTENSION) -> extensionMethods(statement)
            statement is ScalaClass
                || statement is ScalaEnumCase
                || statement is ScalaFunction
                || statement is ScalaGiven
                || statement is ScalaTypeAlias -> listOf(statement)
            else -> emptyList()
        }
    }

    /** Parameters and type parameters of a function, class, lambda, given, extension, enum case or type alias. */
    fun parameters(owner: PsiElement): List<ScalaNamed> {
        return owner
            .children
            .filter { it.isA(E.PARAMS) || it.isA(E.TYPE_PARAMS) }
            .flatMap { it.children.filterIsInstance<ScalaNamed>() }
    }

    fun patternVariables(pattern: PsiElement): List<ScalaVariable> {
        return PsiTreeUtil
            .findChildrenOfType(pattern, ScalaVariable::class.java)
            .toList()
    }

    private fun extensionMethods(extension: PsiElement): List<ScalaFunction> {
        return (
            extension.children.toList()
            + extension.children.filter { it.isA(E.BLOCK) }.flatMap { it.children.toList() }
        )
            .filterIsInstance<ScalaFunction>()
    }

    private fun variablesOf(declaration: PsiElement): List<ScalaVariable> {
        return declaration
            .children
            .flatMap { child ->
                when {
                    child is ScalaVariable -> listOf(child)
                    child.isA(E.PATTERN) -> patternVariables(child)
                    else -> emptyList()
                }
            }
    }
}

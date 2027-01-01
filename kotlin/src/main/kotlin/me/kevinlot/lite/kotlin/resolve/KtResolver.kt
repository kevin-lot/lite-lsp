package me.kevinlot.lite.kotlin.resolve

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiMember
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiPackage
import com.intellij.psi.PsiTypeParameter
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.MethodSignatureUtil
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.TypeHierarchy
import me.kevinlot.lite.kotlin.KtFile
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.parser.KtElementTypes as E
import me.kevinlot.lite.kotlin.psi.KtClass
import me.kevinlot.lite.kotlin.psi.KtDestructuringEntry
import me.kevinlot.lite.kotlin.psi.KtElement
import me.kevinlot.lite.kotlin.psi.KtEnumEntry
import me.kevinlot.lite.kotlin.psi.KtFunction
import me.kevinlot.lite.kotlin.psi.KtImportDirective
import me.kevinlot.lite.kotlin.psi.KtNameReferenceExpression
import me.kevinlot.lite.kotlin.psi.KtNamedDeclaration
import me.kevinlot.lite.kotlin.psi.KtObjectDeclaration
import me.kevinlot.lite.kotlin.psi.KtPackageDirective
import me.kevinlot.lite.kotlin.psi.KtParameter
import me.kevinlot.lite.kotlin.psi.KtProperty
import me.kevinlot.lite.kotlin.psi.KtTypeAlias
import me.kevinlot.lite.kotlin.psi.KtTypeParameter
import me.kevinlot.lite.kotlin.psi.compactPath
import me.kevinlot.lite.kotlin.types.KtTy
import me.kevinlot.lite.kotlin.types.KtTypes

/** What a qualifier denotes: a package or a declaration whose nested/static members can be named. */
sealed class Namespace {
    data class Decl(
        val element: PsiElement,
    ) : Namespace()

    data class Pkg(
        val name: PackageName,
    ) : Namespace()
}

/**
 * Kotlin name resolution: locals, lambdas, members, supertypes, extensions, imports, Java classes. doc/languages.md has
 * limits. Overloads: by count, then by types ([KtOverloads]). An `is` check narrows a value ([KtSmartCasts]).
 */
object KtResolver {
    private val GUARD = RecursionGuard(48)
    private val TYPE_ARGUMENTS = Regex("<.*>")
    private val ASSIGNMENTS = setOf("%=", "*=", "+=", "-=", "/=", "=")
    private val COMPONENT_N = Regex("component\\d+")
    private val QUALIFIED = setOf(
        E.DOT_QUALIFIED_EXPRESSION,
        E.SAFE_ACCESS_EXPRESSION,
    )
    private val RESOLVE_KEY = Key.create<CachedValue<List<PsiElement>>>("lite.kt.resolve")
    private val IMPORTS_KEY = Key.create<CachedValue<Imports>>("lite.kt.imports")

    private val ALIAS_GUARD = RecursionGuard()

    private val FUNCTION_VALUES = setOf(
        E.CALLABLE_REFERENCE_EXPRESSION,
        E.FUN,
        E.LAMBDA_EXPRESSION,
    )

    /** `f(x = 1)`, `@Tag(x = 1)` and `: Base(x = 1)` all take named arguments. */
    private val ARGUMENT_OWNERS = setOf(
        E.ANNOTATION_ENTRY,
        E.CALL_EXPRESSION,
        E.SUPER_TYPE_CALL_ENTRY,
    )

    /** `ref = x`, `a.ref = x`, `a?.ref += x`. */
    fun isAssigned(ref: PsiElement): Boolean {
        val isSelector = ref.parent?.node?.elementType in QUALIFIED && ref.parent.lastChild == ref
        val target = if (isSelector) ref.parent else ref
        val assignment = target.parent as? KtElement ?: return false
        return assignment.node.elementType == E.BINARY_EXPRESSION
            && assignment.firstChild == target
            && assignment.child(E.OPERATION_REFERENCE)?.text in ASSIGNMENTS
    }

    /** Call position, or `::name` (a callable reference names functions too). */
    fun isCall(ref: PsiElement): Boolean {
        return isCallee(ref) || isReferenced(ref)
    }

    /**
     * Scopes from [place] outward: block locals, lambda parameters, receivers, `for`/`catch`/`when` variables,
     * parameters, members. Then the file: top level, imports, same package. Then the library.
     */
    fun lexical(
        name: String,
        place: PsiElement,
        call: Boolean,
        typeOnly: Boolean,
    ): List<PsiElement> {
        var prev: PsiElement = place
        var cur: PsiElement? = place.parent
        var libraryExtensions: List<PsiElement> = emptyList()

        // `run` of the file wins over the one that the library has for the `this` around, a value `run` does not
        fun orLibrary(found: List<PsiElement>): List<PsiElement> {
            if (libraryExtensions.isEmpty()) return found
            return found
                .filter { !isExtension(it) && (!call || isCallable(it, place)) }
                .ifEmpty { libraryExtensions }
        }
        while (cur != null) {
            val found: List<PsiElement> = when {
                cur is KtFile -> {
                    return orLibrary(fileScope(
                        cur,
                        name,
                        call,
                        typeOnly,
                        place,
                    ))
                        .ifEmpty { defaultImports(name, call, typeOnly, place) }
                }
                typeOnly -> typeScope(cur, prev, name)
                else -> valueScope(cur, prev, name, call, place)
            }
            val isLibrary = found.all { it is PsiMethod && KtJava.extensionReceiver(it) != null }
            if (!isLibrary) return orLibrary(found)
            libraryExtensions = libraryExtensions.ifEmpty { found }
            prev = cur
            cur = cur.parent
        }
        return libraryExtensions
    }

    /** Members reachable through a namespace (no instance needed). */
    fun namespaceMember(
        ns: Namespace,
        name: String,
        place: PsiElement,
        call: Boolean,
    ): List<PsiElement> {
        return when (ns) {
            is Namespace.Pkg -> {
                val fq = ns
                    .name
                    .child(name)
                val cls = KtJava.findClass(place, fq)
                val pkg = KtJava.findPackage(place, fq.asPackage())
                (
                    KtFiles.topLevelInPackage(place, ns.name, name)
                    + listOfNotNull(cls)
                    + KtJava.facadeFunctions(place, listOf(ns.name), name)
                    + KtJava.facadeProperties(place, listOf(ns.name), name)
                    + listOfNotNull(pkg)
                )
            }
            is Namespace.Decl -> {
                when (val d = ns.element) {
                    is KtClass -> nested(d.body, name) + companionMembers(d, name, call)
                    is KtObjectDeclaration -> declarationsIn(d.body, name, call)
                    is KtTypeAlias -> {
                        KtTypes
                            .typeOf(d.typeReference)
                            .declaration
                            ?.let { namespaceMember(Namespace.Decl(it), name, place, call) }
                            .orEmpty()
                    }
                    is PsiClass -> KtJava.staticMembers(d, name)
                    else -> emptyList()
                }
            }
        }
    }

    /** A receiver that names a package, a class or an object (`kotlin.math.max`, `Color.RED`, `Foo.create()`). */
    fun namespaceOf(receiver: PsiElement): List<Namespace> {
        return when (receiver.node.elementType) {
            E.DOT_QUALIFIED_EXPRESSION -> qualifiedNamespace(receiver)
            E.REFERENCE_EXPRESSION -> {
                val ref = receiver as KtNameReferenceExpression
                val name = ref
                    .referencedName
                    .orEmpty()
                val targets = resolve(ref)
                val decls = targets
                    .filter { isTypeLike(it) || it is PsiPackage }
                    .map { namespaceFor(it) }
                when {
                    decls.isNotEmpty() -> decls
                    targets.isNotEmpty() -> emptyList() // a value
                    isPackage(ref, PackageName(name)) -> listOf(Namespace.Pkg(PackageName(name)))
                    else -> emptyList()
                }
            }
            else -> emptyList()
        }
    }

    /** `receiver.ref`, `receiver?.ref(...)`, `Receiver::ref` -> receiver expression. */
    fun receiverOf(e: PsiElement): PsiElement? {
        val selector = if (e is KtNameReferenceExpression && isCallee(e)) e.parent else e
        val q = selector.parent ?: return null
        return when (q.node.elementType) {
            E.DOT_QUALIFIED_EXPRESSION,
            E.SAFE_ACCESS_EXPRESSION,
            E.CALLABLE_REFERENCE_EXPRESSION -> {
                q
                    .children
                    .firstOrNull { it is KtElement }
                    ?.takeIf { it != selector }
            }
            else -> null
        }
    }

    fun resolve(ref: KtNameReferenceExpression): List<PsiElement> {
        return GUARD.run(
            emptyList(),
        ) { KtFiles.cachedNonRecursive(
            ref,
            RESOLVE_KEY,
            emptyList(),
        ) { doResolve(ref).distinct() } }
    }

    /** Declarations an import path names: top-level Kotlin, Java class, nested/companion member, facade function. */
    fun resolveImportPath(
        place: PsiElement,
        fq: QualifiedName,
    ): List<PsiElement> {
        val pkg = fq.owner
        val last = fq.name
        val out = mutableListOf<PsiElement>()
        out += KtFiles.topLevelInPackage(place, pkg, last)
        KtJava
            .findClass(place, fq)
            ?.let { out += it }
        if (out.isEmpty()) {
            KtJava
                .findClass(place, pkg.asQualifiedName())
                ?.let { out += namespaceMember(
                    Namespace.Decl(it),
                    last,
                    place,
                    call = false,
                ) }
            out += KtJava.facadeFunctions(place, listOf(pkg), last)
            out += KtJava.facadeProperties(place, listOf(pkg), last)
            out += kotlinClassNamespace(place, pkg.asQualifiedName())
                .flatMap { namespaceMember(it, last, place, call = false) }
        }
        return out
    }

    /** Members of an instance of [ty]: own, inherited, then extension functions in scope. */
    fun typeMembers(
        ty: KtTy,
        name: String,
        call: Boolean,
        place: PsiElement,
    ): List<PsiElement> {
        val own = mutableListOf<PsiElement>()
        collectMembers(ty, name, call, place, HashSet(), own)
        if (own.isNotEmpty()) return own
        return extensions(ty, name, call, place)
    }

    /** For calls: functions, classes (constructors) and function-typed properties; otherwise anything but functions. */
    private fun accepts(
        e: PsiElement,
        call: Boolean,
    ): Boolean {
        if (call) return e !is KtEnumEntry
        return e !is KtFunction && !(e is PsiMethod && e.parameterList.parametersCount > 0)
    }

    private fun blockScope(
        block: PsiElement,
        prev: PsiElement,
        name: String,
        call: Boolean,
    ): List<PsiElement> {
        val stmts = block.children
        val idx = stmts
            .indexOf(prev)
            .takeIf { it >= 0 }
            ?: stmts.size
        for (i in idx - 1 downTo 0) {
            val s = stmts[i]
            if (s is KtNamedDeclaration && s.name == name && accepts(s, call)) return listOf(s)
            if (s.node.elementType == E.DESTRUCTURING_DECLARATION) {
                s
                    .children
                    .firstOrNull { it is KtDestructuringEntry && it.name == name }
                    ?.let { return listOf(it) }
            }
        }
        return emptyList()
    }

    private fun calleeOf(call: PsiElement): KtNameReferenceExpression? {
        if (call is PsiFile) return null
        if (call.node.elementType == E.CALL_EXPRESSION) return call.firstChild as? KtNameReferenceExpression
        val type = PsiTreeUtil
            .findChildrenOfAnyType(call, false, PsiElement::class.java)
            .firstOrNull { it.node?.elementType == E.USER_TYPE }
        return type?.children?.lastOrNull { it is KtNameReferenceExpression } as? KtNameReferenceExpression
    }

    private fun classScope(
        cls: KtClass,
        prev: PsiElement,
        name: String,
        call: Boolean,
        place: PsiElement,
    ): List<PsiElement> {
        cls
            .typeParameters
            .filter { it.name == name }
            .takeIf { it.isNotEmpty() }
            ?.let { return it }
        // Constructor parameters are visible in initializers and property initializers.
        if (prev.node.elementType == E.CLASS_BODY || prev.node.elementType == E.SUPER_TYPE_LIST) {
            val inInit = PsiTreeUtil.getParentOfType(
                place,
                KtFunction::class.java,
                true,
                KtClass::class.java,
            ) == null
            if (inInit)
                cls
                    .primaryConstructorParameters
                    .filter { it.name == name }
                    .takeIf { it.isNotEmpty() }
                    ?.let { return it }
        }
        val ownParameters = cls
            .typeParameters
            .map { KtTy.Param(it) }
        val self = KtTy.Cls(cls, ownParameters)
        typeMembers(self, name, call, place)
            .takeIf { it.isNotEmpty() }
            ?.let { return it }
        return nested(cls.body, name) + companionMembers(cls, name, call)
    }

    private fun collectMembers(
        ty: KtTy,
        name: String,
        call: Boolean,
        place: PsiElement,
        seen: MutableSet<PsiElement>,
        out: MutableList<PsiElement>,
    ) {
        val decl = ty.declaration ?: return
        if (!seen.add(decl)) return
        out += ownMembers(decl, name, call, place)
        // IntelliJ already looked in the supertypes of a Java class
        if (out.isNotEmpty() || decl is PsiClass) return
        ty
            .supertypes()
            .forEach { collectMembers(it, name, call, place, seen, out) }
        if (out.isNotEmpty() || decl is KtTypeParameter) return
        // everything extends Any
        KtJava
            .findClass(place, QualifiedName("java.lang.Object"))
            ?.let { out += KtJava.inheritedMembers(it, name, call) }
    }

    private fun companionMembers(
        cls: KtClass,
        name: String,
        call: Boolean,
    ): List<PsiElement> {
        return cls
            .body
            ?.childrenOf<KtObjectDeclaration>()
            ?.filter { it.isCompanion }
            ?.flatMap { declarationsIn(it.body, name, call) }
            .orEmpty()
    }

    private fun declarationsIn(
        body: KtElement?,
        name: String,
        call: Boolean,
    ): List<PsiElement> {
        return body
            ?.children
            .orEmpty()
            .filter { it is KtNamedDeclaration && it.name == name && accepts(it, call) }
    }

    private fun defaultImports(
        name: String,
        call: Boolean,
        typeOnly: Boolean,
        place: PsiElement,
    ): List<PsiElement> {
        KtFiles
            .defaultPackagesWithSources(place)
            .flatMap { KtFiles.topLevelInPackage(place, it, name) }
            .takeIf { it.isNotEmpty() }
            ?.let { return it }
        KtJava
            .builtin(place, name)
            ?.let { return listOf(it) }
        KtJava.DEFAULT_PACKAGES
            .firstNotNullOfOrNull { KtJava.findClass(place, it.child(name)) }
            ?.let { return listOf(it) }
        if (typeOnly) return emptyList()
        return KtJava.facadeFunctions(place, KtJava.DEFAULT_PACKAGES, name)
    }

    private fun directiveSegment(ref: KtNameReferenceExpression): List<PsiElement>? {
        val directive = PsiTreeUtil.getParentOfType(
            ref,
            KtImportDirective::class.java,
            KtPackageDirective::class.java,
        )
            ?: return null
        if (ref.parent.node.elementType == E.IMPORT_ALIAS) return null
        val prefix = pathPrefix(directive, ref)
        if (directive is KtPackageDirective) {
            val pkg = KtJava.findPackage(ref, prefix.asPackage())
            return listOfNotNull(pkg)
        }
        val import = directive as KtImportDirective
        val isLast = prefix == import.importedPath && !import.isAllUnder
        if (isLast) return resolveImportPath(ref, prefix)
        val target = KtJava.findClass(ref, prefix) ?: KtJava.findPackage(ref, prefix.asPackage())
        return listOfNotNull(target)
    }

    private fun doResolve(ref: KtNameReferenceExpression): List<PsiElement> {
        val name = ref.referencedName ?: return emptyList()
        val parent = ref.parent ?: return emptyList()
        directiveSegment(ref)?.let { return it }
        KtCatalog
            .resolve(ref, name)
            ?.let { return it }
        if (parent.node.elementType == E.VALUE_ARGUMENT_NAME) return namedArgument(ref, name)
        if (parent.node.elementType == E.USER_TYPE) {
            val qualifier = parent
                .children
                .firstOrNull { it.node.elementType == E.USER_TYPE }
            if (qualifier != null) {
                return userTypeNamespaces(qualifier)
                    .flatMap { namespaceMember(it, name, ref, call = false) }
                    .filter { isTypeLike(it) }
            }
            return lexical(name, ref, call = false, typeOnly = true)
        }
        val receiver = receiverOf(ref)

        fun find(call: Boolean): List<PsiElement> {
            return if (receiver == null) lexical(name, ref, call, typeOnly = false) else memberOf(
                receiver,
                name,
                call,
                ref,
            )
        }
        // `::name` names a function, else a property
        val found = find(isCall(ref)).ifEmpty { if (isReferenced(ref)) find(call = false) else emptyList() }
        val chosen = filterOverloads(found, ref)
        return withoutOverridden(chosen)
    }

    /** `String` for `fun String.f()` and `val String.f`, and for a call of `f: String.() -> Unit`. */
    private fun extendedType(
        decl: PsiElement,
        call: Boolean,
    ): PsiElement? {
        val written = when (decl) {
            is KtFunction -> return decl.receiverTypeReference
            is KtParameter -> decl.typeReference
            is KtProperty -> {
                decl
                    .receiverTypeReference
                    ?.let { return it }
                decl.typeReference
            }
            else -> null
        }
        if (!call) return null
        val receiver = functionType(written)?.child(E.TYPE) as? KtElement
        return receiver?.child(E.TYPE_REFERENCE)
    }

    /** Extension functions/properties whose receiver is [ty] or one of its supertypes. */
    private fun extensions(
        ty: KtTy,
        name: String,
        call: Boolean,
        place: PsiElement,
    ): List<PsiElement> {
        if (!ty.isKnown) return emptyList()
        val value = TypeHierarchy(ty)
        val file = place.containingFile as? KtFile
        // `import a.go as run`: the declaration has another name
        val imported = file
            ?.let { imports(it).named[name] }
            .orEmpty()
        val near = listOfNotNull(file?.let { KtFiles.packageName(it) }) + starImports(place)

        fun inSources(found: List<PsiElement>): List<PsiElement> {
            return found.filter { decl ->
                val receiverRef = extendedType(decl, call) ?: return@filter false
                accepts(decl, call) && KtTypes.typeOf(receiverRef).fit(value).isCertain
            }
        }

        // Compiled stdlib/libraries: `CollectionsKt.map(Iterable, Function1)`.
        fun inLibraries(
            packages: List<PackageName>,
            declared: String,
        ): List<PsiElement> {
            val found = if (call) {
                KtJava.facadeFunctions(place, packages, declared)
            } else {
                KtJava.facadeProperties(place, packages, declared)
            }
            return found.filter { m ->
                val receiver = (m as? PsiMethod)?.let { KtJava.extensionReceiver(it) } ?: return@filter false
                KtTypes
                    .parameterType(receiver.type, m)
                    .fit(value)
                    .isCertain
            }
        }
        return extensionsAround(place, name, call)
            .map { inSources(it) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
            .ifEmpty { inSources(imported.flatMap { importedSources(place, it, call) }) }
            .ifEmpty { imported.flatMap { inLibraries(listOf(it.owner), it.name) } }
            .ifEmpty { inSources(near.flatMap { KtFiles.topLevelInPackage(place, it, name) }) }
            .ifEmpty { inLibraries(
                KtJava.DEFAULT_PACKAGES + starImports(place),
                name,
            ) }
            // the code can miss an import
            .ifEmpty { inSources(KtFiles.topLevelNamed(place, name)) }
    }

    /** What the blocks, the classes and the implicit receivers around [place] declare as [name], the nearest first. */
    private fun extensionsAround(
        place: PsiElement,
        name: String,
        call: Boolean,
    ): Sequence<List<PsiElement>> {
        return generateSequence(place) { it.parent }
            .takeWhile { it !is PsiFile }
            .flatMap { scope ->
                if (scope.node.elementType == E.BLOCK) {
                    return@flatMap sequenceOf(scope.children.filter { it is KtNamedDeclaration && it.name == name })
                }
                // of a function or of a lambda
                val parameters = ((scope as? KtElement)?.child(E.VALUE_PARAMETER_LIST) as? KtElement)
                    ?.childrenOf<KtParameter>()
                    .orEmpty()
                    .filter { it.name == name }
                val self = KtTypes.receiverOf(scope) ?: return@flatMap sequenceOf(parameters)
                val members = TypeHierarchy(self)
                    .types
                    .asSequence()
                    .mapNotNull { it.declaration }
                    .map { ownMembers(it, name, call, place) }
                val companion = (scope as? KtClass)
                    ?.let { companionMembers(it, name, call) }
                    .orEmpty()
                sequenceOf(parameters) + members + sequenceOf(companion)
            }
    }

    private fun fileScope(
        file: KtFile,
        name: String,
        call: Boolean,
        typeOnly: Boolean,
        place: PsiElement,
    ): List<PsiElement> {
        fun ok(e: PsiElement): Boolean {
            if (typeOnly) return isTypeLike(e)
            return accepts(e, call)
        }
        KtFiles
            .topLevel(file)
            .filter { it.name == name && ok(it) }
            .takeIf { it.isNotEmpty() }
            ?.let { return it }
        val imports = imports(file)
        // In a type position only classes count: `import kotlin.collections.List` must not pick the `List(size) {}`
        // factory.
        imports
            .named[name]
            .orEmpty()
            .flatMap { resolveImportPath(place, it) }
            .filter { !typeOnly || isTypeLike(it) }
            .takeIf { it.isNotEmpty() }
            ?.let { return it }
        val pkg = KtFiles.packageName(file)
        KtFiles
            .topLevelInPackage(file, pkg, name)
            .filter { ok(it) }
            .takeIf { it.isNotEmpty() }
            ?.let { return it }
        val fq = pkg.child(name)
        KtJava
            .findClass(place, fq)
            ?.let { return listOf(it) }
        return imports
            .star
            .flatMap { fq ->
                KtJava
                    .findClass(place, fq)
                    ?.let { namespaceMember(Namespace.Decl(it), name, place, call) }
                    ?: namespaceMember(
                        Namespace.Pkg(fq.asPackage()),
                        name,
                        place,
                        call,
                    )
            }
            .filter {
                when {
                    it !is PsiMethod -> ok(it)
                    typeOnly -> false
                    // without its receiver, the property of a library is only the same name
                    else -> call || !isExtension(it)
                }
            }
    }

    /**
     * Keeps the overloads whose parameter count accepts the call's argument count (all if none does), then the best by
     * argument types.
     */
    private fun filterOverloads(
        targets: List<PsiElement>,
        ref: KtNameReferenceExpression,
    ): List<PsiElement> {
        if (targets.size < 2 || ref.parent?.node?.elementType != E.CALL_EXPRESSION) return targets
        val call = ref.parent as KtElement
        val args = (
            (call.child(E.VALUE_ARGUMENT_LIST)?.children.orEmpty().count { it.node.elementType == E.VALUE_ARGUMENT })
            + call.childrenOf(E.LAMBDA_ARGUMENT).size
        )
        val fitting = targets.filter { t ->
            when (t) {
                is KtFunction -> {
                    val ps = t.valueParameters
                    val required = ps.count { p -> p.child(T.ASSIGN) == null } // no default value
                    args in required..ps.size || ps.any { it.hasModifier(T.kw("vararg")) }
                }
                is PsiMethod -> {
                    t.parameterList.parametersCount == args ||
                        t.isVarArgs ||
                        // extension facade functions take the receiver as first parameter
                        t.parameterList.parametersCount == args + 1
                }
                else -> true
            }
        }
        val candidates = fitting.ifEmpty { targets }
        return KtOverloads.byArgumentTypes(candidates, call)
    }

    /** `() -> Unit` of `(() -> Unit)?` or of a type alias, not the one of `List<() -> Unit>`. */
    private fun functionType(type: PsiElement?): KtElement? {
        return when (type?.node?.elementType) {
            E.FUNCTION_TYPE -> type as? KtElement
            E.NULLABLE_TYPE,
            E.TYPE_REFERENCE -> type.children.firstNotNullOfOrNull { functionType(it) }
            E.USER_TYPE -> {
                val name = type.children.lastOrNull() as? KtNameReferenceExpression
                val alias = name
                    ?.let { resolve(it) }
                    ?.firstOrNull() as? KtTypeAlias
                ALIAS_GUARD.run(
                    null,
                ) { functionType(alias?.typeReference) }
            }
            else -> null
        }
    }

    private fun hasInvoke(
        value: KtNamedDeclaration,
        place: PsiElement,
    ): Boolean {
        // `class A(val invoke: A)` has no end
        if (value.name == "invoke") return false
        val type = KtTypes.valueType(value)
        return typeMembers(type, "invoke", call = true, place).isNotEmpty()
    }

    /** The sources that the import of [path] names: of its package, or of its object. */
    private fun importedSources(
        place: PsiElement,
        path: QualifiedName,
        call: Boolean,
    ): List<PsiElement> {
        val members = kotlinClassNamespace(place, path.owner.asQualifiedName())
            .flatMap { namespaceMember(it, path.name, place, call) }
        return KtFiles.topLevelInPackage(place, path.owner, path.name) + members
    }

    private fun imports(file: KtFile): Imports {
        return KtFiles.cached(
            file,
            IMPORTS_KEY,
        ) {
            val directives = file
                .children
                .firstOrNull { it.node.elementType == E.IMPORT_LIST }
                ?.children
                .orEmpty()
                .filterIsInstance<KtImportDirective>()
            val (star, named) = directives.partition { it.isAllUnder }
            val bound = named.mapNotNull { d -> d.importedPath?.let { path -> (d.aliasName ?: path.name) to path } }
            val byName = bound.groupBy(
                { (name, _) -> name },
                { (_, path) -> path },
            )
            val starPaths = star.mapNotNull { it.importedPath }
            Imports(byName, starPaths)
        }
    }

    /** Whether `f()` can call [e]: a class has a constructor, and a value can hold a function or an `invoke`. */
    private fun isCallable(
        e: PsiElement,
        place: PsiElement,
    ): Boolean {
        return when (e) {
            is KtClass,
            is KtFunction,
            is KtTypeAlias,
            is PsiClass,
            is PsiMethod -> true
            is KtParameter -> functionType(e.typeReference) != null || hasInvoke(e, place)
            is KtProperty -> {
                functionType(e.typeReference) != null
                    || e.initializer?.node?.elementType in FUNCTION_VALUES
                    || hasInvoke(e, place)
            }
            else -> false
        }
    }

    /** `f` in `f(x)`. */
    private fun isCallee(ref: PsiElement): Boolean {
        return ref.parent?.node?.elementType == E.CALL_EXPRESSION && ref.parent.firstChild == ref
    }

    private fun isExtension(e: PsiElement): Boolean {
        return when (e) {
            is KtFunction -> e.receiverTypeReference != null
            is KtProperty -> e.receiverTypeReference != null
            is PsiMethod -> KtJava.extensionReceiver(e) != null
            else -> false
        }
    }

    private fun isPackage(
        place: PsiElement,
        name: PackageName,
    ): Boolean {
        return KtJava.findPackage(place, name) != null || KtFiles.filesInPackage(place, name).isNotEmpty()
    }

    /** `name` in `a::name`. */
    private fun isReferenced(ref: PsiElement): Boolean {
        return ref.parent?.node?.elementType == E.CALLABLE_REFERENCE_EXPRESSION && ref.parent.lastChild == ref
    }

    private fun isTypeLike(e: PsiElement): Boolean {
        return e is KtClass || e is KtObjectDeclaration || e is KtTypeAlias || e is KtTypeParameter || e is PsiClass
    }

    /** `com.foo.Outer` written in Kotlin sources, for `import com.foo.Outer.Inner`. */
    private fun kotlinClassNamespace(
        place: PsiElement,
        fq: QualifiedName,
    ): List<Namespace> {
        return KtFiles
            .topLevelInPackage(place, fq.owner, fq.name)
            .filter { isTypeLike(it) }
            .map { Namespace.Decl(it) }
    }

    private fun lambdaScope(
        literal: KtElement,
        name: String,
        call: Boolean,
        place: PsiElement,
    ): List<PsiElement> {
        val params = (literal.child(E.VALUE_PARAMETER_LIST) as? KtElement)
            ?.children
            .orEmpty()
        params
            .firstOrNull { it is KtParameter && it.name == name }
            ?.let { return listOf(it) }
        params
            .flatMap { p -> PsiTreeUtil.findChildrenOfType(p, KtDestructuringEntry::class.java) }
            .firstOrNull { it.name == name }
            ?.let { return listOf(it) }
        if (name == "it" && params.isEmpty()) return listOf(literal)
        // Implicit receiver: `x.apply { name }`, `with(x) { name }`
        val receiver = KtTypes.lambdaThis(literal) ?: return emptyList()
        return typeMembers(receiver, name, call, place)
    }

    private fun loopVariables(
        loop: KtElement,
        name: String,
    ): List<PsiElement> {
        val param = loop.child(E.VALUE_PARAMETER) as? KtParameter
        if (param?.name == name) return listOf(param)
        val inParameter = PsiTreeUtil
            .findChildrenOfType(param, KtDestructuringEntry::class.java)
            .filter { it.name == name }
        val inLoop = loop
            .children
            .filter { it.node.elementType == E.DESTRUCTURING_DECLARATION }
            .flatMap { d -> d.children.filter { it is KtDestructuringEntry && it.name == name } }
        return inParameter + inLoop
    }

    private fun memberOf(
        receiver: PsiElement,
        name: String,
        call: Boolean,
        place: PsiElement,
    ): List<PsiElement> {
        val namespaces = namespaceOf(receiver)

        fun ofNamespaces(): List<PsiElement> {
            return namespaces.flatMap { namespaceMember(it, name, place, call) }
        }

        fun ofValues(): List<PsiElement> {
            return receiverTypes(receiver, namespaces, place).flatMap { typeMembers(it, name, call, place) }
        }
        // `A::f` is the member `f` of the values of `A`, before the one of its companion
        if (isReferenced(place)) return ofValues().ifEmpty(::ofNamespaces)
        return ofNamespaces().ifEmpty(::ofValues)
    }

    private fun namedArgument(
        ref: KtNameReferenceExpression,
        name: String,
    ): List<PsiElement> {
        val call = PsiTreeUtil.findFirstParent(
            ref,
        ) { it is PsiFile || it.node?.elementType in ARGUMENT_OWNERS }
            ?: return emptyList()
        val callee = calleeOf(call) ?: return emptyList()
        return resolve(callee).flatMap { t ->
            when (t) {
                is KtFunction -> t.valueParameters.filter { it.name == name }
                is KtClass -> t.primaryConstructorParameters.filter { it.name == name }
                is PsiMethod -> t.parameterList.parameters.filter { it.name == name }
                else -> emptyList()
            }
        }
    }

    private fun namespaceFor(target: PsiElement): Namespace {
        return if (target is PsiPackage) Namespace.Pkg(PackageName(target.qualifiedName)) else Namespace.Decl(target)
    }

    private fun nested(
        body: KtElement?,
        name: String,
    ): List<PsiElement> {
        return body
            ?.children
            .orEmpty()
            .filter { (it is KtClass || it is KtObjectDeclaration || it is KtEnumEntry) && it.name == name }
    }

    private fun nestedTypes(
        decl: KtNamedDeclaration,
        prev: PsiElement,
        name: String,
    ): List<PsiElement> {
        return when {
            decl is KtObjectDeclaration -> nested(decl.body, name)
            // Nested classes are not visible from the class header (`class A : B()`): that would be circular.
            decl is KtClass && prev.node.elementType != E.SUPER_TYPE_LIST -> nested(decl.body, name) + supertypeNested(
                decl,
                name,
            )
            else -> emptyList()
        }
    }

    /** The members that the class or the object [decl] declares, or that the compiler makes for it. */
    private fun ownMembers(
        decl: PsiElement,
        name: String,
        call: Boolean,
        place: PsiElement,
    ): List<PsiElement> {
        return when (decl) {
            is KtClass -> {
                val declared = declarationsIn(decl.body, name, call)
                val properties = decl
                    .primaryConstructorParameters
                    .filter { it.isProperty && it.name == name }
                    .filter { !call || isReferenced(place) || (declared.isEmpty() && isCallable(it, place)) }
                // Generated members of data classes navigate to the class itself.
                val isGenerated = call
                    && decl.hasModifier(T.kw("data"))
                    && (name == "copy" || name.matches(COMPONENT_N))
                (declared + properties)
                    .ifEmpty { listOfNotNull(decl.takeIf { isGenerated }) }
            }
            is KtObjectDeclaration -> declarationsIn(decl.body, name, call)
            // what its class gives is not known
            is PsiTypeParameter -> emptyList()
            is PsiClass -> {
                // `(x as java.lang.Object).notify()`
                if (KtJava.isObject(decl)) {
                    KtJava.members(decl, name, call)
                } else {
                    KtJava.inheritedMembers(decl, name, call)
                }
            }
            else -> emptyList()
        }
    }

    /** `a.b.c` of an import/package path, up to and including [ref]. */
    private fun pathPrefix(
        directive: KtElement,
        ref: PsiElement,
    ): QualifiedName {
        val path = directive
            .children
            .firstOrNull { it.node.elementType == E.DOT_QUALIFIED_EXPRESSION || it is KtNameReferenceExpression }
            ?: return QualifiedName(ref.text)
        val text = path
            .text
            .substring(
                0,
                ref.textRange.endOffset - path.textRange.startOffset,
            )
        return QualifiedName(compactPath(text))
    }

    /** A loop over the parts, not a call for each: `a.b.c.…` of 3 000 parts overflowed the stack. */
    private fun qualifiedNamespace(receiver: PsiElement): List<Namespace> {
        val tails = ArrayDeque<KtNameReferenceExpression>()
        var head = receiver
        while (head.node.elementType == E.DOT_QUALIFIED_EXPRESSION) {
            val inner = head
                .children
                .filter { it is KtElement }
            head = inner.firstOrNull() ?: return emptyList()
            val tail = inner.getOrNull(1) as? KtNameReferenceExpression ?: return emptyList()
            tails.addFirst(tail)
        }
        var namespaces = namespaceOf(head)
        for (tail in tails) {
            if (namespaces.isEmpty()) return namespaces
            namespaces = namespaces.flatMap { typeLikeMembers(it, tail) }
        }
        return namespaces
    }

    private fun receiverTypes(
        receiver: PsiElement,
        namespaces: List<Namespace>,
        place: PsiElement,
    ): List<KtTy> {
        if (KtTypes.isSuper(receiver)) return KtTypes.superTypes(receiver)
        val cls = namespaces
            .filterIsInstance<Namespace.Decl>()
            .firstOrNull { isReferenced(place) }
            ?.element
        val type = when (cls) {
            null -> KtTypes.inferType(receiver)
            is KtTypeAlias -> KtTypes.typeOf(cls.typeReference)
            else -> KtTy.Cls(cls)
        }
        return listOf(type)
    }

    private fun starImports(place: PsiElement): List<PackageName> {
        return (place.containingFile as? KtFile)
            ?.let { file -> imports(file).star.map { it.asPackage() } }
            .orEmpty()
    }

    private fun supertypeNested(
        cls: KtClass,
        name: String,
    ): List<PsiElement> {
        return cls
            .superTypeReferences
            .flatMap { ref ->
                when (val d = KtTypes.typeOf(ref).declaration) {
                    is KtClass -> nested(d.body, name)
                    is PsiClass -> {
                        val inner = d.findInnerClassByName(name, true)
                        listOfNotNull(inner)
                    }
                    else -> emptyList()
                }
            }
    }

    /** The packages and types named [tail] in [ns]: the parts of a qualified namespace. */
    private fun typeLikeMembers(
        ns: Namespace,
        tail: KtNameReferenceExpression,
    ): List<Namespace> {
        val name = tail
            .referencedName
            .orEmpty()
        return namespaceMember(ns, name, tail, call = false).mapNotNull { t ->
            when {
                t is PsiPackage -> Namespace.Pkg(PackageName(t.qualifiedName))
                isTypeLike(t) -> Namespace.Decl(t)
                else -> null
            }
        }
    }

    private fun typeScope(
        cur: PsiElement,
        prev: PsiElement,
        name: String,
    ): List<PsiElement> {
        return when {
            cur is KtNamedDeclaration -> cur.typeParameters.filter { it.name == name } + nestedTypes(cur, prev, name)
            cur.node.elementType == E.BLOCK -> {
                cur
                    .children
                    .filter { (it is KtClass || it is KtTypeAlias) && it.name == name }
            }
            else -> emptyList()
        }
    }

    private fun userTypeNamespaces(userType: PsiElement): List<Namespace> {
        val ref = userType.children.lastOrNull { it is KtNameReferenceExpression } as? KtNameReferenceExpression
            ?: return emptyList()
        val name = ref.referencedName ?: return emptyList()
        val qualifier = userType
            .children
            .firstOrNull { it.node.elementType == E.USER_TYPE }
        val targets = if (qualifier == null) {
            lexical(name, ref, call = false, typeOnly = true)
        } else {
            userTypeNamespaces(qualifier).flatMap { namespaceMember(it, name, ref, call = false) }
        }
        return targets
            .filter { isTypeLike(it) }
            .map { Namespace.Decl(it) }
            .ifEmpty {
                val written = userType
                    .text
                    .replace(TYPE_ARGUMENTS, "")
                val pkg = PackageName(compactPath(written))
                if (isPackage(ref, pkg)) listOf(Namespace.Pkg(pkg)) else emptyList()
            }
    }

    private fun valueScope(
        cur: PsiElement,
        prev: PsiElement,
        name: String,
        call: Boolean,
        place: PsiElement,
    ): List<PsiElement> {
        val type = cur.node.elementType
        return when {
            type == E.BLOCK -> blockScope(cur, prev, name, call)
            type == E.FUNCTION_LITERAL -> lambdaScope(cur as KtElement, name, call, place)
            type == E.FOR && prev.node.elementType == E.BODY -> loopVariables(cur as KtElement, name)
            type == E.CATCH || type == E.SECONDARY_CONSTRUCTOR -> {
                (cur as KtElement)
                    .child(E.VALUE_PARAMETER_LIST)
                    ?.children
                    .orEmpty()
                    .filter { it is KtParameter && it.name == name }
            }
            type == E.WHEN -> cur.children.filter { it is KtProperty && it.name == name }
            cur is KtFunction -> {
                val receiverMembers = cur
                    .receiverTypeReference
                    ?.let {
                        val receiverType = KtTypes.typeOf(it)
                        typeMembers(receiverType, name, call, place)
                    }
                (
                    cur.valueParameters.filter { it.name == name }
                    + cur.typeParameters.filter { it.name == name }
                    + receiverMembers.orEmpty()
                )
            }
            cur is KtProperty && cur.receiverTypeReference != null && prev != cur.receiverTypeReference -> {
                val receiverType = KtTypes.typeOf(cur.receiverTypeReference)
                typeMembers(receiverType, name, call, place)
            }
            cur is KtClass -> classScope(cur, prev, name, call, place)
            cur is KtObjectDeclaration -> typeMembers(KtTy.Cls(cur), name, call, place)
            else -> emptyList()
        }
    }

    /** Java gives the methods of all the supertypes: the call goes to the nearest one. */
    private fun withoutOverridden(targets: List<PsiElement>): List<PsiElement> {
        val methods = targets.filterIsInstance<PsiMethod>()
        if (methods.size < 2) return targets
        return targets.filterNot { t -> t is PsiMethod && methods.any { it != t && MethodSignatureUtil.isSuperMethod(
            t,
            it,
        ) } }
    }

    /** Import table of a file: bound name -> imported paths, and the paths of the `.*` imports. */
    private class Imports(
        val named: Map<String, List<QualifiedName>>,
        val star: List<QualifiedName>,
    )
}

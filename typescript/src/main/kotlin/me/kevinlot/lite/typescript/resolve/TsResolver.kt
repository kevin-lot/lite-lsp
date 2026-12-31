package me.kevinlot.lite.typescript.resolve

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.util.indexing.DefaultFileTypeSpecificInputFilter
import com.intellij.util.indexing.ID
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import me.kevinlot.lite.core.LibraryOracle
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.LiteKeysIndex
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.typescript.JsFileType
import me.kevinlot.lite.typescript.TsFile
import me.kevinlot.lite.typescript.TsFileType
import me.kevinlot.lite.typescript.lexer.TsTokens as T
import me.kevinlot.lite.typescript.parser.TsElementTypes as E
import me.kevinlot.lite.typescript.psi.ModuleSpecifier
import me.kevinlot.lite.typescript.psi.TsClass
import me.kevinlot.lite.typescript.psi.TsElement
import me.kevinlot.lite.typescript.psi.TsModuleSpecifier
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import me.kevinlot.lite.typescript.psi.TsPropertyKey
import me.kevinlot.lite.typescript.psi.TsReferenceExpr
import me.kevinlot.lite.typescript.psi.TsShorthandProperty
import me.kevinlot.lite.typescript.psi.TsSpecifier

enum class Space {
    VALUE,
    TYPE,
    ANY,
}

/** Global names (script files, `declare global`, lib.d.ts) and ambient modules (`module:<name>`). */
class TsGlobalIndex : LiteKeysIndex<TsFile>(
    TsFileType,
    TsFile::class.java,
) {
    companion object {
        val KEY = ID.create<String, Void>("lite.ts.globals")
    }

    override fun getInputFilter(): DefaultFileTypeSpecificInputFilter {
        return DefaultFileTypeSpecificInputFilter(TsFileType, JsFileType)
    }

    override fun getName(): ID<String, Void> {
        return KEY
    }

    override fun getVersion(): Int {
        return 2
    }

    override fun keys(file: TsFile): Collection<String> {
        return TsGlobals.indexKeys(file)
    }
}

/** `const { key: local } = value`: the member `key` of `value`. */
class TsMemberKeyReference(
    element: TsPropertyKey,
) : LiteReference<TsPropertyKey>(
    element,
    { element.firstChild },
) {
    override fun resolveTargets(): List<PsiElement> {
        val pattern = element.parent?.parent ?: return emptyList()
        val patternTy = TsTypes.patternTy(pattern)
        return TsTypes
            .members(patternTy, element.text)
            .map { it.element }
    }
}

/** Module specifier → file (or `declare module` blocks). Not renamed with files. */
class TsModuleReference(
    element: TsModuleSpecifier,
) : PsiPolyVariantReferenceBase<TsModuleSpecifier>(
    element,
    TextRange(1, maxOf(1, element.textLength - 1)),
    true,
) {
    override fun handleElementRename(newElementName: String): PsiElement {
        return element
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val targets = TsModules.targets(element)
        return PsiElementResolveResult.createResults(targets)
    }
}

class TsNameReference(
    element: TsReferenceExpr,
) : LiteReference<TsReferenceExpr>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return TsResolver.resolve(element)
    }

    // A namespace (`import * as x`) and an Angular pipe have a name of their own: a rename of the file or of the class
    // keeps it. A QML document names a type without its extensions (`Form.ui.qml`).
    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String? {
        if (resolveTargets().any { hasOtherName(it, nameToken.text) }) return null
        return newName
            .substringBefore('.')
            .takeIf { nameToken.isA(T.IDENTIFIER) }
    }
}

/** `{ x }`: the variable `x`. */
class TsShorthandReference(
    element: TsShorthandProperty,
) : LiteReference<TsShorthandProperty>(
    element,
    { element.nameIdentifier },
) {
    /** The variable takes the new name, and the property keeps its own: `{ x: y }`. */
    override fun handleElementRename(newElementName: String): PsiElement {
        val property = element.name ?: return element
        if (resolveTargets().any { hasOtherName(it, property) }) return element
        return element.written(property, newElementName)
    }

    override fun resolveTargets(): List<PsiElement> {
        val name = element.name ?: return emptyList()
        return TsResolver.resolveName(
            name,
            element.parent ?: element,
            Space.VALUE,
        )
    }
}

object TsGlobals {
    private val GLOBALS = Key.create<CachedValue<Map<String, List<PsiElement>>>>("lite.ts.globals")

    private val INDEX = TsGlobalIndex()

    private val TYPES = Key.create<CachedValue<ConcurrentHashMap<String, Optional<PsiElement>>>>("lite.ts.globalTypes")

    fun ambientModules(
        from: PsiFile,
        spec: ModuleSpecifier,
    ): List<PsiElement> {
        return INDEX
            .psiFiles(
                from.project,
                "module:$spec",
                TsEnvironments.scopeOf(from),
            )
            .flatMap { f ->
                f
                    .children
                    .filter { it.node.elementType == E.AMBIENT_MODULE && (it as TsNamedDecl).name == spec.value }
            }
    }

    /** Declarations visible everywhere from [file]: all of a script, and `declare global` blocks of a module. */
    fun globalDecls(file: PsiFile): Map<String, List<PsiElement>> {
        return LiteCache.cached(
            file,
            GLOBALS,
            TsLibraryOracle,
        ) {
            val out = mutableMapOf<String, MutableList<PsiElement>>()

            fun add(m: Map<String, List<PsiElement>>) {
                m.forEach { (k, v) -> out.getOrPut(k) { mutableListOf() } += v }
            }
            if (!TsModules.isModule(file)) {
                val declarations = TsScopes.declarations(file)
                add(declarations)
            }
            globalBlocks(file).forEach {
                val declarations = TsScopes.declarations(it)
                add(declarations)
            }
            out
        }
    }

    // index keys: computed without caches (indexing PSI is a throwaway copy)
    fun indexKeys(file: TsFile): Collection<String> {
        val keys = HashSet<String>()
        val module = file
            .children
            .any { c ->
                val t = c.node.elementType
                t == E.IMPORT_DECLARATION
                    || t == E.IMPORT_EQUALS
                    || t == E.EXPORT_DECLARATION
                    || t == E.EXPORT_STAR
                    || t == E.EXPORT_ASSIGNMENT
                    || (c as? TsElement)?.hasModifier("export") == true
            }
        if (!module) {
            file
                .children
                .forEach { s -> TsScopes.declaredBy(s).forEach { (it as? TsNamedDecl)?.name?.let(keys::add) } }
        }
        file
            .children
            .filter { it.node.elementType == E.AMBIENT_MODULE }
            .forEach { s -> (s as TsNamedDecl).name?.let { keys += "module:$it" } }
        globalBlocks(file).forEach { b ->
            b
                .children
                .forEach { st -> TsScopes.declaredBy(st).forEach { (it as? TsNamedDecl)?.name?.let(keys::add) } }
        }
        return keys
    }

    fun lookup(
        name: String,
        place: PsiElement,
        space: Space,
    ): List<PsiElement> {
        return INDEX
            .psiFiles(
                place.project,
                name,
                TsEnvironments.scopeOf(place),
            )
            .flatMap { f -> globalDecls(f)[name].orEmpty() }
            .filter { TsScopes.matches(it, space) }
    }

    /** First global class/interface named [name] (`String`, `Array`, `Promise`…), memoized per file. */
    fun type(
        name: String,
        place: PsiElement,
    ): PsiElement? {
        val file = place.containingFile?.originalFile ?: return null
        val cache = CachedValuesManager.getCachedValue(
            file,
            TYPES,
        ) {
            val environments = TsEnvironments
                .getInstance(file.project)
                .modificationTracker
            CachedValueProvider.Result.create(
                ConcurrentHashMap(),
                PsiModificationTracker.MODIFICATION_COUNT,
                environments,
            )
        }
        cache[name]?.let { return it.orElse(null) }
        val found = lookup(name, place, Space.TYPE).firstOrNull { it is TsClass }
        cache[name] = Optional.ofNullable(found)
        return found
    }

    private fun globalBlocks(file: PsiFile): List<PsiElement> {
        return file
            .children
            .flatMap { s ->
                when (s.node.elementType) {
                    E.AMBIENT_MODULE -> {
                        (s as TsElement)
                            .child(E.MODULE_BLOCK)
                            ?.children
                            ?.filter { it.node.elementType == E.GLOBAL_DECLARATION }
                            ?.mapNotNull { (it as TsElement).child(E.MODULE_BLOCK) }
                            .orEmpty()
                    }
                    E.GLOBAL_DECLARATION -> {
                        val block = (s as TsElement).child(E.MODULE_BLOCK)
                        listOfNotNull(block)
                    }
                    else -> emptyList()
                }
            }
    }
}

/** Interpreter-like libraries never change during a session; the environment tracker invalidates them. */
object TsLibraryOracle : LibraryOracle {
    override fun tracker(e: PsiElement): ModificationTracker {
        return TsEnvironments
            .getInstance(e.project)
            .modificationTracker
    }
}

object TsResolver {
    private val GUARD = RecursionGuard(48)
    private val RESOLVE = Key.create<CachedValue<List<PsiElement>>>("lite.ts.resolve")

    /** Import bindings → what they import (declarations, or module files for `* as ns`). */
    fun follow(d: PsiElement): List<PsiElement> {
        return GUARD.run(
            emptyList(),
        ) {
            when (d.node?.elementType) {
                E.BINDING -> requiredMembers(d as TsNamedDecl)
                E.IMPORT_DEFAULT -> moduleOf(d.parent).orEmpty().flatMap { m ->
                    TsModules
                        .exports(m, "default")
                        .ifEmpty { listOf(m) }
                }
                E.IMPORT_EQUALS -> moduleOf(d) ?: (d as TsElement).child(E.REFERENCE)?.let {
                    resolve(it as TsReferenceExpr)
                }.orEmpty()
                E.IMPORT_NAMESPACE -> moduleOf(d.parent).orEmpty()

                E.IMPORT_SPECIFIER -> {
                    val s = d as TsSpecifier
                    s
                        .ref
                        ?.let { resolve(it) }
                        ?: s.sourceName?.let { n -> moduleOf(d.parent)?.flatMap { TsModules.exports(it, n) } }.orEmpty()
                }
                // CommonJS imports: `const m = require("x")`, `const { a } = require("x")`
                E.VARIABLE -> required(d as TsElement)?.let { m ->
                    TsModules
                        .exports(m, "default")
                        .ifEmpty { listOf(m) }
                }.orEmpty()
                else -> emptyList()
            }
        }
    }

    fun resolve(ref: TsReferenceExpr): List<PsiElement> {
        return GUARD.run(
            emptyList(),
        ) { LiteCache.cachedNonRecursive(
            ref,
            RESOLVE,
            TsLibraryOracle,
            emptyList(),
        ) { doResolve(ref).distinct() } }
    }

    /** Lexical scopes outwards, then globals; imports are followed to the declaration they bring in. */
    fun resolveName(
        name: String,
        place: PsiElement,
        space: Space,
    ): List<PsiElement> {
        var e: PsiElement? = place
        while (e != null) {
            // JavaScript embedded in another language (QML): the host knows the rest of the scope chain
            if (e is TsHostScope) return e.hostLookup(name, place)
            if (TsScopes.isScope(e)) {
                val found = TsScopes.declarations(e)[name]
                if (!found.isNullOrEmpty()) {
                    val followed = found.flatMap { d -> follow(d).ifEmpty { listOf(d) } }
                    val matching = followed.filter { TsScopes.matches(it, space) }
                    if (matching.isNotEmpty()) return matching
                    if (found.any { it is TsSpecifier || it.node.elementType == E.IMPORT_DEFAULT }) return followed
                }
            }
            if (e is PsiFile) break
            e = e.parent
        }
        return injected(name, place) ?: TsGlobals.lookup(name, place, space)
    }

    private fun doResolve(ref: TsReferenceExpr): List<PsiElement> {
        val name = ref.referencedName ?: return emptyList()
        val parent = ref.parent
        if (parent is TsSpecifier) {
            val decl = parent.parent as? TsElement ?: return emptyList()
            val from = decl.child(E.MODULE_SPECIFIER) as? TsModuleSpecifier
            return when {
                from != null -> TsModules.targets(from).flatMap { TsModules.exports(it, name) }
                parent.type == E.EXPORT_SPECIFIER -> resolveName(name, decl, Space.ANY)
                else -> emptyList()
            }
        }
        val q = ref.qualifier
        if (q != null) {
            val space = if (parent?.node?.elementType == E.TYPE_REFERENCE) Space.TYPE else Space.ANY
            val qualifierTy = TsTypes.exprTy(q)
            return TsTypes
                .members(qualifierTy, name)
                .map { it.element }
                .filter { TsScopes.matches(it, space) }
        }
        val space = spaceOf(ref)
        return resolveName(name, ref, space)
    }

    private fun injected(
        name: String,
        place: PsiElement,
    ): List<PsiElement>? {
        val host = InjectedLanguageManager
            .getInstance(place.project)
            .getInjectionHost(place)
            ?: return null
        return TsInjectionScope.EP
            .extensionList
            .firstNotNullOfOrNull { it.lookup(name, place, host) }
            ?.ifEmpty { null }
    }

    private fun moduleOf(decl: PsiElement?): List<PsiElement>? {
        return ((decl as? TsElement)?.child(E.MODULE_SPECIFIER) as? TsModuleSpecifier)?.let { TsModules.targets(it) }
    }

    /** The module of `require("x")` initializing [variable]. */
    private fun required(variable: TsElement): PsiElement? {
        val call = variable.initializer?.takeIf { it.node.elementType == E.CALL_EXPRESSION } as? TsElement
            ?: return null
        val spec = (call.child(E.ARGUMENT_LIST) as? TsElement)?.child(E.MODULE_SPECIFIER) as? TsModuleSpecifier
            ?: return null
        return TsModules
            .targets(spec)
            .firstOrNull()
    }

    /** `const { a } = require("x")`: the members of the module that [binding] takes. */
    private fun requiredMembers(binding: TsNamedDecl): List<PsiElement> {
        val pattern = binding
            .parent
            ?.takeIf { it.node.elementType == E.OBJECT_PATTERN }
            ?: return emptyList()
        val variable = pattern.parent as? TsElement ?: return emptyList()
        if (variable.type != E.VARIABLE || required(variable) == null) return emptyList()
        val patternTy = TsTypes.patternTy(pattern)
        return TsTypes
            .members(patternTy, binding.name ?: "")
            .map { TsTypes.declarationOf(it.element) }
    }

    /** `T` in a type is a type; `A` in `A.B` is a namespace inside a type, a value inside an expression. */
    private fun spaceOf(ref: TsReferenceExpr): Space {
        var top: PsiElement = ref
        while (top.parent is TsReferenceExpr) top = top.parent
        return when (top.parent?.node?.elementType) {
            E.IMPORT_EQUALS -> Space.ANY
            E.TYPE_REFERENCE -> if (top == ref) Space.TYPE else Space.ANY
            else -> Space.VALUE
        }
    }
}

/** Names declared directly in a scope (block, function, class type parameters…), not in nested scopes. */
object TsScopes {
    private val KEY = Key.create<CachedValue<Map<String, List<PsiElement>>>>("lite.ts.scope.decls")
    private val BLOCKS = setOf(E.BLOCK, E.MODULE_BLOCK)
    private val TYPE_PARAM_OWNERS = setOf(
        E.CLASS_DECLARATION,
        E.CLASS_EXPRESSION,
        E.INTERFACE_DECLARATION,
        E.TYPE_ALIAS,
        E.FUNCTION_TYPE,
        E.CONSTRUCTOR_TYPE,
        E.CALL_SIGNATURE,
        E.CONSTRUCT_SIGNATURE,
        E.MAPPED_TYPE,
    )
    private val STOP = TokenSet.orSet(E.FUNCTIONS, E.CLASSES)
    private val TYPE_DECLS = setOf(
        E.CLASS_DECLARATION,
        E.CLASS_EXPRESSION,
        E.INTERFACE_DECLARATION,
        E.TYPE_ALIAS,
        E.ENUM_DECLARATION,
        E.TYPE_PARAMETER,
        E.NAMESPACE_DECLARATION,
    )
    private val TYPE_ONLY = setOf(
        E.INTERFACE_DECLARATION,
        E.TYPE_ALIAS,
        E.TYPE_PARAMETER,
    )

    /** Names in a parameter or a destructuring pattern. */
    fun bindings(
        e: PsiElement,
        out: MutableList<PsiElement>,
    ) {
        if (e is TsNamedDecl && e.nameIdentifier != null && e.node.elementType != E.PROPERTY_ASSIGNMENT) {
            out += e
            if (e.node.elementType == E.BINDING) return
        }
        for (c in e.children) {
            when (c.node.elementType) {
                E.BINDING -> out += c
                E.OBJECT_PATTERN,
                E.ARRAY_PATTERN,
                E.PATTERN_PROPERTY -> bindings(c, out)
            }
        }
    }

    fun declarations(scope: PsiElement): Map<String, List<PsiElement>> {
        return LiteCache.cached(
            scope,
            KEY,
            TsLibraryOracle,
        ) {
            val out = mutableListOf<PsiElement>()
            val t = scope.node.elementType
            when {
                scope is PsiFile || t in BLOCKS -> {
                    scope
                        .children
                        .forEach { c ->
                            out += declaredBy(c)
                            hoistedVars(c, out)
                        }
                }
                t == E.SWITCH_STATEMENT -> {
                    scope
                        .children
                        .filter { it.node.elementType == E.CASE_CLAUSE }
                        .forEach { cc -> cc.children.forEach { out += declaredBy(it) } }
                }
                t == E.FOR_STATEMENT -> scope.children.forEach { out += declaredBy(it) }
                t == E.CATCH_CLAUSE -> (scope as TsElement).child(E.PARAMETER)?.let { bindings(it, out) }
                t == E.CONDITIONAL_TYPE -> inferred(scope, out)
                else -> {
                    (scope as? TsElement)
                        ?.typeParameters
                        ?.let { out += it }
                    (scope as? TsElement)
                        ?.child(E.TYPE_PARAMETER)
                        ?.let { out += it } // mapped type
                    (scope as? TsElement)
                        ?.child(E.PARAMETER_LIST)
                        ?.children
                        ?.forEach { p ->
                            if (p.node.elementType == E.PARAMETER) {
                                bindings(p, out)
                            }
                        }
                    // `function f() {}` / `class C {}` expressions see their own name
                    val isExpression = t == E.FUNCTION_EXPRESSION || t == E.CLASS_EXPRESSION
                    if (isExpression && (scope as TsNamedDecl).name != null) out += scope
                }
            }
            out.groupBy { (it as? TsNamedDecl)?.name ?: "" }
        }
    }

    /** What a statement declares in its scope. */
    fun declaredBy(statement: PsiElement): List<PsiElement> {
        return when (statement.node?.elementType) {
            E.FUNCTION_DECLARATION,
            E.CLASS_DECLARATION,
            E.INTERFACE_DECLARATION,
            E.TYPE_ALIAS,
            E.ENUM_DECLARATION,
            E.NAMESPACE_DECLARATION,
            E.IMPORT_EQUALS -> listOf(statement).filter { (it as TsNamedDecl).name != null }
            E.IMPORT_DECLARATION -> statement.children.filter { it is TsNamedDecl && it.name != null }
            E.VAR_STATEMENT -> {
                statement
                    .children
                    .filter { it.node.elementType == E.VARIABLE }
                    .flatMap { v ->
                        if ((v as TsNamedDecl).nameIdentifier != null) {
                            listOf(v)
                        } else {
                            mutableListOf<PsiElement>().also { bindings(v, it) }
                        }
                    }
            }
            else -> emptyList()
        }
    }

    fun isScope(e: PsiElement): Boolean {
        val t = e.node?.elementType ?: return false
        return e is PsiFile
            || t in BLOCKS
            || t in E.FUNCTIONS
            || t in TYPE_PARAM_OWNERS
            || t == E.FOR_STATEMENT
            || t == E.CATCH_CLAUSE
            || t == E.SWITCH_STATEMENT
            || t == E.CONDITIONAL_TYPE
    }

    fun matches(
        d: PsiElement,
        space: Space,
    ): Boolean {
        return when (space) {
            Space.ANY -> true
            Space.TYPE -> d.node?.elementType in TYPE_DECLS || d is PsiFile || d.node?.elementType == E.AMBIENT_MODULE
            Space.VALUE -> d.node?.elementType !in TYPE_ONLY
        }
    }

    /** `var` declared in nested statements belongs to the enclosing function/file. */
    private fun hoistedVars(
        e: PsiElement,
        out: MutableList<PsiElement>,
    ) {
        val t = e.node?.elementType ?: return
        if (t in STOP || t == E.VAR_STATEMENT) return
        for (c in e.children) {
            when {
                c.node.elementType == E.VAR_STATEMENT && c.firstChild?.node?.elementType == T.kw("var") -> {
                    out += declaredBy(c)
                }
                c is TsElement && c.node.elementType !in STOP -> hoistedVars(c, out)
            }
        }
    }

    private fun inferred(
        e: PsiElement,
        out: MutableList<PsiElement>,
    ) {
        for (c in e.children) {
            when (c.node.elementType) {
                E.CONDITIONAL_TYPE -> {}
                E.INFER_TYPE -> (c as TsElement).child(E.TYPE_PARAMETER)?.let { out += it }
                else -> inferred(c, out)
            }
        }
    }
}

/**
 * Whether [name] is a name that the code gives itself to [target], a file (`import * as x`) or a class: a rename keeps
 * it.
 */
private fun hasOtherName(
    target: PsiElement,
    name: String,
): Boolean {
    return target is TsFile || (target is TsClass && target.name != name)
}

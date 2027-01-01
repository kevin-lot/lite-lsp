package me.kevinlot.lite.rust.resolve

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import java.util.concurrent.ConcurrentHashMap
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.RsFile
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RS_PATS
import me.kevinlot.lite.rust.psi.RS_TYPES
import me.kevinlot.lite.rust.psi.RsFieldLookup
import me.kevinlot.lite.rust.psi.RsMethodCall
import me.kevinlot.lite.rust.psi.RsModDeclItem
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPatBinding
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.RsStructLiteralField
import me.kevinlot.lite.rust.psi.ancestor
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.children
import me.kevinlot.lite.rust.psi.descendants
import me.kevinlot.lite.rust.psi.elementType
import me.kevinlot.lite.rust.psi.selfParameter
import me.kevinlot.lite.rust.psi.traitPath
import me.kevinlot.lite.rust.types.RsTypes

private val ALL = setOf(Ns.TYPES, Ns.VALUES, Ns.MACROS)

private val TYPES = setOf(Ns.TYPES)
private val VALUES = setOf(Ns.VALUES)
private val MACROS = setOf(Ns.MACROS)

/** Rust namespaces: a name can denote a type/module, a value, or a macro. */
enum class Ns {
    TYPES,
    VALUES,
    MACROS,
}

/**
 * Name resolution: lexical scopes, modules, `use`, enum variants, `impl` items, extern crates and the std prelude. No
 * macro expansion, `cfg` or visibility, to stay light: when several candidates remain, all are returned.
 */
object NameResolver {
    private val INDEX_KEY = Key.create<CachedValue<ModIndex>>("lite.rs.index")

    private val PATH_KEY = Key.create<CachedValue<List<PsiElement>>>("lite.rs.path")
    private val SCOPE_KEY = Key.create<CachedValue<ConcurrentHashMap<String, List<PsiElement>>>>("lite.rs.scope")

    private val IMPLS_KEY = Key.create<CachedValue<List<PsiElement>>>("lite.rs.impls")

    private val PROJECT_IMPLS_KEY = Key.create<CachedValue<List<PsiElement>>>("lite.rs.projectImpls")

    private val LIB_IMPLS_KEY = Key.create<CachedValue<List<PsiElement>>>("lite.rs.libImpls")

    private val MACROS_KEY = Key.create<CachedValue<Map<String, List<RsNamedElement>>>>("lite.rs.macros")
    private val MEMBERS_KEY = Key.create<CachedValue<Map<String, List<RsNamedElement>>>>("lite.rs.members")

    private val SEARCH = ThreadLocal.withInitial { ModuleSearch() }

    // the scopes whose glob prefixes are being resolved, on this thread
    private val GLOB_PREFIXES = ThreadLocal.withInitial { HashSet<PsiElement>() }

    /** `derive_const` is the one of the standard library. */
    private val DERIVES = setOf("derive", "derive_const")

    private val GUARD = RecursionGuard()

    /** The associated types that [owner], a trait or an `impl`, has. */
    fun aliases(owner: PsiElement): List<RsNamedElement> {
        return owner
            .child(E.MEMBERS)
            ?.children(E.TYPE_ALIAS)
            .orEmpty()
            .filterIsInstance<RsNamedElement>()
    }

    /** Items of `impl Type` and `impl Trait for Type` blocks (plus trait defaults). */
    fun associated(
        type: PsiElement,
        name: String,
    ): List<PsiElement> {
        val typeName = (type as? RsNamedElement)?.name ?: return emptyList()
        return implsOf(type, typeName)
            .flatMap { impl ->
                impl
                    .child(E.MEMBERS)
                    ?.let { membersNamed(it, name) }
                    .orEmpty()
                    .ifEmpty { implementedTraits(impl).flatMap { traitMembers(it, name) } }
            }
            .ifEmpty { derivedTraits(type).flatMap { traitMembers(it, name) } }
    }

    fun bindings(
        pat: PsiElement?,
        name: String,
    ): List<PsiElement> {
        pat ?: return emptyList()
        val all = if (pat is RsPatBinding) {
            listOf(pat)
        } else {
            pat
                .descendants(E.PAT_BINDING)
                .filterIsInstance<RsPatBinding>()
        }
        return all.filter { it.name == name && resolvePatBinding(it).isEmpty() }
    }

    /** The traits that `#[derive(Clone, Debug)]` gives to [item]: a macro writes their `impl`. */
    fun derivedTraits(item: PsiElement): List<PsiElement> {
        return item
            .children(E.OUTER_ATTR)
            .flatMap { it.descendants(E.META_ITEM) }
            .filter { it.firstChild?.text in DERIVES }
            .flatMap { it.descendants(E.PATH).filterIsInstance<RsPath>() }
            .flatMap(::resolvePath)
            .filter { it.isA(E.TRAIT_ITEM) }
    }

    fun fieldName(field: PsiElement): String? {
        return when (field.elementType) {
            E.NAMED_FIELD_DECL -> (field as RsNamedElement).name
            E.TUPLE_FIELD_DECL -> field.parent?.takeIf {
                it.isA(E.TUPLE_FIELDS)
            }?.children(E.TUPLE_FIELD_DECL)?.indexOf(field)?.toString()
            else -> null
        }
    }

    fun fieldsOf(e: PsiElement): List<PsiElement> {
        return when (e.elementType) {
            E.STRUCT_ITEM,
            E.ENUM_VARIANT -> {
                e
                    .child(E.BLOCK_FIELDS)
                    ?.children(E.NAMED_FIELD_DECL)
                    ?: e.child(E.TUPLE_FIELDS)?.children(E.TUPLE_FIELD_DECL).orEmpty()
            }
            E.TYPE_ALIAS -> guarded { typeTargets(e).flatMap { fieldsOf(it) } }
            else -> emptyList()
        }
    }

    /** The functions [name] that [owner], a trait or an `impl`, has in its body. */
    fun functions(
        owner: PsiElement,
        name: String,
    ): List<PsiElement> {
        return traitMembers(owner, name).filter { it.isA(E.FUNCTION) }
    }

    /**
     * All impl blocks whose self type resolves to [type]. The part found in libraries is memoized for the session;
     * impls written in the project are memoized until the next edit.
     */
    fun implsOf(
        type: PsiElement,
        typeName: String = (type as RsNamedElement).name.orEmpty(),
    ): List<PsiElement> {
        fun matching(library: Boolean?): List<PsiElement> {
            return RsImplIndex
                .find(
                    typeName,
                    GlobalSearchScope.allScope(type.project),
                    library,
                )
                .filter { impl ->
                    val targets = typeTargets(impl)
                    targets.isEmpty() || type in targets
                }
        }
        if (!ModuleTree.isLibrary(type)) return ModuleTree.cached(
            type,
            IMPLS_KEY,
        ) { matching(library = null) }
        val lib = ModuleTree.cached(
            type,
            LIB_IMPLS_KEY,
        ) { matching(library = true) }
        return lib + ModuleTree.cachedUntilEdit(
            type,
            PROJECT_IMPLS_KEY,
        ) { matching(library = false) }
    }

    /** A trait without items, such as `Copy` or `Send`: the code often has no `impl` of it. */
    fun isMarker(trait: PsiElement): Boolean {
        return trait
            .child(E.MEMBERS)
            ?.children
            .orEmpty()
            .isEmpty()
    }

    /**
     * Walks scopes outward from [place]: blocks (bindings, local items), closures, match arms, `for`/`if let`/`while
     * let`, generic parameters, then the module, extern crates and prelude.
     */
    fun lexical(
        name: String,
        ns: Set<Ns>,
        place: PsiElement,
        itemsOnly: Boolean = false,
    ): List<PsiElement> {
        if (ns == MACROS) return macros(name, place)
        var values = Ns.VALUES in ns && !itemsOnly
        var prev: PsiElement = place
        var cur: PsiElement? = place.parent
        while (cur != null) {
            if (cur is RsFile) return moduleAndPrelude(cur, name, ns)
            val local: List<PsiElement> = when (cur.elementType) {
                E.BLOCK -> blockScope(cur, prev, name, ns, values)
                E.FOR_EXPR -> {
                    val pat = cur
                        .child(RS_PATS)
                        .takeIf { values && prev == cur.child(E.BLOCK) }
                    bindings(pat, name)
                }
                E.FUNCTION -> {
                    val params = cur
                        .child(E.VALUE_PARAMETER_LIST)
                        .takeIf { values && prev.isA(E.BLOCK) }
                    val found = paramBindings(params, name) + typeParams(cur, name)
                    // An inner function is an item: it does not see the bindings of the outer one
                    values = false
                    found
                }
                E.IF_EXPR,
                E.WHILE_EXPR -> {
                    val isInside = prev.isA(E.CONDITION) || prev == cur.child(E.BLOCK)
                    val cond = cur
                        .child(E.CONDITION)
                        .takeIf { values && isInside }
                    condBindings(cond, name, place)
                }
                E.IMPL_ITEM,
                E.TRAIT_ITEM,
                E.STRUCT_ITEM,
                E.ENUM_ITEM,
                E.TYPE_ALIAS -> typeParams(cur, name)
                E.LAMBDA_EXPR -> {
                    val params = cur
                        .child(E.VALUE_PARAMETER_LIST)
                        .takeIf { values && prev != it }
                    paramBindings(params, name)
                }
                E.MATCH_ARM -> {
                    val pat = cur
                        .child(RS_PATS)
                        .takeIf { values && prev != it }
                    bindings(pat, name)
                }
                E.MOD_ITEM -> return moduleAndPrelude(cur, name, ns)
                else -> emptyList()
            }
            if (local.isNotEmpty()) return local
            prev = cur
            cur = cur.parent
        }
        return emptyList()
    }

    /** `target::name` */
    fun member(
        target: PsiElement,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        if (target is RsFile) return moduleScope(target, name, ns)
        return when (target.elementType) {
            E.ENUM_ITEM -> variants(target, name).ifEmpty { associated(target, name) }
            E.MOD_ITEM -> moduleScope(target, name, ns)
            E.STRUCT_ITEM -> associated(target, name)
            E.TRAIT_ITEM -> traitMembers(target, name)
            E.TYPE_ALIAS -> {
                guarded { typeTargets(target).flatMap { member(it, name, ns) } }
                    .ifEmpty { associated(target, name) }
            }
            E.TYPE_PARAMETER -> RsBounds.traits(target).flatMap { inheritedMembers(it, name) }.distinct()
            else -> emptyList()
        }
    }

    /**
     * All that [name] means in module [mod] (items, imports, globs), memoized per module. During a glob prefix, globs
     * are left out, and the result is not memoized: else each prefix reads the next glob (web-sys has 1700).
     */
    fun moduleScope(
        mod: PsiElement,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        val memo = ModuleTree.cached(mod, SCOPE_KEY) { ConcurrentHashMap() }
        memo[name]?.let { return it }
        val hasGlobs = mod !in GLOB_PREFIXES.get()
        return SEARCH
            .get()
            .run(
                ModuleLookup(hasGlobs, mod, name),
                keep = { if (hasGlobs) memo[name] = it },
            ) { out ->
                val index = ModuleTree.cached(mod, INDEX_KEY) { indexOf(mod) }
                for (entry in index.byName[name].orEmpty()) collectEntry(entry, name, out)
                if (hasGlobs) for (glob in index.globs) useLookup(glob, name, out, mod)
            }
    }

    fun nsOf(path: RsPath): Set<Ns> {
        return when (path.parent.elementType) {
            E.MACRO_CALL -> MACROS
            E.PATH,
            E.PATH_TYPE,
            E.TRAIT_REF,
            E.TYPE_QUAL -> TYPES
            E.PATH_EXPR,
            E.PAT_TUPLE_STRUCT -> VALUES
            E.STRUCT_LITERAL,
            E.PAT_STRUCT -> TYPES
            E.USE_SPECK -> nsOfUsePath(path.parent)
            else -> ALL
        }
    }

    fun nsOfElement(e: PsiElement): Set<Ns> {
        if (e is RsFile) return TYPES
        return when (e.elementType) {
            E.ENUM_ITEM,
            E.TRAIT_ITEM,
            E.TYPE_ALIAS,
            E.MOD_ITEM,
            E.MOD_DECL_ITEM,
            E.TYPE_PARAMETER,
            E.TRAIT_ALIAS,
            E.EXTERN_CRATE_ITEM -> TYPES
            E.ENUM_VARIANT -> setOf(Ns.TYPES, Ns.VALUES)
            E.MACRO,
            E.MACRO_2 -> MACROS
            E.STRUCT_ITEM -> nsOfStruct(e)
            else -> VALUES
        }
    }

    /** Syntactic qualifier, or the enclosing `use a::{…}` prefix for the first segment inside a group. */
    fun qualifierOf(path: RsPath): RsPath? {
        path
            .qualifier
            ?.let { return it }
        if (path.child(T.COLON_COLON) != null || path.child(E.TYPE_QUAL) != null) return null
        var top: PsiElement = path
        while (top.parent is RsPath) top = top.parent
        val speck = top
            .parent
            ?.takeIf { it.isA(E.USE_SPECK) }
            ?: return null
        val group = speck
            .parent
            ?.takeIf { it.isA(E.USE_GROUP) }
            ?: return null
        return group.parent?.takeIf { it.isA(E.USE_SPECK) }?.child(E.PATH) as RsPath?
    }

    fun resolveField(lookup: RsFieldLookup): List<PsiElement> {
        return guarded { RsTypes.resolveField(lookup) }
    }

    fun resolveMethod(call: RsMethodCall): List<PsiElement> {
        return guarded { RsTypes.resolveMethod(call) }
    }

    /** `None`, `MAX`… in a pattern are references, not new bindings. */
    fun resolvePatBinding(binding: RsPatBinding): List<PsiElement> {
        return guarded {
            val name = binding.name ?: return@guarded emptyList()
            if (!name.first().isUpperCase() || binding.bindingMode != null) return@guarded emptyList()
            lexical(name, VALUES, binding, itemsOnly = true).filter { it.isA(E.CONSTANT) || isUnitItem(it) }
        }
    }

    fun resolvePath(path: RsPath): List<PsiElement> {
        return guarded {
            ModuleTree.cachedNonRecursive(
                path,
                PATH_KEY,
                emptyList(),
            ) {
                val ns = nsOf(path)
                resolvePathIn(path, ns)
            }
        }
    }

    fun resolveStructLiteralField(field: RsStructLiteralField): List<PsiElement> {
        return guarded {
            val name = field.nameElement?.text ?: return@guarded emptyList()
            val path = field.ancestor(E.STRUCT_LITERAL)?.child(E.PATH) as RsPath? ?: return@guarded emptyList()
            resolvePath(path)
                .flatMap { fieldsOf(it) }
                .filter { fieldName(it) == name }
        }
    }

    /** `Self` inside an impl/trait/struct/enum. */
    fun selfType(e: PsiElement): List<PsiElement> {
        val owner = e.ancestor(
            E.IMPL_ITEM,
            E.TRAIT_ITEM,
            E.STRUCT_ITEM,
            E.ENUM_ITEM,
        ) ?: return emptyList()
        if (owner.isA(E.IMPL_ITEM)) return typeTargets(owner)
        return listOf(owner)
    }

    fun traitMembers(
        trait: PsiElement,
        name: String,
    ): List<PsiElement> {
        return trait
            .child(E.MEMBERS)
            ?.let { membersNamed(it, name) }
            .orEmpty()
    }

    /** The items that the type child of [owner] names: a struct, an enum, a trait, an alias or a type parameter. */
    fun typeTargets(owner: PsiElement?): List<PsiElement> {
        val type = owner?.child(RS_TYPES) ?: return emptyList()
        return when (type.elementType) {
            E.PAREN_TYPE,
            E.REF_LIKE_TYPE -> typeTargets(type)
            E.PATH_TYPE -> (type.child(E.PATH) as RsPath?)?.let(::resolvePath).orEmpty()
            else -> emptyList()
        }
    }

    internal fun resolvePathIn(
        path: RsPath,
        ns: Set<Ns>,
    ): List<PsiElement> {
        val name = path.referenceName ?: return emptyList()
        val found = qualifierOf(path)?.let { qualified(it, name, ns) } ?: unqualified(path, name, ns)
        val distinct = found.distinct()
        return preferNs(distinct, ns)
    }

    private fun blockScope(
        block: PsiElement,
        prev: PsiElement,
        name: String,
        ns: Set<Ns>,
        values: Boolean,
    ): List<PsiElement> {
        val stmts = block.children
        if (values) {
            // Bindings of `let` statements *before* the current one, nearest first (shadowing).
            val idx = stmts
                .indexOf(prev)
                .takeIf { it >= 0 }
                ?: stmts.size
            for (i in idx - 1 downTo 0) {
                val s = stmts[i].takeIf { it.isA(E.LET_DECL) } ?: continue
                patBindings(s, name)
                    .takeIf { it.isNotEmpty() }
                    ?.let { return it.take(1) }
            }
        }
        // While the prefix of a glob is searched, the globs of the block would search it again.
        val globs = block.takeIf { it !in GLOB_PREFIXES.get() }
        val out = mutableListOf<PsiElement>()
        for (child in stmts) if (!child.isA(E.LET_DECL)) collectFromItem(child, name, ns, out, globs)
        return out
    }

    /** The name [speck], neither a group nor a glob, binds; null for `as _`. */
    private fun boundName(speck: PsiElement): String? {
        val path = speck.child(E.PATH) as RsPath? ?: return null
        val alias = speck.child(E.ALIAS)
        if (alias?.child(T.UNDERSCORE) != null) return null
        return alias
            ?.child(T.IDENT)
            ?.text
            ?: unaliasedName(path, path.referenceName)
    }

    /** What [entry] of a [ModIndex], bound to [name], denotes, into [out]. */
    private fun collectEntry(
        entry: PsiElement,
        name: String,
        out: MutableList<PsiElement>,
    ) {
        if (entry.isA(E.USE_SPECK)) return useLookup(entry, name, out, null)
        collectFromItem(entry, name, ALL, out, null)
    }

    /** The items of [child] named [name], into [out]; its globs too when [scope], the scope holding it, is given. */
    private fun collectFromItem(
        child: PsiElement,
        name: String,
        ns: Set<Ns>,
        out: MutableList<PsiElement>,
        scope: PsiElement?,
    ) {
        when (child.elementType) {
            E.EXTERN_CRATE_ITEM -> {
                if (externCrateName(child) != name) return
                val root = crateOf(child) ?: return
                if (child.child(T.kw("self")) != null) {
                    out += root
                    return
                }
                child
                    .child(T.IDENT)
                    ?.text
                    ?.let { ModuleTree.externCrate(root, it) }
                    ?.let { out += it }
            }
            E.FOREIGN_MOD_ITEM -> child.children.forEach { collectFromItem(it, name, ns, out, scope) }
            E.MOD_DECL_ITEM -> if ((child as RsModDeclItem).name == name) {
                out += (ModuleTree.resolveModDecl(child) ?: child)
            }
            E.PAT_BINDING -> {}
            E.USE_ITEM -> child.child(E.USE_SPECK)?.let { useLookup(it, name, out, scope) }
            else -> if ((child as? RsNamedElement)?.name == name) out += child
        }
    }

    /** The binding of the last `let` that ends before [place]: `if let Some(a) = x && let Some(b) = a`. */
    private fun condBindings(
        cond: PsiElement?,
        name: String,
        place: PsiElement,
    ): List<PsiElement> {
        return cond
            ?.descendants(E.LET_EXPR)
            .orEmpty()
            .filter { it.textRange.endOffset <= place.textRange.startOffset }
            .map { patBindings(it, name) }
            .lastOrNull { it.isNotEmpty() }
            .orEmpty()
    }

    private fun crateOf(e: PsiElement): RsFile? {
        return ModuleTree.crateRoot(e)
    }

    /** What a `use` finds in [target] for [name]: an enum gives its variants, but not its functions. */
    private fun exported(
        target: PsiElement,
        name: String,
    ): List<PsiElement> {
        return when {
            target is RsFile || target.isA(E.MOD_ITEM) -> moduleScope(target, name, ALL)
            target.isA(E.ENUM_ITEM) -> variants(target, name)
            target.isA(E.TRAIT_ITEM) -> traitMembers(target, name)
            else -> emptyList()
        }
    }

    /** The name an `extern crate` binds. */
    private fun externCrateName(item: PsiElement): String? {
        return item
            .child(E.ALIAS)
            ?.child(T.IDENT)
            ?.text
            ?: item.child(T.IDENT)?.text
    }

    /**
     * What [prefix], the prefix of a glob of [scope], denotes, [scope] giving its names without its globs meanwhile.
     */
    private fun globPrefix(
        scope: PsiElement,
        prefix: RsPath,
    ): List<PsiElement> {
        val prefixes = GLOB_PREFIXES.get()
        if (!prefixes.add(scope)) return resolvePathIn(prefix, TYPES)
        try {
            return resolvePathIn(prefix, TYPES)
        } finally {
            prefixes.remove(scope)
        }
    }

    private inline fun guarded(block: () -> List<PsiElement>): List<PsiElement> {
        return GUARD.run(emptyList(), block)
    }

    private fun implementedTraits(impl: PsiElement): List<PsiElement> {
        return impl
            .traitPath
            ?.let { resolvePathIn(it, TYPES) }
            .orEmpty()
            .filter { it.isA(E.TRAIT_ITEM) }
    }

    private fun indexOf(mod: PsiElement): ModIndex {
        val byName = HashMap<String, MutableList<PsiElement>>()
        val globs = mutableListOf<PsiElement>()

        fun add(
            name: String?,
            entry: PsiElement,
        ) {
            if (name != null) byName.getOrPut(name) { mutableListOf() } += entry
        }

        fun addUse(speck: PsiElement) {
            val group = speck.child(E.USE_GROUP)
            when {
                group != null -> group.children(E.USE_SPECK).forEach(::addUse)
                speck.child(T.STAR) != null -> globs += speck
                else -> {
                    val name = boundName(speck)
                    add(name, speck)
                }
            }
        }

        fun addItem(item: PsiElement) {
            when (item.elementType) {
                E.EXTERN_CRATE_ITEM -> {
                    val name = externCrateName(item)
                    add(name, item)
                }
                E.FOREIGN_MOD_ITEM -> item.children.forEach(::addItem)
                E.USE_ITEM -> item.child(E.USE_SPECK)?.let(::addUse)
                else -> add((item as? RsNamedElement)?.name, item)
            }
        }
        mod
            .children
            .forEach(::addItem)
        return ModIndex(byName, globs)
    }

    /** The members [name] of [trait], else those of the nearest supertraits that have some. */
    private fun inheritedMembers(
        trait: PsiElement,
        name: String,
    ): List<PsiElement> {
        return traitMembers(trait, name)
            .ifEmpty { LiteHierarchy.nearest(
                trait,
                RsBounds::traits,
            ) { traitMembers(it, name) } }
    }

    private fun isModulePosition(path: RsPath): Boolean {
        return path.parent is RsPath || path.ancestor(E.USE_ITEM) != null || path.parent.isA(E.VIS_RESTRICTION)
    }

    /** A struct or variant without fields, which a pattern names like a value. */
    private fun isUnitItem(item: PsiElement): Boolean {
        if (!item.isA(E.ENUM_VARIANT) && !item.isA(E.STRUCT_ITEM)) return false
        return item.child(E.BLOCK_FIELDS) == null && item.child(E.TUPLE_FIELDS) == null
    }

    /** Textual scope of `macro_rules!` first, then exported macros anywhere (dependencies, std). */
    private fun macros(
        name: String,
        place: PsiElement,
    ): List<PsiElement> {
        macrosByName(place.containingFile)[name]?.let { return it }
        val all = RsItemNameIndex
            .find(place, name)
            .filter { it.isA(E.MACRO) || it.isA(E.MACRO_2) }
        val root = crateOf(place)?.originalFile?.virtualFile?.parent?.path ?: return all
        val prefix = "$root/"
        val sameCrate = all.filter { it.containingFile.originalFile.virtualFile?.path?.startsWith(prefix) == true }
        return sameCrate.ifEmpty { all }
    }

    private fun macrosByName(file: PsiFile): Map<String, List<RsNamedElement>> {
        return ModuleTree.cached(
            file,
            MACROS_KEY,
        ) { file.descendants(E.MACRO).filterIsInstance<RsNamedElement>().groupBy { it.name.orEmpty() } }
    }

    private fun membersNamed(
        members: PsiElement,
        name: String,
    ): List<PsiElement> {
        val byName = ModuleTree.cached(
            members,
            MEMBERS_KEY,
        ) { members.children.filterIsInstance<RsNamedElement>().groupBy { it.name.orEmpty() } }
        return byName[name].orEmpty()
    }

    private fun moduleAndPrelude(
        mod: PsiElement,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        moduleScope(mod, name, ns)
            .takeIf { it.isNotEmpty() }
            ?.let { return it }
        val root = crateOf(mod) ?: return emptyList()
        ModuleTree
            .externCrate(root, name)
            ?.let { return listOf(it) }
        return renamedCrates(root, name).ifEmpty { prelude(root, name, ns) }
    }

    private fun nsOfStruct(struct: PsiElement): Set<Ns> {
        if (struct.child(E.BLOCK_FIELDS) == null) return setOf(Ns.TYPES, Ns.VALUES)
        return TYPES
    }

    private fun nsOfUsePath(speck: PsiElement): Set<Ns> {
        if (speck.child(E.USE_GROUP) != null || speck.child(T.STAR) != null) return TYPES
        return ALL
    }

    private fun paramBindings(
        params: PsiElement?,
        name: String,
    ): List<PsiElement> {
        return params
            ?.children(E.VALUE_PARAMETER)
            .orEmpty()
            .flatMap { patBindings(it, name) }
    }

    /** The bindings named [name] of the pattern of [owner]. */
    private fun patBindings(
        owner: PsiElement,
        name: String,
    ): List<PsiElement> {
        val pat = owner.child(RS_PATS)
        return bindings(pat, name)
    }

    private fun preferNs(
        found: List<PsiElement>,
        ns: Set<Ns>,
    ): List<PsiElement> {
        if (ns == ALL || found.size <= 1) return found
        val matching = found.filter { nsOfElement(it).any { n -> n in ns } }
        return matching.ifEmpty { found }
    }

    /** `std::prelude::rust_20xx::*` */
    private fun prelude(
        root: RsFile,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        val std = ModuleTree.externCrate(root, "std") ?: return emptyList()
        val edition = ModuleTree
            .edition(root)
            .preludeModule
        val module = moduleScope(std, "prelude", TYPES).flatMap { moduleScope(it, edition, TYPES) }
        return module.flatMap { moduleScope(it, name, ns) }
    }

    private fun qualified(
        qualifier: RsPath,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        return when (name) {
            "self" -> resolvePathIn(qualifier, TYPES)
            "super" -> resolvePathIn(qualifier, TYPES).mapNotNull { ModuleTree.parentOfMod(it) }
            else -> {
                val isImport = qualifier.ancestor(E.USE_ITEM) != null
                resolvePathIn(qualifier, TYPES).flatMap { if (isImport) exported(it, name) else member(it, name, ns) }
            }
        }
    }

    /** `extern crate a as b;` in the [root] of a crate gives the name `b` to all its modules. */
    private fun renamedCrates(
        root: RsFile,
        name: String,
    ): List<PsiElement> {
        val found = mutableListOf<PsiElement>()
        ModuleTree
            .cached(root, INDEX_KEY) { indexOf(root) }
            .byName[name]
            .orEmpty()
            .filter { it.isA(E.EXTERN_CRATE_ITEM) }
            .forEach { collectEntry(it, name, found) }
        return found
    }

    /** The type and const parameters named [name] of [owner]. */
    private fun typeParams(
        owner: PsiElement,
        name: String,
    ): List<PsiElement> {
        val list = owner.child(E.TYPE_PARAMETER_LIST) ?: return emptyList()
        val params = list.children(E.TYPE_PARAMETER) + list.children(E.CONST_PARAMETER)
        return params.filter { (it as RsNamedElement).name == name }
    }

    private fun unaliasedName(
        path: RsPath,
        ref: String?,
    ): String? {
        if (ref == "self") return qualifierOf(path)?.referenceName
        return ref
    }

    private fun unqualified(
        path: RsPath,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        val typeQual = path.child(E.TYPE_QUAL)
        return when {
            typeQual != null -> {
                val owner = typeQual
                    .traitPath
                    ?.let { resolvePathIn(it, TYPES) }
                    ?: typeTargets(typeQual)
                owner.flatMap { member(it, name, ns) }
            }
            path.child(T.COLON_COLON) != null -> {
                val crate = crateOf(path)?.let { ModuleTree.externCrate(it, name) }
                listOfNotNull(crate)
            }
            name == "crate" -> {
                val crate = crateOf(path)
                listOfNotNull(crate)
            }
            name == "super" -> {
                val mod = ModuleTree.containingMod(path)
                val parent = ModuleTree.parentOfMod(mod)
                listOfNotNull(parent)
            }
            name == "self" && isModulePosition(path) -> {
                val mod = ModuleTree.containingMod(path)
                listOf(mod)
            }
            name == "self" -> {
                val self = path
                    .ancestor(E.FUNCTION)
                    ?.selfParameter
                listOfNotNull(self)
            }
            name == "Self" -> selfType(path)
            else -> lexical(name, ns, path)
        }
    }

    private fun useLookup(
        speck: PsiElement,
        name: String,
        out: MutableList<PsiElement>,
        scope: PsiElement?,
    ) {
        val group = speck.child(E.USE_GROUP)
        when {
            group != null -> group.children(E.USE_SPECK).forEach { useLookup(it, name, out, scope) }
            speck.child(T.STAR) != null -> {
                if (scope == null) return
                // the `*` of `use a::{b, *}` is the one of `a`
                val prefix = generateSequence(
                    speck,
                ) { it.parent?.parent?.takeIf { outer -> outer.isA(E.USE_SPECK) } }
                    .firstNotNullOfOrNull { it.child(E.PATH) as RsPath? }
                    ?: return
                globPrefix(scope, prefix).forEach { out += exported(it, name) }
            }
            else -> {
                val path = speck.child(E.PATH) as RsPath? ?: return
                if (boundName(speck) == name) out += resolvePathIn(path, ALL)
            }
        }
    }

    private fun variants(
        enum: PsiElement,
        name: String,
    ): List<PsiElement> {
        return enum
            .child(E.ENUM_BODY)
            ?.children(E.ENUM_VARIANT)
            .orEmpty()
            .filter { (it as RsNamedElement).name == name }
    }

    /** The items and imports of a module by the name they bind, and its glob imports. */
    private class ModIndex(
        val byName: Map<String, List<PsiElement>>,
        val globs: List<PsiElement>,
    )
}

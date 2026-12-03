package me.kevinlot.lite.rust.resolve

import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.RsFile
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
import me.kevinlot.lite.rust.types.RsTypes
import me.kevinlot.lite.rust.psi.RsElementTypes as T

/** Rust namespaces: a name can denote a type/module, a value, or a macro. */
enum class Ns { TYPES, VALUES, MACROS }

private val ALL = setOf(Ns.TYPES, Ns.VALUES, Ns.MACROS)
private val TYPES = setOf(Ns.TYPES)
private val VALUES = setOf(Ns.VALUES)
private val MACROS = setOf(Ns.MACROS)

/**
 * Name resolution: lexical scopes, modules, `use` (groups, aliases, globs), enum variants,
 * associated items (through `impl` blocks), extern crates and the std prelude.
 *
 * Not modelled (on purpose, to stay light): macro expansion, `cfg` evaluation, visibility.
 * When several candidates remain (e.g. `#[cfg]` variants), all of them are returned.
 */
object NameResolver {
    // ---------------------------------------------------------------- entry points

    fun resolvePath(path: RsPath): List<PsiElement> {
        return guarded {
            ModuleTree.cachedNonRecursive(path, PATH_KEY, emptyList()) { resolvePathIn(path, nsOf(path)) }
        }
    }

    private val INDEX_KEY = com.intellij.openapi.util.Key.create<com.intellij.psi.util.CachedValue<ModIndex>>("lite.rs.index")
    private val PATH_KEY = com.intellij.openapi.util.Key.create<com.intellij.psi.util.CachedValue<List<PsiElement>>>("lite.rs.path")
    private val SCOPE_KEY = com.intellij.openapi.util.Key
        .create<com.intellij.psi.util.CachedValue<java.util.concurrent.ConcurrentHashMap<String, List<PsiElement>>>>("lite.rs.scope")

    fun resolveMethod(call: RsMethodCall): List<PsiElement> = guarded { RsTypes.resolveMethod(call) }

    fun resolveField(lookup: RsFieldLookup): List<PsiElement> = guarded { RsTypes.resolveField(lookup) }

    fun resolveStructLiteralField(field: RsStructLiteralField): List<PsiElement> {
        return guarded {
            val name = field.nameElement?.text ?: return@guarded emptyList()
            val path = field.ancestor(T.STRUCT_LITERAL)?.child(T.PATH) as RsPath? ?: return@guarded emptyList()
            resolvePath(path).flatMap { fieldsOf(it) }.filter { fieldName(it) == name }
        }
    }

    /** `None`, `MAX`… in a pattern are references, not new bindings. */
    fun resolvePatBinding(binding: RsPatBinding): List<PsiElement> {
        return guarded {
            val name = binding.name ?: return@guarded emptyList()
            if (!name.first().isUpperCase() || binding.bindingMode != null) return@guarded emptyList()
            lexical(name, VALUES, binding, itemsOnly = true).filter {
                it.isA(T.CONSTANT) ||
                    (
                        (
                            it.isA(T.ENUM_VARIANT) || it.isA(T.STRUCT_ITEM)
                        ) &&
                            it.child(T.BLOCK_FIELDS) == null &&
                            it.child(T.TUPLE_FIELDS) == null
                    )
            }
        }
    }

    // ---------------------------------------------------------------- paths

    fun nsOf(path: RsPath): Set<Ns> = when (path.parent.elementType) {
        T.MACRO_CALL -> MACROS
        T.PATH, T.PATH_TYPE, T.TRAIT_REF, T.TYPE_QUAL -> TYPES
        T.PATH_EXPR, T.PAT_TUPLE_STRUCT -> VALUES
        T.STRUCT_LITERAL, T.PAT_STRUCT -> TYPES
        T.USE_SPECK -> nsOfUsePath(path.parent)
        else -> ALL
    }

    private fun nsOfUsePath(speck: PsiElement): Set<Ns> {
        if (speck.child(T.USE_GROUP) != null || speck.child(T.MUL) != null) return TYPES
        return ALL
    }

    /** Syntactic qualifier, or the enclosing `use a::{…}` prefix for the first segment inside a group. */
    fun qualifierOf(path: RsPath): RsPath? {
        path.qualifier?.let { return it }
        if (path.child(T.COLONCOLON) != null || path.child(T.TYPE_QUAL) != null) return null
        var top: PsiElement = path
        while (top.parent is RsPath) top = top.parent
        val speck = top.parent?.takeIf { it.isA(T.USE_SPECK) } ?: return null
        val group = speck.parent?.takeIf { it.isA(T.USE_GROUP) } ?: return null
        return group.parent?.takeIf { it.isA(T.USE_SPECK) }?.child(T.PATH) as RsPath?
    }

    internal fun resolvePathIn(
        path: RsPath,
        ns: Set<Ns>,
    ): List<PsiElement> {
        val name = path.referenceName ?: return emptyList()
        val found = qualifierOf(path)?.let { qualified(it, name, ns) } ?: unqualified(path, name, ns)
        return preferNs(found.distinct(), ns)
    }

    private fun unqualified(
        path: RsPath,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        val typeQual = path.child(T.TYPE_QUAL)
        return when {
            typeQual != null -> {
                val owner = (typeQual.child(T.TRAIT_REF)?.child(T.PATH) as RsPath?)?.let { resolvePathIn(it, TYPES) }
                ?:
                RsTypes.typeTargets(typeQual.child(RS_TYPES))
                owner.flatMap { member(it, name, ns) }
            }
            path.child(T.COLONCOLON) != null -> listOfNotNull(crateOf(path)?.let { ModuleTree.externPrelude(it)[name] })
            name == "crate" -> listOfNotNull(crateOf(path))
            name == "super" -> listOfNotNull(ModuleTree.parentOfMod(ModuleTree.containingMod(path)))
            name == "self" && isModulePosition(path) -> listOf(ModuleTree.containingMod(path))
            name == "self" -> selfValue(path)
            name == "Self" -> selfType(path)
            else -> lexical(name, ns, path)
        }
    }

    private fun qualified(
        qualifier: RsPath,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> = when (name) {
        "self" -> resolvePathIn(qualifier, TYPES)
        "super" -> resolvePathIn(qualifier, TYPES).mapNotNull { ModuleTree.parentOfMod(it) }
        else -> resolvePathIn(qualifier, TYPES).flatMap { member(it, name, ns) }
    }

    private fun isModulePosition(path: RsPath): Boolean {
        return path.parent is RsPath || path.ancestor(T.USE_ITEM) != null || path.parent.isA(T.VIS_RESTRICTION)
    }

    private fun crateOf(e: PsiElement): RsFile? = ModuleTree.crateRoot(e)

    private fun selfValue(e: PsiElement): List<PsiElement> {
        val fn = e.ancestor(T.FUNCTION) ?: return emptyList()
        return listOfNotNull(fn.child(T.VALUE_PARAMETER_LIST)?.child(T.SELF_PARAMETER))
    }

    /** `Self` inside an impl/trait/struct/enum. */
    fun selfType(e: PsiElement): List<PsiElement> {
        val owner = e.ancestor(T.IMPL_ITEM, T.TRAIT_ITEM, T.STRUCT_ITEM, T.ENUM_ITEM) ?: return emptyList()
        if (owner.isA(T.IMPL_ITEM)) return RsTypes.typeTargets(owner.child(RS_TYPES))
        return listOf(owner)
    }

    private fun preferNs(
        found: List<PsiElement>,
        ns: Set<Ns>,
    ): List<PsiElement> {
        if (ns == ALL || found.size <= 1) return found
        val matching = found.filter { nsOfElement(it).any { n -> n in ns } }
        return matching.ifEmpty { found }
    }

    fun nsOfElement(e: PsiElement): Set<Ns> {
        if (e is RsFile) return TYPES
        return when (e.elementType) {
            T.MACRO, T.MACRO_2 -> MACROS
            T.STRUCT_ITEM -> nsOfStruct(e)
            T.ENUM_VARIANT -> setOf(Ns.TYPES, Ns.VALUES)
            T.ENUM_ITEM, T.TRAIT_ITEM, T.TYPE_ALIAS, T.MOD_ITEM, T.MOD_DECL_ITEM, T.TYPE_PARAMETER, T.TRAIT_ALIAS,
            T.EXTERN_CRATE_ITEM,
            -> TYPES
            else -> VALUES
        }
    }

    private fun nsOfStruct(struct: PsiElement): Set<Ns> {
        if (struct.child(T.BLOCK_FIELDS) == null) return setOf(Ns.TYPES, Ns.VALUES)
        return TYPES
    }

    // ---------------------------------------------------------------- members

    /** `target::name` */
    fun member(
        target: PsiElement,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        if (target is RsFile) return moduleScope(target, name, ns)
        return when (target.elementType) {
            T.MOD_ITEM -> moduleScope(target, name, ns)
            T.ENUM_ITEM -> {
                target.child(T.ENUM_BODY)?.children(T.ENUM_VARIANT).orEmpty().filter { (it as RsNamedElement).name == name } +
                    associated(target, name)
            }
            T.TRAIT_ITEM -> traitMembers(target, name)
            T.STRUCT_ITEM -> associated(target, name)
            T.TYPE_ALIAS -> {
                guarded {
                    RsTypes.typeTargets(target.child(RS_TYPES)).flatMap { member(it, name, ns) }
                }
                    .ifEmpty { associated(target, name) }
            }
            T.TYPE_PARAMETER -> RsTypes.boundTraits(target).flatMap { traitMembers(it, name) }
            else -> emptyList()
        }
    }

    fun traitMembers(
        trait: PsiElement,
        name: String,
    ): List<PsiElement> = trait.child(T.MEMBERS)?.let { membersNamed(it, name) }.orEmpty()

    /** Items of `impl Type` and `impl Trait for Type` blocks (plus trait defaults). */
    fun associated(
        type: PsiElement,
        name: String,
    ): List<PsiElement> {
        val typeName = (type as? RsNamedElement)?.name ?: return emptyList()
        return implsOf(type, typeName).flatMap { impl ->
            impl
                .child(T.MEMBERS)
                ?.let { membersNamed(it, name) }
                .orEmpty()
                .ifEmpty { implementedTraits(impl).flatMap { traitMembers(it, name) } }
        }
    }

    private fun implementedTraits(impl: PsiElement): List<PsiElement> {
        return (impl.child(T.TRAIT_REF)?.child(T.PATH) as RsPath?)
            ?.let { resolvePathIn(it, TYPES) }
            .orEmpty()
            .filter { it.isA(T.TRAIT_ITEM) }
    }

    /**
     * All impl blocks whose self type resolves to [type]. The part found in libraries is memoized
     * for the session; impls written in the project are memoized until the next edit.
     */
    fun implsOf(
        type: PsiElement,
        typeName: String = (type as RsNamedElement).name.orEmpty(),
    ): List<PsiElement> {
        fun matching(impls: List<PsiElement>): List<PsiElement> {
            return impls.filter { impl ->
                val targets = RsTypes.typeTargets(impl.child(RS_TYPES))
                targets.isEmpty() || type in targets
            }
        }
        if (!ModuleTree.isLibrary(type)) return ModuleTree.cached(type, IMPLS_KEY) { matching(RsImplIndex.find(type.project, typeName)) }
        val lib = ModuleTree.cached(type, LIB_IMPLS_KEY) { matching(RsImplIndex.find(type.project, typeName, library = true)) }
        return lib +
            ModuleTree.cachedUntilEdit(type, PROJECT_IMPLS_KEY) { matching(RsImplIndex.find(type.project, typeName, library = false)) }
    }

    private val IMPLS_KEY = com.intellij.openapi.util.Key.create<com.intellij.psi.util.CachedValue<List<PsiElement>>>("lite.rs.impls")
    private val PROJECT_IMPLS_KEY = com.intellij.openapi.util.Key.create<com.intellij.psi.util.CachedValue<List<PsiElement>>>(
        "lite.rs.projectImpls",
    )
    private val LIB_IMPLS_KEY = com.intellij.openapi.util.Key.create<com.intellij.psi.util.CachedValue<List<PsiElement>>>(
        "lite.rs.libImpls",
    )

    private fun membersNamed(
        members: PsiElement,
        name: String,
    ): List<PsiElement> = members.children.filter { (it as? RsNamedElement)?.name == name }

    fun fieldsOf(e: PsiElement): List<PsiElement> = when (e.elementType) {
        T.STRUCT_ITEM, T.ENUM_VARIANT -> {
            e.child(T.BLOCK_FIELDS)?.children(T.NAMED_FIELD_DECL) ?: e.child(T.TUPLE_FIELDS)?.children(T.TUPLE_FIELD_DECL).orEmpty()
        }
        T.TYPE_ALIAS -> guarded { RsTypes.typeTargets(e.child(RS_TYPES)).flatMap { fieldsOf(it) } }
        else -> emptyList()
    }

    fun fieldName(field: PsiElement): String? = when (field.elementType) {
        T.NAMED_FIELD_DECL -> (field as RsNamedElement).name
        T.TUPLE_FIELD_DECL -> field.parent?.takeIf { it.isA(T.TUPLE_FIELDS) }?.children(T.TUPLE_FIELD_DECL)?.indexOf(field)?.toString()
        else -> null
    }

    // ---------------------------------------------------------------- modules

    /**
     * Everything [name] denotes inside module [mod] (items, imports, globs). Memoized per module. While the prefix of
     * one of its globs is resolved, the module gives its names without its globs, and that partial result is not
     * memoized: otherwise each prefix would read the next glob, one level deeper each time (web-sys has 1700
     * `pub use gen_X::*` in one module).
     */
    fun moduleScope(
        mod: PsiElement,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        val memo = ModuleTree.cached(mod, SCOPE_KEY) { java.util.concurrent.ConcurrentHashMap() }
        memo[name]?.let { return it }
        val key = mod to name
        val visiting = VISITING.get()
        if (!visiting.add(key)) return emptyList()
        try {
            val partial = mod in GLOB_PREFIXES.get()
            val out = mutableListOf<PsiElement>()
            val index = ModuleTree.cached(mod, INDEX_KEY) { indexOf(mod) }
            for (entry in index.byName[name].orEmpty()) collectEntry(entry, name, out)
            if (!partial) for (glob in index.globs) useLookup(glob, name, out, mod)
            val result = out.distinct()
            if (!partial) memo[name] = result
            return result
        } finally {
            visiting.remove(key)
        }
    }

    /** The items and imports of a module by the name they bind, and its glob imports. */
    private class ModIndex(
        val byName: Map<String, List<PsiElement>>,
        val globs: List<PsiElement>,
    )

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
            val group = speck.child(T.USE_GROUP)
            when {
                group != null -> group.children(T.USE_SPECK).forEach(::addUse)
                speck.child(T.MUL) != null -> globs += speck
                else -> add(boundName(speck), speck)
            }
        }

        fun addItem(item: PsiElement) {
            when (item.elementType) {
                T.USE_ITEM -> item.child(T.USE_SPECK)?.let(::addUse)
                T.EXTERN_CRATE_ITEM -> add(externCrateName(item), item)
                T.FOREIGN_MOD_ITEM -> item.children.forEach(::addItem)
                else -> add((item as? RsNamedElement)?.name, item)
            }
        }
        mod.children.forEach(::addItem)
        return ModIndex(byName, globs)
    }

    /** What [entry] of a [ModIndex], bound to [name], denotes, into [out]. */
    private fun collectEntry(
        entry: PsiElement,
        name: String,
        out: MutableList<PsiElement>,
    ) {
        if (entry.isA(T.USE_SPECK)) return useLookup(entry, name, out, null)
        collectFromItem(entry, name, ALL, out, null)
    }

    /** The name an `extern crate` binds. */
    private fun externCrateName(item: PsiElement): String? {
        return item.child(T.ALIAS)?.child(T.IDENTIFIER)?.text ?: item.child(T.IDENTIFIER)?.text
    }

    /** The name [speck], neither a group nor a glob, binds; null for `as _`. */
    private fun boundName(speck: PsiElement): String? {
        val path = speck.child(T.PATH) as RsPath? ?: return null
        val alias = speck.child(T.ALIAS)
        if (alias?.child(T.UNDERSCORE) != null) return null
        return alias?.child(T.IDENTIFIER)?.text ?: unaliasedName(path, path.referenceName)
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
            T.USE_ITEM -> child.child(T.USE_SPECK)?.let { useLookup(it, name, out, scope) }
            T.EXTERN_CRATE_ITEM -> {
                if (externCrateName(child) != name) return
                val root = crateOf(child) ?: return
                if (child.child(T.SELF) != null) {
                    out += root
                    return
                }
                child.child(T.IDENTIFIER)?.text?.let { ModuleTree.externPrelude(root)[it] }?.let { out += it }
            }
            T.MOD_DECL_ITEM -> if ((child as RsModDeclItem).name == name) out += (ModuleTree.resolveModDecl(child) ?: child)
            T.FOREIGN_MOD_ITEM -> child.children.forEach { collectFromItem(it, name, ns, out, scope) }
            T.PAT_BINDING -> {}
            else -> if ((child as? RsNamedElement)?.name == name) out += child
        }
    }

    private fun useLookup(
        speck: PsiElement,
        name: String,
        out: MutableList<PsiElement>,
        scope: PsiElement?,
    ) {
        val group = speck.child(T.USE_GROUP)
        when {
            group != null -> group.children(T.USE_SPECK).forEach { useLookup(it, name, out, scope) }
            speck.child(T.MUL) != null -> {
                if (scope == null) return
                val prefix = speck.child(T.PATH) as RsPath? ?: return
                globPrefix(scope, prefix).forEach { out += member(it, name, ALL) }
            }
            else -> {
                val path = speck.child(T.PATH) as RsPath? ?: return
                if (boundName(speck) == name) out += resolvePathIn(path, ALL)
            }
        }
    }

    /** What [prefix], the prefix of a glob of [scope], denotes, [scope] giving its names without its globs meanwhile. */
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

    private fun unaliasedName(
        path: RsPath,
        ref: String?,
    ): String? {
        if (ref == "self") return qualifierOf(path)?.referenceName
        return ref
    }

    // ---------------------------------------------------------------- lexical scopes

    /**
     * Walks scopes outward from [place]: blocks (bindings, local items), closures, match arms,
     * `for`/`if let`/`while let`, generic parameters, then the module, extern crates and prelude.
     */
    fun lexical(
        name: String,
        ns: Set<Ns>,
        place: PsiElement,
        itemsOnly: Boolean = false,
    ): List<PsiElement> {
        if (ns == MACROS) return macros(name, place)
        val values = Ns.VALUES in ns && !itemsOnly
        var prev: PsiElement = place
        var cur: PsiElement? = place.parent
        while (cur != null) {
            if (cur is RsFile) return moduleAndPrelude(cur, name, ns)
            val local: List<PsiElement> = when (cur.elementType) {
                T.BLOCK -> blockScope(cur, prev, name, ns, values)
                T.FUNCTION -> {
                    paramBindings(cur.child(T.VALUE_PARAMETER_LIST).takeIf { values && prev.isA(T.BLOCK) }, name) +
                        typeParams(cur.child(T.TYPE_PARAMETER_LIST), name)
                }
                T.LAMBDA_EXPR -> paramBindings(cur.child(T.VALUE_PARAMETER_LIST).takeIf { values && prev != it }, name)
                T.MATCH_ARM -> bindings(cur.child(RS_PATS).takeIf { values && prev != it }, name)
                T.FOR_EXPR -> bindings(cur.child(RS_PATS).takeIf { values && prev == cur.child(T.BLOCK) }, name)
                T.IF_EXPR, T.WHILE_EXPR -> condBindings(cur.child(T.CONDITION).takeIf { values && prev == cur.child(T.BLOCK) }, name)
                T.IMPL_ITEM, T.TRAIT_ITEM, T.STRUCT_ITEM, T.ENUM_ITEM, T.TYPE_ALIAS -> typeParams(cur.child(T.TYPE_PARAMETER_LIST), name)
                T.MOD_ITEM -> return moduleAndPrelude(cur, name, ns)
                else -> emptyList()
            }
            if (local.isNotEmpty()) return local
            prev = cur
            cur = cur.parent
        }
        return emptyList()
    }

    private fun moduleAndPrelude(
        mod: PsiElement,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        moduleScope(mod, name, ns).takeIf { it.isNotEmpty() }?.let { return it }
        val root = crateOf(mod) ?: return emptyList()
        ModuleTree.externPrelude(root)[name]?.let { return listOf(it) }
        return prelude(root, name, ns)
    }

    /** `std::prelude::rust_20xx::*` */
    private fun prelude(
        root: RsFile,
        name: String,
        ns: Set<Ns>,
    ): List<PsiElement> {
        val std = ModuleTree.externPrelude(root)["std"] ?: return emptyList()
        if (std == root) return emptyList()
        val edition = "rust_" + ModuleTree.edition(root)
        val module = moduleScope(std, "prelude", TYPES).flatMap { moduleScope(it, edition, TYPES) }
        return module.flatMap { moduleScope(it, name, ns) }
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
            val idx = stmts.indexOf(prev).takeIf { it >= 0 } ?: stmts.size
            for (i in idx - 1 downTo 0) {
                val s = stmts[i].takeIf { it.isA(T.LET_DECL) } ?: continue
                bindings(s.child(RS_PATS), name).takeIf { it.isNotEmpty() }?.let { return it.take(1) }
            }
        }
        val out = mutableListOf<PsiElement>()
        for (child in stmts) if (!child.isA(T.LET_DECL)) collectFromItem(child, name, ns, out, block)
        return out
    }

    private fun paramBindings(
        params: PsiElement?,
        name: String,
    ): List<PsiElement> = params?.children(T.VALUE_PARAMETER).orEmpty().flatMap { bindings(it.child(RS_PATS), name) }

    private fun condBindings(
        cond: PsiElement?,
        name: String,
    ): List<PsiElement> = cond?.descendants(T.LET_EXPR).orEmpty().flatMap { bindings(it.child(RS_PATS), name) }

    fun bindings(
        pat: PsiElement?,
        name: String,
    ): List<PsiElement> {
        pat ?: return emptyList()
        val all = when (pat) {
            is RsPatBinding -> listOf(pat)
            else -> pat.descendants(T.PAT_BINDING).filterIsInstance<RsPatBinding>()
        }
        return all.filter { it.name == name && resolvePatBinding(it).isEmpty() }
    }

    private fun typeParams(
        list: PsiElement?,
        name: String,
    ): List<PsiElement> {
        return list
            ?.let {
                (it.children(T.TYPE_PARAMETER) + it.children(T.CONST_PARAMETER)).filter { p ->
                    (p as RsNamedElement).name == name
                }
            }
            .orEmpty()
    }

    /** Textual scope of `macro_rules!` first, then exported macros anywhere (dependencies, std). */
    private fun macros(
        name: String,
        place: PsiElement,
    ): List<PsiElement> {
        macrosByName(place.containingFile)[name]?.let { return it }
        val all = RsItemNameIndex.find(place, name).filter { it.isA(T.MACRO) || it.isA(T.MACRO_2) }
        val root = crateOf(place)?.originalFile?.virtualFile?.parent?.path ?: return all
        val prefix = "$root/"
        val sameCrate = all.filter { it.containingFile.originalFile.virtualFile?.path?.startsWith(prefix) == true }
        return sameCrate.ifEmpty { all }
    }

    private val MACROS_KEY = com.intellij.openapi.util.Key.create<com.intellij.psi.util.CachedValue<Map<String, List<RsNamedElement>>>>(
        "lite.rs.macros",
    )

    private fun macrosByName(file: com.intellij.psi.PsiFile): Map<String, List<RsNamedElement>> {
        return ModuleTree.cached(
            file,
            MACROS_KEY,
        ) {
            file.descendants(T.MACRO).filterIsInstance<RsNamedElement>().groupBy { it.name.orEmpty() }
        }
    }

    // ---------------------------------------------------------------- recursion guard

    private val VISITING = ThreadLocal.withInitial { HashSet<Pair<PsiElement, String>>() }

    // the scopes whose glob prefixes are being resolved, on this thread
    private val GLOB_PREFIXES = ThreadLocal.withInitial { HashSet<PsiElement>() }
    private val GUARD = me.kevinlot.lite.core.RecursionGuard()

    private inline fun guarded(block: () -> List<PsiElement>): List<PsiElement> = GUARD.run(emptyList(), block)
}

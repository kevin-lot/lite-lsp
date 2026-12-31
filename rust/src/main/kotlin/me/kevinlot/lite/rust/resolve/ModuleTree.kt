package me.kevinlot.lite.rust.resolve

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import me.kevinlot.lite.core.LibraryOracle
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.VfsUrl
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.RsFile
import me.kevinlot.lite.rust.cargo.CargoProjects
import me.kevinlot.lite.rust.cargo.CrateInfo
import me.kevinlot.lite.rust.cargo.CrateName
import me.kevinlot.lite.rust.cargo.RustEdition
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RsModDeclItem
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.ancestor
import me.kevinlot.lite.rust.psi.children
import me.kevinlot.lite.rust.psi.descendant
import me.kevinlot.lite.rust.psi.descendants

/**
 * File <-> module mapping (`mod foo;` -> `foo.rs` / `foo/mod.rs`) and crate roots. A module is either an [RsFile] or an
 * inline `mod x { … }` (`MOD_ITEM`).
 */
object ModuleTree {
    private val MOD_RS_NAMES = setOf("mod.rs", "lib.rs", "main.rs")
    private val STD_CRATES = listOf(
        "std",
        "core",
        "alloc",
        "proc_macro",
        "test",
    ).map(::CrateName)

    private val MOD_DECL_KEY = Key.create<CachedValue<RsFile?>>("lite.rs.modDecl")

    private val DECL_OF_KEY = Key.create<CachedValue<RsModDeclItem?>>("lite.rs.declOf")

    private val MOD_DECLS_KEY = Key.create<CachedValue<List<RsModDeclItem>>>("lite.rs.modDecls")

    private val EXTERN_PRELUDE_KEY = Key.create<CachedValue<Map<CrateName, RsFile>>>("lite.rs.externPrelude")

    /** Nearest enclosing module (the element itself if it is one). */
    fun containingMod(e: PsiElement): PsiElement {
        if (e.isA(E.MOD_ITEM)) return e
        return e.ancestor(E.MOD_ITEM) ?: e.containingFile
    }

    /** Cargo crate whose root is [root], or a standard library crate. */
    fun crateInfo(root: RsFile): CrateInfo? {
        val url = root
            .originalFile
            .virtualFile
            ?.let { VfsUrl(it.url) }
            ?: return null
        val ws = CargoProjects
            .getInstance(root.project)
            .workspace
        ws
            .byRoot[url]
            ?.let { return it }
        val std = ws.stdlibDir ?: return null
        return STD_CRATES
            .firstOrNull { url == std.child("$it/src/lib.rs") }
            ?.let { CrateInfo(
                it,
                url,
                emptyMap(),
                RustEdition.DEFAULT,
                false,
            ) }
    }

    fun crateRoot(e: PsiElement): RsFile? {
        var file = containingMod(e).containingFile as? RsFile ?: return null
        val seen = HashSet<RsFile>()
        while (seen.add(file)) {
            val decl = declOf(file) ?: return file
            file = decl.containingFile as? RsFile ?: return file
        }
        return file
    }

    /** The `mod x;` declaration that includes [file], or null for a crate root. */
    fun declOf(file: RsFile): RsModDeclItem? {
        return cached(
            file,
            DECL_OF_KEY,
        ) {
            val vf = file.originalFile.virtualFile ?: return@cached null
            if (crateInfo(file) != null) return@cached null
            val (stem, base) = if (vf.name == "mod.rs") {
                vf.parent?.name to vf.parent?.parent
            } else {
                vf.nameWithoutExtension to vf.parent
            }
            if (stem == null || base == null) return@cached null
            val candidates = buildList {
                MOD_RS_NAMES.forEach { base.findChild(it)?.let(::add) }
                base
                    .parent
                    ?.findChild("${base.name}.rs")
                    ?.let(::add)
            }.filter { it != vf }
            val psiManager = PsiManager.getInstance(file.project)
            candidates
                .asSequence()
                .mapNotNull { psiManager.findFile(it) as? RsFile }
                .flatMap { modDecls(it) }
                .firstOrNull { it.name == stem && resolveModDecl(it)?.originalFile?.virtualFile == vf }
        }
    }

    fun edition(root: RsFile): RustEdition {
        return effectiveCrateInfo(root)?.edition ?: RustEdition.DEFAULT
    }

    /**
     * Crate settings for [root]. A file outside every module tree (e.g. its `mod x;` is commented out) borrows the
     * dependencies of the member crate whose root sits in the same or a parent directory.
     */
    fun effectiveCrateInfo(root: RsFile): CrateInfo? {
        crateInfo(root)?.let { return it }
        val url = root.originalFile.virtualFile?.url ?: return null
        return CargoProjects
            .getInstance(root.project)
            .workspace
            .crates
            .filter { it.isMember && url.startsWith(it.rootUrl.value.substringBeforeLast('/') + "/") }
            .maxByOrNull { it.rootUrl.value.substringBeforeLast('/').length }
    }

    /** The crate that [root] can name [name] without `extern crate`. */
    fun externCrate(
        root: RsFile,
        name: String,
    ): RsFile? {
        return CrateName
            .parseOrNull(name)
            ?.let { externPrelude(root)[it] }
    }

    /** Standard library or a Cargo dependency (read-only for the session). */
    fun isLibrary(e: PsiElement): Boolean {
        val vf = e.containingFile?.originalFile?.virtualFile ?: return false
        return isLibraryUrl(e.project, VfsUrl(vf.url))
    }

    fun isLibraryUrl(
        project: Project,
        url: VfsUrl,
    ): Boolean {
        return CargoProjects
            .getInstance(project)
            .workspace
            .libraryDirs
            .any { it.contains(url) }
    }

    fun isModule(e: PsiElement): Boolean {
        return e is RsFile || e.isA(E.MOD_ITEM)
    }

    /** Directory holding the files of [mod]'s child modules. */
    fun modDir(mod: PsiElement): VirtualFile? {
        return when {
            mod.isA(E.MOD_ITEM) -> {
                val parent = containingMod(mod.parent)
                modDir(parent)?.findChild((mod as RsNamedElement).name ?: return null)
            }
            mod is RsFile -> {
                val vf = mod.originalFile.virtualFile
                when {
                    vf == null -> null
                    vf.name in MOD_RS_NAMES || declOf(mod) == null -> vf.parent
                    else -> vf.parent?.findChild(vf.nameWithoutExtension)
                }
            }
            else -> null
        }
    }

    fun parentOfMod(mod: PsiElement): PsiElement? {
        return when {
            mod.isA(E.MOD_ITEM) -> containingMod(mod.parent)
            mod is RsFile -> declOf(mod)?.let { containingMod(it) }
            else -> null
        }
    }

    fun resolveModDecl(decl: RsModDeclItem): RsFile? {
        return cached(
            decl,
            MOD_DECL_KEY,
        ) {
            val name = decl.name ?: return@cached null
            val file = decl.containingFile.originalFile.virtualFile ?: return@cached null
            val target: VirtualFile? = pathAttr(decl)
                ?.let { file.parent?.findFileByRelativePath(it) }
                ?: modDir(containingMod(decl))?.let { dir -> dir.findChild("$name.rs") ?: dir.findChild(name)?.findChild("mod.rs") }
            target?.let { PsiManager.getInstance(decl.project).findFile(it) as? RsFile }
        }
    }

    internal fun <T> cached(
        e: PsiElement,
        key: Key<CachedValue<T>>,
        compute: () -> T,
    ): T {
        return LiteCache.cached(e, key, RsLibraryOracle, compute)
    }

    internal fun <T> cachedNonRecursive(
        e: PsiElement,
        key: Key<CachedValue<T>>,
        onCycle: T,
        compute: () -> T,
    ): T {
        return LiteCache.cachedNonRecursive(
            e,
            key,
            RsLibraryOracle,
            onCycle,
            compute,
        )
    }

    /** Like [cached], but a value on library code is also recomputed after an edit: it may depend on project code. */
    internal fun <T> cachedUntilEdit(
        e: PsiElement,
        key: Key<CachedValue<T>>,
        compute: () -> T,
    ): T {
        return CachedValuesManager.getCachedValue(
            e,
            key,
        ) {
            val libraryDeps = LiteCache.dependencies(e, RsLibraryOracle)
            val deps = arrayOf<Any>(
                PsiModificationTracker.MODIFICATION_COUNT,
                *libraryDeps,
            )
            val value = compute()
            CachedValueProvider.Result.create(value, *deps)
        }
    }

    /** Crates nameable from [root] without `extern crate`: dependencies + std, core, alloc. */
    private fun externPrelude(root: RsFile): Map<CrateName, RsFile> {
        return cached(
            root,
            EXTERN_PRELUDE_KEY,
        ) {
            val ws = CargoProjects
                .getInstance(root.project)
                .workspace
            val deps = effectiveCrateInfo(root)
                ?.dependencies
                .orEmpty()
            val std = ws
                .stdlibDir
                ?.let { dir -> STD_CRATES.take(3).associateWith { dir.child("$it/src/lib.rs") } }
                .orEmpty()
            val vfm = VirtualFileManager.getInstance()
            val pm = PsiManager.getInstance(root.project)
            (std + deps)
                .mapNotNull { (name, url) ->
                    vfm
                        .findFileByUrl(url.value)
                        ?.let { pm.findFile(it) as? RsFile }
                        ?.let { name to it }
                }
                .toMap()
        }
    }

    private fun modDecls(file: RsFile): List<RsModDeclItem> {
        return cached(
            file,
            MOD_DECLS_KEY,
        ) { file.descendants(E.MOD_DECL_ITEM).filterIsInstance<RsModDeclItem>() }
    }

    private fun pathAttr(decl: RsModDeclItem): String? {
        return decl
            .children(E.OUTER_ATTR)
            .firstNotNullOfOrNull { attr ->
                val meta = attr.descendant(E.META_ITEM) ?: return@firstNotNullOfOrNull null
                if (meta.firstChild?.text != "path") return@firstNotNullOfOrNull null
                meta
                    .descendant(E.LIT_EXPR)
                    ?.text
                    ?.trim('"')
            }
    }
}

/** Std and Cargo dependencies are read-only for the session; the crate graph invalidates them. */
object RsLibraryOracle : LibraryOracle {
    override fun isLibrary(e: PsiElement): Boolean {
        return ModuleTree.isLibrary(e)
    }

    override fun isLibraryFile(
        project: Project,
        file: VirtualFile,
    ): Boolean {
        return ModuleTree.isLibraryUrl(project, VfsUrl(file.url))
    }

    override fun tracker(e: PsiElement): ModificationTracker {
        return CargoProjects
            .getInstance(e.project)
            .modificationTracker
    }
}

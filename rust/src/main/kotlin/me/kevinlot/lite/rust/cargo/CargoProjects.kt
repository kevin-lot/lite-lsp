package me.kevinlot.lite.rust.cargo

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.util.ExecUtil
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.ide.trustedProjects.TrustedProjectsListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiManager
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.LiteLibrary
import me.kevinlot.lite.rust.resolve.RsLibraryOracle
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** All locations are VFS urls (`file://…`), so tests can point at an in-memory standard library. */
data class CargoWorkspace(
    val crates: List<CrateInfo>,
    val packageDirs: List<String>,
    val stdlibDir: String?,
) {
    companion object {
        val EMPTY = CargoWorkspace(emptyList(), emptyList(), null)
    }

    val byRoot: Map<String, CrateInfo> = crates.associateBy { it.rootUrl }
    val libraryPrefixes: List<String> = (listOfNotNull(stdlibDir) + packageDirs).map { "$it/" }
}

/** A compilation unit: its root file and the crates it can name (`extern prelude`). */
data class CrateInfo(
    val name: String,
    /** VFS url of the crate root file */
    val rootUrl: String,
    /** extern name -> crate root url */
    val dependencies: Map<String, String>,
    val edition: String,
    val isMember: Boolean,
)

/**
 * Runs `cargo metadata` and `rustc --print sysroot` in the background; until then, crates come from the file layout.
 * Both run only in a trusted project: its `.cargo/config.toml` chooses the `rustc` that cargo runs (S2).
 */
@Service(Service.Level.PROJECT)
class CargoProjects(
    project: Project,
) : LiteEnvironments<CargoWorkspace>(project, "Rust", "lite-rust"),
    Disposable {
    companion object {
        /** Rust's project boundaries: the crate's `Cargo.toml`; `target/` holds build outputs. */
        val LAYOUT = me.kevinlot.lite.core.ProjectLayout(outputDirs = setOf("target", ".idea"), rootManifests = listOf("Cargo.toml"))

        private val SCOPE = com.intellij.openapi.util.Key
            .create<com.intellij.psi.util.CachedValue<com.intellij.psi.search.GlobalSearchScope>>("lite.rs.scope")

        /** The user and password of an address (`https://user:token@host`): group 1 is the scheme. */
        private val CREDENTIALS = Regex("""([a-zA-Z][a-zA-Z0-9+.-]*+://)[^\s/@`'"]++@""")

        private val LOG = logger<CargoProjects>()

        private val LIB_KINDS = setOf("lib", "rlib", "dylib", "proc-macro", "cdylib", "staticlib")

        /**
         * IDEs started from the desktop often miss the shell PATH (rustup puts tools in ~/.cargo/bin):
         * look there too, like the official plugin does.
         */
        fun findTool(name: String): String? {
            PathEnvironmentVariableUtil.findFirst(name)?.let { return it.toString() }
            val dirs = listOfNotNull(System.getenv("CARGO_HOME")?.let { "$it/bin" }, System.getProperty("user.home") + "/.cargo/bin")
            return dirs.map { File(it, name) }.firstOrNull { it.canExecute() }?.path
        }

        fun getInstance(project: Project): CargoProjects = project.service()

        fun libraryRootPaths(w: CargoWorkspace): List<String> = w.packageDirs + listOfNotNull(w.stdlibDir)

        /** Manifests of the workspace members described by a `cargo metadata` output. */
        fun memberManifests(json: String): Set<String> = memberManifests(JsonParser.parseString(json).asJsonObject)

        /** Visible for tests. */
        fun parseMetadata(
            json: String,
            stdlibDir: String?,
        ): CargoWorkspace = parseMetadata(JsonParser.parseString(json).asJsonObject, stdlibDir)

        fun scopeOf(e: com.intellij.psi.PsiElement) = LAYOUT.scopeOf(e, SCOPE, me.kevinlot.lite.rust.resolve.RsLibraryOracle)

        private fun memberManifests(root: JsonObject): Set<String> {
            val members = root.getAsJsonArray("workspace_members").map { it.asString }.toSet()
            return root
                .getAsJsonArray("packages")
                .map { it.asJsonObject }
                .filter { it.get("id").asString in members }
                .map { it.get("manifest_path").asString }
                .toSet()
        }

        private fun parseMetadata(
            root: JsonObject,
            stdlibDir: String?,
        ): CargoWorkspace {
            val members = root.getAsJsonArray("workspace_members").map { it.asString }.toSet()

            data class Pkg(
                val id: String,
                val dir: String,
                val edition: String,
                val lib: Pair<String, String>?,
                val targets: List<Pair<String, String>>,
            )
            val pkgs = root
                .getAsJsonArray("packages")
                .map { p ->
                    val o = p.asJsonObject
                    val targets = o.getAsJsonArray("targets").map { t ->
                        val to = t.asJsonObject
                        val kinds = to.getAsJsonArray("kind").map { it.asString }
                        Triple(kinds, to.get("name").asString.replace('-', '_'), url(to.get("src_path").asString))
                    }
                    val lib = targets.firstOrNull { (k, _, _) -> k.any { it in LIB_KINDS } }
                    Pkg(
                        dir = url(File(o.get("manifest_path").asString).parent),
                        edition = o.get("edition")?.asString ?: "2021",
                        id = o.get("id").asString,
                        lib = lib?.let { it.second to it.third },
                        targets = targets.filter { (k, _, _) -> k.none { it == "custom-build" } }.map { it.second to it.third },
                    )
                }
                .associateBy { it.id }

            val depsByPkg = mutableMapOf<String, Map<String, String>>()
            root.getAsJsonObject("resolve")?.getAsJsonArray("nodes")?.forEach { n ->
                val no = n.asJsonObject
                val deps = no
                    .getAsJsonArray("deps")
                    ?.mapNotNull { d ->
                        val dobj = d.asJsonObject
                        val target = pkgs[dobj.get("pkg").asString]?.lib?.second ?: return@mapNotNull null
                        dobj.get("name").asString to target
                    }
                    ?.toMap()
                    .orEmpty()
                depsByPkg[no.get("id").asString] = deps
            }

            val crates = pkgs.values.flatMap { p ->
                val deps = depsByPkg[p.id].orEmpty()
                // Binaries, tests, examples can use the package's own library by name.
                val withOwnLib = p.lib?.let { deps + it } ?: deps
                p.targets.map { (name, src) ->
                    val crateDeps = when {
                        src == p.lib?.second -> deps
                        else -> withOwnLib
                    }
                    CrateInfo(name, src, crateDeps, p.edition, p.id in members)
                }
            }
            val external = pkgs.values.filter { it.id !in members }.map { it.dir }
            return CargoWorkspace(crates, external, stdlibDir)
        }

        private fun url(path: String): String = VfsUtilCore.pathToUrl(path)

        /**
         * [text] with `***` for the user and password of each address: cargo quotes a dependency address as written,
         * token included, and `idea.log` goes with bug reports (SECURITY-REPORT.md, S13).
         */
        private fun withoutCredentials(text: String): String = text.replace(CREDENTIALS, "$1***@")
    }

    /** The crates of all the loaded workspaces. */
    @Volatile var workspace: CargoWorkspace = CargoWorkspace.EMPTY
        private set

    /** Manifest path -> the manifests of the members of its workspace: its load covers them. */
    private val members = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()

    @Volatile private var stdlib: String? = null

    /** Manifest path -> the root folder of its workspace: a change there (`Cargo.lock`) is a change of this manifest. */
    private val workspaceRoots = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile private var stdlibLoaded = false

    /** Set when the log has the line of a cargo that is not found: a load starts again for each opened file. */
    private val cargoMissing = AtomicBoolean()

    /** Set while a load waits for the user to trust the project. */
    private val waitsForTrust = AtomicBoolean()

    override fun dispose() = Unit

    /**
     * The crate of [file]: its nearest `Cargo.toml`, never above the opened folder, with the dependencies it declares.
     * The sibling projects of the opened folder are not read.
     */
    override fun keyOf(file: VirtualFile): String? {
        if (file.extension != "rs" && file.name != "Cargo.toml") return null
        return owningManifest(file)?.path?.takeIf { path -> members.values.none { path in it } }
    }

    override fun libraryRoots(): List<VirtualFile> {
        val vfm = VirtualFileManager.getInstance()
        return libraryRootPaths(workspace).mapNotNull { vfm.refreshAndFindFileByUrl(it) }
    }

    /** Runs `cargo metadata` in the folder of the manifest [key]. */
    override fun read(key: String): CargoWorkspace? {
        if (!File(key).isFile) {
            members -= key
            workspaceRoots -= key
            drop(key)
            return null
        }
        if (!TrustedProjects.isProjectTrusted(project)) {
            waitForTrust(key)
            return null
        }
        val dir = File(key).parent
        if (!stdlibLoaded) {
            stdlib = sysrootLibrary(dir)
            stdlibLoaded = true
        }
        val json = runCargoMetadata(dir)?.let { JsonParser.parseString(it).asJsonObject } ?: return null
        val ws = parseMetadata(json, stdlib)
        // a manifest that left the workspace loads by itself from now on
        members[key] = memberManifests(json)
        workspaceRoots[key] = json.get("workspace_root")?.asString ?: dir
        val crates = ws.crates.count { it.isMember }
        LOG.info("lite: loaded $key: $crates crates, ${ws.packageDirs.size} dependencies, std=${stdlib != null}")
        return ws
    }

    /** A member that is gone has no key of its own: the workspaces that cover it are read again. */
    override fun removed(folders: Collection<String>) {
        super.removed(folders)
        val gone = members.values.flatten().filter { manifest ->
            val path = FileUtil.toSystemIndependentName(manifest)
            folders.any { path.startsWith("$it/") }
        }
        reload(gone)
    }

    /** Replaces the workspace without running cargo (tests). */
    @org.jetbrains.annotations.TestOnly
    fun setWorkspaceForTests(ws: CargoWorkspace) {
        workspace = ws
        modificationTracker.incModificationCount()
        PsiManager.getInstance(project).dropPsiCaches()
    }

    /** The manifests beside a changed file, and those whose workspace root holds it: the first file opened can be in a member. */
    override fun staleKeys(
        changed: Collection<String>,
        keys: Set<String>,
    ): Collection<String> {
        val dirs = changed.map { File(it).parentFile }.toSet()
        return keys.filter { isStale(it, dirs) }
    }

    override fun updated(): Boolean {
        val parts = loaded.values
        val new = CargoWorkspace(parts.flatMap { it.crates }.distinctBy { it.rootUrl }, parts.flatMap { it.packageDirs }.distinct(), stdlib)
        if (new == workspace) return false
        workspace = new
        return true
    }

    /** A file changed in one of [dirs]: beside the manifest [key], in its workspace root or under it, or beside a member. */
    private fun isStale(
        key: String,
        dirs: Set<File>,
    ): Boolean {
        val dir = File(key).parentFile
        // no load gave the root yet: a manifest above can be the one that made the load fail
        val root = workspaceRoots[key] ?: return dirs.any { FileUtil.isAncestor(it, dir, false) }
        if (dir in dirs) return true
        // under the root too: a glob of the workspace (`crates/*`) takes a new crate without a change of the root manifest
        val folder = File(root)
        if (dirs.any { FileUtil.isAncestor(folder, it, false) }) return true
        return members[key].orEmpty().any { File(it).parentFile in dirs }
    }

    /** Nearest `Cargo.toml` above [file] (same project rule as every language, see [LAYOUT]). */
    private fun owningManifest(file: VirtualFile): File? {
        return runReadActionBlocking { LAYOUT.rootOf(project, file) }?.let { File(it, "Cargo.toml") }?.takeIf { it.isFile }
    }

    private fun runCargoMetadata(dir: String): String? {
        val cargo = findTool("cargo")
        if (cargo == null) {
            if (cargoMissing.compareAndSet(false, true)) LOG.warn("lite: cargo not found (PATH, \$CARGO_HOME/bin, ~/.cargo/bin)")
            return null
        }
        // `--locked` first: never rewrite the user's Cargo.lock; without it only if the lock is stale.
        val attempts = listOf(
            listOf("metadata", "--format-version", "1", "--locked"),
            listOf("metadata", "--format-version", "1"),
            listOf("metadata", "--format-version", "1", "--no-deps"),
        )
        for (args in attempts) {
            val cmd = GeneralCommandLine(listOf(cargo) + args)
                .withWorkDirectory(dir)
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
            val out = ExecUtil.execAndGetOutput(cmd, 120_000)
            if (out.exitCode == 0) return out.stdout
            LOG.info("lite: cargo ${args.joinToString(" ")} failed: ${withoutCredentials(out.stderr).take(500)}")
        }
        return null
    }

    private fun sysrootLibrary(dir: String): String? {
        val rustc = findTool("rustc") ?: return null.also { LOG.warn("lite: rustc not found (PATH, \$CARGO_HOME/bin, ~/.cargo/bin)") }
        val out = ExecUtil.execAndGetOutput(
            GeneralCommandLine(rustc, "--print", "sysroot")
                .withWorkDirectory(dir)
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE),
            30_000,
        )
        if (out.exitCode != 0) return null
        val lib = File(out.stdout.trim(), "lib/rustlib/src/rust/library")
        return lib
            .takeIf { File(it, "std/src/lib.rs").exists() }
            ?.let { VfsUtilCore.pathToUrl(it.path) }
            .also { if (it == null) LOG.info("lite: rust-src missing (rustup component add rust-src)") }
    }

    /** Forgets [manifest] until the user trusts the project, then loads the crates of the open files. */
    private fun waitForTrust(manifest: String) {
        forget(manifest)
        if (!waitsForTrust.compareAndSet(false, true)) return
        TrustedProjectsListener.onceWhenProjectTrusted(
            this,
        ) {
            waitsForTrust.set(false)
            FileEditorManager.getInstance(project).openFiles.forEach(::ensureLoadedFor)
        }
    }
}

/** Indexes dependency sources and the standard library so they can be searched and navigated. */
class RsLibraryRootsProvider : AdditionalLibraryRootsProvider() {
    override fun getAdditionalProjectLibraries(project: Project): Collection<SyntheticLibrary> {
        val vfm = VirtualFileManager.getInstance()
        val roots = CargoProjects.libraryRootPaths(CargoProjects.getInstance(project).workspace).mapNotNull { vfm.findFileByUrl(it) }
        return listOfNotNull(LiteLibrary.of("Rust dependencies", roots))
    }

    override fun getRootsToWatch(project: Project): Collection<VirtualFile> = emptyList()
}

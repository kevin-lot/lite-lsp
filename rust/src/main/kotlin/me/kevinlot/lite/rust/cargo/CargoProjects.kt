package me.kevinlot.lite.rust.cargo

import com.google.gson.JsonObject
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.ide.trustedProjects.TrustedProjectsListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import me.kevinlot.lite.core.EnvironmentKey
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.KeptValue
import me.kevinlot.lite.core.LibraryId
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.LiteFailure
import me.kevinlot.lite.core.LiteLibrary
import me.kevinlot.lite.core.LiteLibraryRootsProvider
import me.kevinlot.lite.core.LiteText
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.ProjectLayout
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.core.VfsUrl
import me.kevinlot.lite.core.runTool
import me.kevinlot.lite.rust.resolve.RsLibraryOracle
import org.jetbrains.annotations.TestOnly

/** The name that Rust code gives a crate: `serde_json`, not the `serde-json` of its package. */
@JvmInline
value class CrateName(
    val value: String,
) {
    companion object {
        fun ofPackage(name: String): CrateName {
            return CrateName(name.replace('-', '_'))
        }

        fun parseOrNull(value: String): CrateName? {
            if ('-' in value) return null
            return CrateName(value)
        }
    }

    init {
        require(
            '-' !in value,
        ) { "Rust code cannot name a crate with a dash: $value" }
    }

    override fun toString(): String {
        return value
    }
}

/** The `id` of a package in the output of `cargo metadata`. */
@JvmInline
private value class CargoPackageId(
    val value: String,
) {
    override fun toString(): String {
        return value
    }
}

/** The locations are addresses, not paths, so tests can point at an in-memory standard library. */
data class CargoWorkspace(
    val crates: List<CrateInfo>,
    val packageDirs: List<VfsUrl>,
    val stdlibDir: VfsUrl?,
    /** False after `cargo metadata --no-deps`: no crate has its dependencies. */
    val hasGraph: Boolean = true,
) {
    companion object {
        val EMPTY = CargoWorkspace(emptyList(), emptyList(), null)
    }

    val byRoot: Map<VfsUrl, CrateInfo> = crates.associateBy { it.rootUrl }
    val libraryDirs: List<VfsUrl> = packageDirs + listOfNotNull(stdlibDir)
}

/** A compilation unit: its root file and the crates it can name (`extern prelude`). */
data class CrateInfo(
    val name: CrateName,
    /** The root file of the crate. */
    val rootUrl: VfsUrl,
    /** The root file of each crate that this one can name. */
    val dependencies: Map<CrateName, VfsUrl>,
    val edition: RustEdition,
    val isMember: Boolean,
)

/**
 * Runs `cargo metadata` and `rustc --print sysroot` in the background; until then, crates come from the file layout.
 * Both run only in a trusted project: its `.cargo/config.toml` chooses the `rustc` that cargo runs.
 */
@Service(Service.Level.PROJECT)
class CargoProjects(
    project: Project,
) : LiteEnvironments<CargoWorkspace>(
    project,
    "Rust",
    LibraryId("lite-rust"),
), Disposable {
    companion object {
        /** Rust's project boundaries: the crate's `Cargo.toml`; `target/` holds build outputs. */
        val LAYOUT = ProjectLayout(
            outputDirs = setOf(".idea", "target"),
            rootManifests = listOf("Cargo.toml"),
        )

        /** The user and password of an address (`https://user:token@host`): group 1 is the scheme. */
        private val CREDENTIALS = Regex("""([a-zA-Z][a-zA-Z0-9+.-]*+://)[^\s/@`'"]++@""")

        private val LIB_KINDS = setOf(
            "cdylib",
            "dylib",
            "lib",
            "proc-macro",
            "rlib",
            "staticlib",
        )

        private val LOG = logger<CargoProjects>()

        private val SCOPE = Key.create<CachedValue<GlobalSearchScope>>("lite.rs.scope")

        /**
         * IDEs started from the desktop often miss the shell PATH (rustup puts tools in ~/.cargo/bin): look there too,
         * like the official plugin does.
         */
        fun findTool(name: String): FilePath? {
            PathEnvironmentVariableUtil
                .findFirst(name)
                ?.let { return FilePath(it.toString()) }
            val cargoHome = System
                .getenv("CARGO_HOME")
                ?.let { "$it/bin" }
            val userHome = System.getProperty("user.home") + "/.cargo/bin"
            val dirs = listOfNotNull(cargoHome, userHome)
            return dirs
                .map { File(it, name) }
                .firstOrNull { it.canExecute() }
                ?.let { FilePath(it.path) }
        }

        fun getInstance(project: Project): CargoProjects {
            return project.service()
        }

        /** Visible for tests. */
        fun parseMetadata(
            json: String,
            stdlibDir: VfsUrl?,
        ): Outcome<CargoWorkspace, LiteFailure> {
            return when (val root = LiteText.json(json)) {
                is Outcome.Err -> root
                is Outcome.Ok -> Outcome.Ok(parseMetadata(root.value, stdlibDir))
            }
        }

        fun scopeOf(e: PsiElement): GlobalSearchScope {
            return LAYOUT.scopeOf(e, SCOPE, RsLibraryOracle)
        }

        private fun memberIds(root: JsonObject): Set<CargoPackageId> {
            return root
                .getAsJsonArray("workspace_members")
                .map { CargoPackageId(it.asString) }
                .toSet()
        }

        /** Manifests of the workspace members described by a `cargo metadata` output. */
        private fun memberManifests(root: JsonObject): Set<FilePath> {
            val members = memberIds(root)
            return root
                .getAsJsonArray("packages")
                .map { it.asJsonObject }
                .filter { CargoPackageId(it.get("id").asString) in members }
                .map { FilePath(it.get("manifest_path").asString) }
                .toSet()
        }

        private fun parseMetadata(
            root: JsonObject,
            stdlibDir: VfsUrl?,
        ): CargoWorkspace {
            val members = memberIds(root)

            data class Pkg(
                val id: CargoPackageId,
                val dir: VfsUrl,
                val edition: RustEdition,
                val lib: Target?,
                val targets: List<Target>,
            )
            val pkgs = root
                .getAsJsonArray("packages")
                .map { p ->
                    val o = p.asJsonObject
                    val targets = o
                        .getAsJsonArray("targets")
                        .map { t ->
                            val to = t.asJsonObject
                            val kinds = to
                                .getAsJsonArray("kind")
                                .map { it.asString }
                            val name = to
                                .get("name")
                                .asString
                            val srcPath = to
                                .get("src_path")
                                .asString
                            val src = url(FilePath(srcPath))
                            Target(kinds, CrateName.ofPackage(name), src)
                        }
                    val lib = targets.firstOrNull { target -> target.kinds.any { it in LIB_KINDS } }
                    val manifestPath = o
                        .get("manifest_path")
                        .asString
                    val dir = url(FilePath(File(manifestPath).parent))
                    val edition = o
                        .get("edition")
                        ?.asString
                        ?.let(RustEdition::parseOrNull)
                        ?: RustEdition.DEFAULT
                    val id = o
                        .get("id")
                        .asString
                    val built = targets.filter { "custom-build" !in it.kinds }
                    Pkg(
                        dir = dir,
                        edition = edition,
                        id = CargoPackageId(id),
                        lib = lib,
                        targets = built,
                    )
                }
                .associateBy { it.id }

            val depsByPkg = mutableMapOf<CargoPackageId, Map<CrateName, VfsUrl>>()
            // null after `--no-deps`
            (root.get("resolve") as? JsonObject)
                ?.getAsJsonArray("nodes")
                ?.forEach { n ->
                    val no = n.asJsonObject
                    val deps = no
                        .getAsJsonArray("deps")
                        ?.mapNotNull { d ->
                            val dobj = d.asJsonObject
                            val pkg = dobj
                                .get("pkg")
                                .asString
                            val target = pkgs[CargoPackageId(pkg)]?.lib?.src ?: return@mapNotNull null
                            CrateName
                                .parseOrNull(dobj.get("name").asString)
                                ?.let { it to target }
                        }
                        ?.toMap()
                        .orEmpty()
                    val id = no
                        .get("id")
                        .asString
                    depsByPkg[CargoPackageId(id)] = deps
                }

            val crates = pkgs
                .values
                .flatMap { p ->
                    val deps = depsByPkg[p.id].orEmpty()
                    // Binaries, tests, examples can use the package's own library by name.
                    val withOwnLib = p
                        .lib
                        ?.let { deps + mapOf(it.name to it.src) }
                        ?: deps
                    p
                        .targets
                        .map { (_, name, src) ->
                            val crateDeps = if (src == p.lib?.src) deps else withOwnLib
                            CrateInfo(
                                name,
                                src,
                                crateDeps,
                                p.edition,
                                p.id in members,
                            )
                        }
                }
            val external = pkgs
                .values
                .filter { it.id !in members }
                .map { it.dir }
            return CargoWorkspace(
                crates,
                external,
                stdlibDir,
                hasGraph = root.get("resolve") is JsonObject,
            )
        }

        private fun url(path: FilePath): VfsUrl {
            return VfsUrl(VfsUtilCore.pathToUrl(path.value))
        }

        /**
         * [text] with `***` for the user and password of each address: cargo quotes a dependency address as written,
         * token included, and `idea.log` goes with bug reports.
         */
        private fun withoutCredentials(text: String): String {
            return text.replace(CREDENTIALS, "$1***@")
        }

        /** A target of a package: its [kinds] (`lib`, `bin`…), its [name] in the code, and the URL of its root file. */
        private data class Target(
            val kinds: List<String>,
            val name: CrateName,
            val src: VfsUrl,
        )
    }

    /** The crates of all the loaded workspaces. */
    @Volatile
    var workspace: CargoWorkspace = CargoWorkspace.EMPTY
        private set

    /** Set when the log has the line of a cargo that is not found: a load starts again for each opened file. */
    private val cargoMissing = AtomicBoolean()

    /** The manifests of the members of each workspace: its load covers them. */
    private val members = ConcurrentHashMap<EnvironmentKey, Set<FilePath>>()

    private val stdlib = KeptValue<VfsUrl>()

    /** Set while a load waits for the user to trust the project. */
    private val waitsForTrust = AtomicBoolean()

    /**
     * The root folder of the workspace of each manifest: a change there (`Cargo.lock`) is a change of this manifest.
     */
    private val workspaceRoots = ConcurrentHashMap<EnvironmentKey, ProjectRoot>()

    override fun dispose() {}

    override fun isWhole(state: CargoWorkspace): Boolean {
        return state.hasGraph
    }

    /**
     * The crate of [file]: its nearest `Cargo.toml`, never above the opened folder, with the dependencies it declares. The sibling projects
     * of the opened folder are not read. A member has the key of the loaded workspace that covers it.
     */
    override fun keyOf(file: VirtualFile): EnvironmentKey? {
        if (file.extension != "rs" && file.name != "Cargo.toml") return null
        return owningManifest(file)
            ?.let { FilePath(it.path) }
            ?.let { path ->
                members
                    .entries
                    .firstOrNull { (_, covered) -> path in covered }
                    ?.key
                    ?: EnvironmentKey(path.value)
            }
    }

    override fun libraries(find: (VfsUrl) -> VirtualFile?): List<LiteLibrary> {
        val roots = workspace
            .libraryDirs
            .mapNotNull(find)
        return listOfNotNull(LiteLibrary.of(
            "Rust dependencies",
            roots,
        ))
    }

    /** Runs `cargo metadata` in the folder of the manifest [key]. */
    override fun read(key: EnvironmentKey): Outcome<CargoWorkspace?, LiteFailure> {
        if (!File(key.value).isFile) {
            members -= key
            workspaceRoots -= key
            drop(key)
            return Outcome.Ok(null)
        }
        if (!TrustedProjects.isProjectTrusted(project)) {
            waitForTrust(key)
            return Outcome.Ok(null)
        }
        val dir = FilePath(File(key.value).parent)
        val metadata = when (val run = runCargoMetadata(dir)) {
            is Outcome.Err -> return run
            is Outcome.Ok -> run.value ?: return Outcome.Ok(null)
        }
        // after cargo: its longer time limit lets rustup install the toolchain
        val stdlibDir = when (val found = stdlib.get { findSysrootLibrary(dir) }) {
            is Outcome.Err -> return found
            is Outcome.Ok -> found.value
        }
        return accept(key, metadata, stdlibDir)
    }

    /** A member that is gone has no key of its own: the workspaces that cover it are read again. */
    override fun removed(folders: Collection<FilePath>) {
        super.removed(folders)
        val gone = members
            .values
            .flatten()
            .filter { manifest ->
                val path = FilePath(FileUtil.toSystemIndependentName(
                    manifest.value,
                ))
                folders.any { path.isBelow(it) }
            }
        reload(gone)
    }

    /** Replaces the workspace without running cargo (tests). */
    @TestOnly
    fun setWorkspaceForTests(ws: CargoWorkspace) {
        workspace = ws
        modificationTracker.incModificationCount()
        PsiManager
            .getInstance(project)
            .dropPsiCaches()
    }

    /**
     * The manifests beside a changed file, and those whose workspace root holds it: the first file opened can be in a
     * member.
     */
    override fun staleKeys(
        changed: Collection<FilePath>,
        keys: Set<EnvironmentKey>,
    ): Collection<EnvironmentKey> {
        val dirs = changed
            .map { File(it.value).parentFile }
            .toSet()
        return keys.filter { isStale(it, dirs) }
    }

    override fun updated(): Boolean {
        // a crate can be in two states: the one that has its dependencies wins
        val parts = loaded
            .values
            .sortedByDescending { it.hasGraph }
        val crates = parts
            .flatMap { it.crates }
            .distinctBy { it.rootUrl }
        val packageDirs = parts
            .flatMap { it.packageDirs }
            .distinct()
        val new = CargoWorkspace(crates, packageDirs, stdlib.value)
        if (new == workspace) return false
        workspace = new
        return true
    }

    /**
     * The workspace that the [metadata] of the manifest [key] describes. Without a graph, it does not replace one that
     * has it.
     */
    internal fun accept(
        key: EnvironmentKey,
        metadata: String,
        stdlibDir: VfsUrl?,
    ): Outcome<CargoWorkspace, LiteFailure> {
        val json = when (val root = LiteText.json(metadata)) {
            is Outcome.Err -> return root
            is Outcome.Ok -> root.value
        }
        val ws = parseMetadata(json, stdlibDir)
        if (!ws.hasGraph && loaded[key]?.hasGraph == true) return Outcome.Err(LiteFailure.PartialState(key))
        // a manifest that left the workspace loads by itself from now on
        members[key] = memberManifests(json)
        val root = json
            .get("workspace_root")
            ?.asString
            ?: File(key.value).parent
        workspaceRoots[key] = ProjectRoot(root)
        val crates = ws
            .crates
            .count { it.isMember }
        LOG.info("lite: loaded $key: $crates crates, ${ws.packageDirs.size} dependencies, std=${stdlibDir != null}")
        return Outcome.Ok(ws)
    }

    internal fun sysrootLibrary(
        rustc: FilePath,
        dir: FilePath,
    ): Outcome<VfsUrl?, LiteFailure> {
        val cmd = GeneralCommandLine(rustc.value, "--print", "sysroot")
            .withWorkDirectory(dir.value)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
        val out = when (val run = runTool(cmd, 30_000)) {
            is Outcome.Err -> return run
            is Outcome.Ok -> run.value
        }
        if (out.exitCode != 0) return Outcome.Ok(null)
        val sysroot = out
            .stdout
            .trim()
        val lib = File(sysroot, "lib/rustlib/src/rust/library")
        val source = lib
            .takeIf { File(it, "std/src/lib.rs").exists() }
            ?.let { url(FilePath(it.path)) }
        if (source == null) LOG.info("lite: rust-src missing (rustup component add rust-src)")
        return Outcome.Ok(source)
    }

    private fun findSysrootLibrary(dir: FilePath): Outcome<VfsUrl?, LiteFailure> {
        val rustc = findTool("rustc")
        if (rustc == null) {
            LOG.warn("lite: rustc not found (PATH, \$CARGO_HOME/bin, ~/.cargo/bin)")
            return Outcome.Ok(null)
        }
        return sysrootLibrary(rustc, dir)
    }

    /**
     * A file changed in one of [dirs]: beside the manifest [key], in its workspace root or under it, or beside a
     * member.
     */
    private fun isStale(
        key: EnvironmentKey,
        dirs: Set<File>,
    ): Boolean {
        val dir = File(key.value).parentFile
        // no load gave the root yet: a manifest above can be the one that made the load fail
        val root = workspaceRoots[key] ?: return dirs.any { FileUtil.isAncestor(it, dir, false) }
        if (dir in dirs) return true
        // under the root too: a glob of the workspace (`crates/*`) takes a new crate without a change of the root
        // manifest
        val folder = File(root.value)
        if (dirs.any { FileUtil.isAncestor(folder, it, false) }) return true
        return members[key]
            .orEmpty()
            .any { File(it.value).parentFile in dirs }
    }

    /** Nearest `Cargo.toml` above [file] (same project rule as every language, see [LAYOUT]). */
    private fun owningManifest(file: VirtualFile): File? {
        return runReadActionBlocking { LAYOUT.rootOf(project, file) }
            ?.let { File(it.value, "Cargo.toml") }
            ?.takeIf { it.isFile }
    }

    /** The output of `cargo metadata`; null when no cargo is found, or when each form of the command fails. */
    private fun runCargoMetadata(dir: FilePath): Outcome<String?, LiteFailure> {
        val cargo = findTool("cargo")
        if (cargo == null) {
            if (cargoMissing.compareAndSet(false, true)) LOG.warn("lite: cargo not found (PATH, \$CARGO_HOME/bin, ~/.cargo/bin)")
            return Outcome.Ok(null)
        }
        // `--locked` first: never rewrite the user's Cargo.lock; without it only if the lock is stale.
        val attempts = listOf(
            listOf(
                "metadata",
                "--format-version",
                "1",
                "--locked",
            ),
            listOf("metadata", "--format-version", "1"),
            listOf(
                "metadata",
                "--format-version",
                "1",
                "--no-deps",
            ),
        )
        for (args in attempts) {
            val cmd = GeneralCommandLine(listOf(cargo.value) + args)
                .withWorkDirectory(dir.value)
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
            val out = when (val run = runTool(cmd, 120_000)) {
                is Outcome.Err -> return run
                is Outcome.Ok -> run.value
            }
            if (out.exitCode == 0) return Outcome.Ok(out.stdout)
            val command = args.joinToString(" ")
            val error = withoutCredentials(out.stderr).take(500)
            LOG.info("lite: cargo $command failed: $error")
        }
        return Outcome.Ok(null)
    }

    /** Forgets [key] until the user trusts the project, then loads the crates of the open files. */
    private fun waitForTrust(key: EnvironmentKey) {
        forget(key)
        if (!waitsForTrust.compareAndSet(false, true)) return
        TrustedProjectsListener.onceWhenProjectTrusted(
            this,
        ) {
            waitsForTrust.set(false)
            FileEditorManager
                .getInstance(project)
                .openFiles
                .forEach(::ensureLoadedFor)
        }
    }
}

/** Indexes dependency sources and the standard library so they can be searched and navigated. */
class RsLibraryRootsProvider : LiteLibraryRootsProvider(
    { CargoProjects.getInstance(it) },
)

package me.kevinlot.lite.typescript.resolve

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.impl.DirectoryIndexExcludePolicy
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import me.kevinlot.lite.core.EnvironmentKey
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.FoldersAbove
import me.kevinlot.lite.core.LibraryId
import me.kevinlot.lite.core.LibraryRoot
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.LiteFailure
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.LiteLibrary
import me.kevinlot.lite.core.LiteLibraryRootsProvider
import me.kevinlot.lite.core.LiteText
import me.kevinlot.lite.core.ModificationStamp
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.ProjectLayout
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.core.VfsUrl
import org.jetbrains.annotations.TestOnly

/**
 * A JavaScript/TypeScript project: its root and its declared dependencies in its own `node_modules`. Nothing is
 * installed. Also the `@types` packages and the standard library (`typescript/lib`, else of the global Node).
 */
data class TsProjectEnv(
    val root: ProjectRoot,
    val packages: List<LibraryRoot>,
    val stdlib: LibraryRoot?,
) {
    fun roots(): List<LibraryRoot> {
        return packages + listOfNotNull(stdlib)
    }
}

@Service(Service.Level.PROJECT)
class TsEnvironments(
    project: Project,
) : LiteEnvironments<TsProjectEnv>(
    project,
    "JavaScript",
    LibraryId("lite-js"),
) {
    companion object {
        private const val MAX_PACKAGES = 500

        private val LOG = logger<TsEnvironments>()

        val EXTENSIONS = setOf(
            "ts",
            "tsx",
            "mts",
            "cts",
            "js",
            "jsx",
            "mjs",
            "cjs",
        )

        /** Lock files mark the install root (also of a monorepo); a package or a config marks a project. */
        val LAYOUT = ProjectLayout(
            moduleManifests = listOf(
                "package.json",
                "tsconfig.json",
                "jsconfig.json",
            ),
            outputDirs = setOf(
                "node_modules",
                "dist",
                "build",
                "out",
                "coverage",
                ".next",
                ".nuxt",
                ".svelte-kit",
                ".turbo",
                ".idea",
            ),
            rootManifests = listOf(
                "pnpm-workspace.yaml",
                "package-lock.json",
                "yarn.lock",
                "pnpm-lock.yaml",
                "bun.lock",
                "bun.lockb",
                "lerna.json",
            ),
        )

        /**
         * A comma before a closing bracket (with the spaces and the comments between), or a text or a comment, which
         * stays. One that is not closed goes to the end: to fail there would read the rest again from each quote.
         */
        private val TRAILING_COMMA = Regex(
            """"(?:[^"\\]|\\.)*+"?|//[^\n]*+|/\*(?:[^*]|\*(?!/))*+(?:\*/)?|(,)(?=(?:\s|//[^\n]*+|/\*(?:[^*]|\*(?!/))*+\*/)*+[}\]])""",
        )

        private val SCOPE = Key.create<CachedValue<GlobalSearchScope>>("lite.ts.scope")

        fun getInstance(project: Project): TsEnvironments {
            return project.service()
        }

        /** Declared dependencies (root + workspace packages), their own dependencies, and every `@types` package. */
        fun packagesOf(root: File): List<LibraryRoot> {
            val manifests = listOf(root) + workspaces(root)
            val found = LinkedHashMap<NpmPackageName, File>()
            val queue = ArrayDeque<Dependency>()
            for (dir in manifests) {
                val json = readJson(File(dir, "package.json")) ?: continue
                for (dep in deps(json, dev = true)) queue += Dependency(dep, dir)
            }
            File(root, "node_modules/@types")
                .listFiles()
                ?.filter { it.isDirectory }
                ?.mapNotNull { NpmPackageName.parseOrNull("@types/${it.name}") }
                ?.forEach { queue += Dependency(it, root) }
            while (queue.isNotEmpty() && found.size < MAX_PACKAGES) {
                val (name, from) = queue.removeFirst()
                if (name in found) continue
                val dir = locate(name, from, root) ?: continue
                found[name] = dir
                readJson(File(dir, "package.json"))
                    ?.let { json -> deps(json, dev = false).forEach { queue += Dependency(it, dir) } }
            }
            return found
                .values
                .mapNotNull(::realFile)
                .map { LibraryRoot(it.path) }
                .distinct()
        }

        /** JSON with comments and trailing commas (tsconfig.json). */
        fun parseJson(text: String): Outcome<JsonObject, LiteFailure> {
            val clean = text.replace(
                TRAILING_COMMA,
            ) { match -> match.value.takeIf { match.groups[1] == null }.orEmpty() }
            return LiteText.json(clean)
        }

        /** The object of [file]. A `package.json` that is missing or broken asks for nothing. */
        fun readJson(file: File): JsonObject? {
            val json = when (val text = LiteFiles.readText(file)) {
                is Outcome.Err -> text
                is Outcome.Ok -> parseJson(text.value)
            }
            return when (json) {
                is Outcome.Err -> null
                is Outcome.Ok -> json.value
            }
        }

        /**
         * Lookups of [e]'s project: its files (minus build outputs) plus the libraries of *its* environment (another
         * project's `node_modules` or TypeScript version is never mixed in).
         */
        fun scopeOf(e: PsiElement): GlobalSearchScope {
            val file = e.containingFile?.originalFile ?: return GlobalSearchScope.allScope(e.project)
            return CachedValuesManager.getCachedValue(
                file,
            ) {
                val project = file.project
                val vf = file.virtualFile
                val envs = getInstance(project)
                // a library file sees the libraries (and sources) of the projects that use it
                val users = vf
                    ?.let { f -> envs.all().filter { e -> e.roots().any { it.contains(FilePath(f.path)) } } }
                    .orEmpty()
                val scope = if (users.isNotEmpty()) {
                    val all = GlobalSearchScope.allScope(project)
                    val libraries = users
                        .flatMap { it.roots() }
                        .distinct()
                    val projects = users.map { it.root }
                    TsLookupScope(project, all, libraries, projects)
                } else {
                    val base = LAYOUT.scopeOf(file, SCOPE, TsLibraryOracle)
                    val libraries = envs
                        .envFor(vf)
                        ?.roots()
                        .orEmpty()
                    TsLookupScope(project, base, libraries, null)
                }
                CachedValueProvider.Result.create<GlobalSearchScope>(
                    scope,
                    PsiModificationTracker.MODIFICATION_COUNT,
                    envs.modificationTracker,
                )
            }
        }

        /** The project's `typescript/lib`, else the one installed globally next to `node`. */
        fun stdlibOf(root: File): LibraryRoot? {
            File(root, "node_modules/typescript/lib")
                .takeIf { File(it, "lib.es5.d.ts").isFile }
                ?.let(::realFile)
                ?.let { return LibraryRoot(it.path) }
            val node = PathEnvironmentVariableUtil
                .findFirst("node")
                ?.toFile()
                ?: return null
            val prefix = realFile(node)?.parentFile?.parentFile ?: return null
            return File(
                prefix,
                "lib/node_modules/typescript/lib",
            )
                .takeIf { File(it, "lib.es5.d.ts").isFile }
                ?.let(::realFile)
                ?.let { LibraryRoot(it.path) }
        }

        private fun deps(
            json: JsonObject,
            dev: Boolean,
        ): List<NpmPackageName> {
            val devDependencies = "devDependencies".takeIf { dev }
            return listOfNotNull(
                "dependencies",
                "peerDependencies",
                "optionalDependencies",
                devDependencies,
            )
                .flatMap {
                    TsJsonFiles
                        .obj(json, it)
                        ?.keySet()
                        .orEmpty()
                }
                .mapNotNull(NpmPackageName::parseOrNull)
        }

        /**
         * Whether [dir] is the package [name]: a folder inside [root] (pnpm links into `node_modules/.pnpm`), or one
         * whose `package.json` has this name (`npm link`). Another link would make any folder a library root.
         */
        private fun isPackageOf(
            dir: File,
            name: NpmPackageName,
            root: File,
        ): Boolean {
            if (LiteFiles.isInside(dir, root)) return true
            val written = readJson(File(dir, "package.json"))
                ?.get("name")
                ?.takeIf { it.isJsonPrimitive }
            return written?.asString == name.value
        }

        /**
         * `node_modules/<name>` next to [from], then in its parents up to [root] (never above). A [from] out of [root]
         * finds nothing: the packages of another project would become library roots.
         */
        private fun locate(
            name: NpmPackageName,
            from: File,
            root: File,
        ): File? {
            val top = root
                .toPath()
                .normalize()
            var dir: File? = from
            while (dir != null && dir.toPath().normalize().startsWith(top)) {
                File(dir, "node_modules/$name")
                    .takeIf { it.isDirectory && isPackageOf(it, name, root) }
                    ?.let { return it }
                dir = dir.parentFile
            }
            return null
        }

        /** [file] after its links are followed; null when they lead nowhere: this folder is then no library. */
        private fun realFile(file: File): File? {
            return when (val real = LiteFiles.canonical(file)) {
                is Outcome.Err -> {
                    LOG.warn("lite: ${real.failure.message}")
                    null
                }
                is Outcome.Ok -> real.value
            }
        }

        /**
         * `"workspaces"` patterns (or `{ "packages": [...] }`): one level of `*` is expanded. Only the folders inside
         * [root]: a pattern that starts with `../` would list the other projects of the user.
         */
        private fun workspaces(root: File): List<File> {
            val json = readJson(File(root, "package.json")) ?: return emptyList()
            val ws = json.get("workspaces") ?: return emptyList()
            val packages = if (ws.isJsonObject) ws.asJsonObject.get("packages") else ws
            val patterns = packages
                ?.takeIf { it.isJsonArray }
                ?.asJsonArray
                ?.mapNotNull { (it as? JsonPrimitive)?.asString }
                .orEmpty()
            return patterns
                .flatMap { p ->
                    if (p.endsWith("/*")) {
                        val parent = p.removeSuffix("/*")
                        File(root, parent)
                            .listFiles()
                            ?.toList()
                            .orEmpty()
                    } else {
                        listOf(File(root, p))
                    }
                }
                .filter { File(it, "package.json").isFile && LiteFiles.isInside(it, root) }
        }
    }

    fun all(): Collection<TsProjectEnv> {
        return loaded.values
    }

    fun envFor(file: VirtualFile?): TsProjectEnv? {
        return file
            ?.let { projectRoot(it) }
            ?.let { loaded[it.asKey()] }
    }

    /** The folders from [start] up to the root of the project of [file]. Only the nearest one without a project. */
    fun foldersOf(
        file: VirtualFile,
        start: VirtualFile? = file.parent,
    ): FoldersAbove {
        val root = projectRoot(file) ?: ProjectRoot(start?.path.orEmpty())
        return FoldersAbove.upTo(root, start)
    }

    override fun keyOf(file: VirtualFile): EnvironmentKey? {
        if (file.extension !in EXTENSIONS) return null
        return projectRoot(file)?.asKey()
    }

    override fun libraries(find: (VfsUrl) -> VirtualFile?): List<LiteLibrary> {
        val packages = all()
            .flatMap { it.packages }
            .distinct()
            .mapNotNull { find(it.url) }
        val stdlib = all()
            .mapNotNull { it.stdlib }
            .distinct()
            .mapNotNull { find(it.url) }
        val dependencies = LiteLibrary.of(
            "node_modules",
            packages,
        ) { dir, name -> dir && name == "node_modules" }
        val typescript = LiteLibrary.of(
            "TypeScript library",
            stdlib,
        ) { dir, name -> !dir && !name.endsWith(".d.ts") }
        return listOfNotNull(dependencies, typescript)
    }

    fun projectRoot(file: VirtualFile): ProjectRoot? {
        return LAYOUT.diskRootOf(project, file)
    }

    override fun read(key: EnvironmentKey): Outcome<TsProjectEnv, LiteFailure> {
        val dir = File(key.value)
        val packages = packagesOf(dir)
        val stdlib = stdlibOf(dir)
        val env = TsProjectEnv(ProjectRoot(key.value), packages, stdlib)
        LOG.info("lite: js project $key, ${env.packages.size} packages, stdlib=${env.stdlib}")
        return Outcome.Ok(env)
    }

    @TestOnly
    fun setForTests(env: TsProjectEnv) {
        put(env.root.asKey(), env)
    }

    /** A manifest or lock file changed (`npm install`): the projects that hold it. */
    override fun staleKeys(
        changed: Collection<FilePath>,
        keys: Set<EnvironmentKey>,
    ): Collection<EnvironmentKey> {
        val dirs = changed.map { it.parent }
        return keys.filter { key ->
            val root = FilePath(key.value)
            dirs.any { it == root || it.isBelow(root) }
        }
    }

    /** The package [name], that the `package.json` of [dir] asks for. */
    private data class Dependency(
        val name: NpmPackageName,
        val dir: File,
    )
}

/** `node_modules` of every package under the content roots is excluded (only declared dependencies are indexed). */
class TsExcludePolicy(
    private val project: Project,
) : DirectoryIndexExcludePolicy {
    override fun getExcludeUrlsForProject(): Array<String> {
        val out = mutableListOf<String>()

        fun walk(
            dir: VirtualFile,
            depth: Int,
        ) {
            if (dir.findChild("package.json") != null) {
                dir
                    .findChild("node_modules")
                    ?.takeIf { it.isDirectory }
                    ?.let { out += it.url }
            }
            if (depth == 0) return
            for (c in dir.children) if (c.isDirectory && c.name != "node_modules" && !c.name.startsWith(".")) walk(
                c,
                depth - 1,
            )
        }
        ProjectRootManager
            .getInstance(project)
            .contentRoots
            .forEach { walk(it, 3) }
        return out.toTypedArray()
    }
}

/** Packages are indexed as libraries (sources), without their nested `node_modules`; TypeScript's lib: `.d.ts` only. */
class TsLibraryRootsProvider : LiteLibraryRootsProvider(
    { TsEnvironments.getInstance(it) },
)

/** Parsed `package.json` / `tsconfig.json`, cached by modification stamp. */
object TsJsonFiles {
    private val cache = ConcurrentHashMap<FilePath, Read>()

    fun obj(
        json: JsonElement?,
        key: String,
    ): JsonObject? {
        return json
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?.get(key)
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
    }

    /** The object of [file]. A config that is broken is the same as none. */
    fun read(file: VirtualFile): JsonObject? {
        val path = FilePath(file.path)
        val stamp = ModificationStamp.of(file)
        cache[path]?.let { (s, json) -> if (s == stamp) return json }
        val parsed = when (val text = LiteFiles.loadText(file)) {
            is Outcome.Err -> text
            is Outcome.Ok -> TsEnvironments.parseJson(text.value)
        }
        val json = when (parsed) {
            is Outcome.Err -> null
            is Outcome.Ok -> parsed.value
        }
        cache[path] = Read(stamp, json)
        return json
    }

    fun string(
        json: JsonObject?,
        key: String,
    ): String? {
        return json
            ?.get(key)
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
    }

    /** The content of a file when its modification stamp was [stamp]; null when it is no JSON object. */
    private data class Read(
        val stamp: ModificationStamp,
        val json: JsonObject?,
    )
}

/**
 * Project sources (of [projects], or those of [base]) plus only the given [libraries]: never typings other plugins
 * index (HTTP Client's…), another project's `node_modules`, or another TypeScript version.
 */
private class TsLookupScope(
    project: Project,
    private val base: GlobalSearchScope,
    private val libraries: List<LibraryRoot>,
    private val projects: List<ProjectRoot>?,
) : GlobalSearchScope(
    project,
) {
    private val index = ProjectFileIndex.getInstance(project)

    override fun contains(file: VirtualFile): Boolean {
        val path = FilePath(file.path)
        if (libraries.any { it.contains(path) }) return true
        if (!index.isInContent(file) || index.isInLibrary(file)) return false
        return projects?.any { it.contains(path) } ?: base.contains(file)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is TsLookupScope) return false
        return other.base == base && other.libraries == libraries && other.projects == projects
    }

    override fun hashCode(): Int {
        return (base.hashCode() * 31 + libraries.hashCode()) * 31 + projects.hashCode()
    }

    override fun isSearchInLibraries(): Boolean {
        return true
    }

    override fun isSearchInModuleContent(aModule: Module): Boolean {
        return true
    }
}

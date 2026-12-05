package me.kevinlot.lite.typescript.resolve

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.roots.impl.DirectoryIndexExcludePolicy
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import me.kevinlot.lite.core.LiteEnvironment
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.LiteGenerations
import me.kevinlot.lite.core.LiteLibrary
import me.kevinlot.lite.core.LiteLibraryRoots
import me.kevinlot.lite.core.ProjectLayout
import java.io.File
import java.io.StringReader
import java.util.concurrent.ConcurrentHashMap

/**
 * A JavaScript/TypeScript project: its root and the dependencies it declares, found in its own `node_modules`
 * (nothing is installed or downloaded): every declared package (+ their dependencies), every `@types` package, and
 * the TypeScript standard library (the `.d.ts` files of `typescript/lib`, else the one of the global Node installation).
 */
data class TsProjectEnv(
    val root: String,
    val packages: List<String>,
    val stdlib: String?,
) {
    fun roots(): List<String> = packages + listOfNotNull(stdlib)
}

@Service(Service.Level.PROJECT)
class TsEnvironments(
    private val project: Project,
) : LiteEnvironment {
    val modificationTracker = SimpleModificationTracker()
    private val envs = ConcurrentHashMap<String, TsProjectEnv>()
    private val generations = LiteGenerations()
    private val loading = ConcurrentHashMap.newKeySet<String>()

    fun envFor(file: VirtualFile?): TsProjectEnv? = file?.let { projectRoot(it) }?.let { envs[it] }

    fun all(): Collection<TsProjectEnv> = envs.values

    @org.jetbrains.annotations.TestOnly
    fun setForTests(env: TsProjectEnv) {
        envs[env.root] = env
        modificationTracker.incModificationCount()
    }

    override fun ensureLoadedFor(file: VirtualFile) {
        if (file.extension !in EXTENSIONS) return
        val root = projectRoot(file) ?: return
        if (envs.containsKey(root) || !loading.add(root)) return
        ApplicationManager.getApplication().executeOnPooledThread { load(root) }
    }

    /**
     * A manifest or lock file changed (`npm install`): the dependencies of its project are read again, also while a load
     * runs, which may have read the files before the change (SECURITY-REPORT.md, S31).
     */
    override fun reload(changed: Collection<String>) {
        val dirs = changed.map { it.substringBeforeLast('/') }
        envs.keys.filter { root -> dirs.any { it == root || it.startsWith("$root/") } }.forEach { root ->
            ApplicationManager.getApplication().executeOnPooledThread { load(root) }
        }
    }

    fun projectRoot(file: VirtualFile): String? {
        if (file.fileSystem != LocalFileSystem.getInstance() && file.fileSystem.protocol != "temp") return null
        return runReadActionBlocking { LAYOUT.rootOf(project, file) }
    }

    private fun load(root: String) {
        try {
            val number = generations.next(root)
            val env = TsProjectEnv(root, packagesOf(File(root)), stdlibOf(File(root)))
            // a load that started before a newer one writes nothing (SECURITY-REPORT.md, S31, S32)
            if (!generations.ifLatest(root, number) { envs[root] = env }) return
            LOG.info("lite: js project $root, ${env.packages.size} packages, stdlib=${env.stdlib}")
            publish()
        } catch (e: Exception) {
            LOG.warn("lite: cannot inspect js project $root", e)
        } finally {
            loading.remove(root)
        }
    }

    private fun publish() {
        modificationTracker.incModificationCount()
        val fs = LocalFileSystem.getInstance()
        val roots = envs.values.flatMap { it.roots() }.mapNotNull { fs.refreshAndFindFileByPath(it) }
        LiteLibraryRoots.changed(project, "JavaScript", emptyList(), roots, "lite-js")
    }

    companion object {
        private val LOG = logger<TsEnvironments>()
        val EXTENSIONS = setOf("ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs")

        /** Lock files mark the install root (also of a monorepo); a package or a config marks a project. */
        val LAYOUT = ProjectLayout(
            rootManifests = listOf(
                "pnpm-workspace.yaml",
                "package-lock.json",
                "yarn.lock",
                "pnpm-lock.yaml",
                "bun.lock",
                "bun.lockb",
                "lerna.json",
            ),
            moduleManifests = listOf("package.json", "tsconfig.json", "jsconfig.json"),
            outputDirs = setOf("node_modules", "dist", "build", "out", "coverage", ".next", ".nuxt", ".svelte-kit", ".turbo", ".idea"),
        )

        fun getInstance(project: Project): TsEnvironments = project.service()

        private const val MAX_PACKAGES = 500

        /** Declared dependencies (root + workspace packages), their own dependencies, and every `@types` package. */
        fun packagesOf(root: File): List<String> {
            val manifests = listOf(root) + workspaces(root)
            val found = LinkedHashMap<String, File>()
            val queue = ArrayDeque<Pair<String, File>>()
            for (dir in manifests) {
                val json = readJson(File(dir, "package.json")) ?: continue
                for (dep in deps(json, dev = true)) queue += dep to dir
            }
            File(root, "node_modules/@types").listFiles()?.filter { it.isDirectory }?.forEach { queue += "@types/${it.name}" to root }
            while (queue.isNotEmpty() && found.size < MAX_PACKAGES) {
                val (name, from) = queue.removeFirst()
                if (name in found || !isPackageName(name)) continue
                val dir = locate(name, from, root) ?: continue
                found[name] = dir
                readJson(File(dir, "package.json"))?.let { json -> deps(json, dev = false).forEach { queue += it to dir } }
            }
            return found.values.map { it.canonicalPath }.distinct()
        }

        /**
         * Whether [name] is a package name: one part, or `@scope/` and one part; never `.` or `..`, which would lead out of
         * `node_modules` and make any folder a library root (SECURITY-REPORT.md, S12).
         */
        private fun isPackageName(name: String): Boolean {
            val parts = name.split('/')
            val scoped = parts.size == 2 && parts[0].startsWith("@")
            if (parts.size != 1 && !scoped) return false
            return parts.none { it.isEmpty() || it == "." || it == ".." || it == "@" || '\\' in it }
        }

        /**
         * `node_modules/<name>` next to [from], then in its parents up to [root] (never above). A [from] out of [root] finds
         * nothing: the packages of another project would become library roots (SECURITY-REPORT.md, S21).
         */
        private fun locate(
            name: String,
            from: File,
            root: File,
        ): File? {
            val top = root.toPath().normalize()
            var dir: File? = from
            while (dir != null && dir.toPath().normalize().startsWith(top)) {
                File(dir, "node_modules/$name").takeIf { it.isDirectory && isPackageOf(it, name, root) }?.let { return it }
                dir = dir.parentFile
            }
            return null
        }

        /**
         * Whether [dir] is the package [name]: a folder inside [root] (pnpm links into `node_modules/.pnpm`), or one whose
         * `package.json` has this name (`npm link`). Another link would make any folder a library root (SECURITY-REPORT.md, S18).
         */
        private fun isPackageOf(
            dir: File,
            name: String,
            root: File,
        ): Boolean {
            if (dir.canonicalFile.startsWith(root.canonicalFile)) return true
            return readJson(File(dir, "package.json"))?.get("name")?.takeIf { it.isJsonPrimitive }?.asString == name
        }

        private fun deps(
            json: JsonObject,
            dev: Boolean,
        ): List<String> {
            return listOfNotNull("dependencies", "peerDependencies", "optionalDependencies", "devDependencies".takeIf { dev })
                .flatMap { json.getAsJsonObject(it)?.keySet().orEmpty() }
        }

        /**
         * `"workspaces"` patterns (or `{ "packages": [...] }`): one level of `*` is expanded. Only the folders inside [root]:
         * a pattern that starts with `../` would list the other projects of the user (SECURITY-REPORT.md, S21).
         */
        private fun workspaces(root: File): List<File> {
            val json = readJson(File(root, "package.json")) ?: return emptyList()
            val ws = json.get("workspaces") ?: return emptyList()
            val packages = when {
                ws.isJsonObject -> ws.asJsonObject.get("packages")
                else -> ws
            }
            val patterns = packages?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asString }.orEmpty()
            val home = root.canonicalFile
            return patterns
                .flatMap { p ->
                    when {
                        p.endsWith("/*") -> File(root, p.removeSuffix("/*")).listFiles()?.toList().orEmpty()
                        else -> listOf(File(root, p))
                    }
                }
                .filter { File(it, "package.json").isFile && it.canonicalFile.startsWith(home) }
        }

        /** The project's `typescript/lib`, else the one installed globally next to `node`. */
        fun stdlibOf(root: File): String? {
            File(root, "node_modules/typescript/lib").takeIf { File(it, "lib.es5.d.ts").isFile }?.let { return it.canonicalPath }
            val node = com.intellij.execution.configurations.PathEnvironmentVariableUtil.findFirst("node")?.toFile() ?: return null
            val prefix = node.canonicalFile.parentFile?.parentFile ?: return null
            return File(prefix, "lib/node_modules/typescript/lib").takeIf { File(it, "lib.es5.d.ts").isFile }?.canonicalPath
        }

        fun readJson(file: File): JsonObject? {
            return try {
                LiteFiles.readText(file)?.let(::parseJson)
            } catch (_: Exception) {
                null
            }
        }

        private val TRAILING_COMMA = Regex(",\\s*([}\\]])")

        /** JSON with comments and trailing commas (tsconfig.json). */
        fun parseJson(text: String): JsonObject? {
            return try {
                val reader = JsonReader(StringReader(text.replace(TRAILING_COMMA, "$1"))).apply { strictness = Strictness.LENIENT }
                JsonParser.parseReader(reader).takeIf { it.isJsonObject }?.asJsonObject
            } catch (_: Exception) {
                null
            }
        }

        // ------------------------------------------------------------ scope

        private val SCOPE = Key.create<CachedValue<GlobalSearchScope>>("lite.ts.scope")

        /**
         * Lookups of [e]'s project: its files (minus build outputs) plus the libraries of *its* environment
         * (another project's `node_modules` or TypeScript version is never mixed in).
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
                val users = vf?.let { f -> envs.all().filter { e -> e.roots().any { f.path.startsWith("$it/") } } }.orEmpty()
                val scope = when {
                    users.isNotEmpty() -> {
                        TsLookupScope(
                            project,
                            GlobalSearchScope.allScope(project),
                            users.flatMap { it.roots() }.distinct(),
                            users.map { it.root },
                        )
                    }
                    else -> TsLookupScope(project, LAYOUT.scopeOf(file, SCOPE, TsLibraryOracle), envs.envFor(vf)?.roots().orEmpty(), null)
                }
                CachedValueProvider.Result.create<GlobalSearchScope>(
                    scope,
                    PsiModificationTracker.MODIFICATION_COUNT,
                    envs.modificationTracker,
                )
            }
        }
    }
}

/**
 * Project sources (of [projects], or those of [base]) plus only the given [libraries]: never typings other
 * plugins index (HTTP Client's…), another project's `node_modules`, or another TypeScript version.
 */
private class TsLookupScope(
    project: Project,
    private val base: GlobalSearchScope,
    private val libraries: List<String>,
    private val projects: List<String>?,
) : GlobalSearchScope(project) {
    private val index = com.intellij.openapi.roots.ProjectFileIndex.getInstance(project)
    private val libraryPrefixes = libraries.map { "$it/" }
    private val projectPrefixes = projects?.map { "$it/" }

    override fun contains(file: VirtualFile): Boolean {
        val path = file.path
        if (libraryPrefixes.any { path.startsWith(it) }) return true
        if (!index.isInContent(file) || index.isInLibrary(file)) return false
        return projectPrefixes?.any { path.startsWith(it) } ?: base.contains(file)
    }

    override fun isSearchInModuleContent(aModule: com.intellij.openapi.module.Module) = true

    override fun isSearchInLibraries() = true

    override fun equals(other: Any?): Boolean {
        if (other !is TsLookupScope) return false
        return other.base == base && other.libraries == libraries && other.projects == projects
    }

    override fun hashCode() = (base.hashCode() * 31 + libraries.hashCode()) * 31 + projects.hashCode()
}

/** Packages are indexed as libraries (sources), without their nested `node_modules`; TypeScript's lib: `.d.ts` only. */
class TsLibraryRootsProvider : AdditionalLibraryRootsProvider() {
    override fun getAdditionalProjectLibraries(project: Project): Collection<SyntheticLibrary> {
        val fs = LocalFileSystem.getInstance()
        val envs = TsEnvironments.getInstance(project).all()
        val packages = envs.flatMap { it.packages }.distinct().mapNotNull { fs.findFileByPath(it) }
        val stdlib = envs.mapNotNull { it.stdlib }.distinct().mapNotNull { fs.findFileByPath(it) }
        return listOfNotNull(
            LiteLibrary.of("node_modules", packages) { dir, name -> dir && name == "node_modules" },
            LiteLibrary.of("TypeScript library", stdlib) { dir, name -> !dir && !name.endsWith(".d.ts") },
        )
    }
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
            if (dir.findChild("package.json") != null) dir.findChild("node_modules")?.takeIf { it.isDirectory }?.let { out += it.url }
            if (depth == 0) return
            for (c in dir.children) if (c.isDirectory && c.name != "node_modules" && !c.name.startsWith(".")) walk(c, depth - 1)
        }
        ProjectRootManager.getInstance(project).contentRoots.forEach { walk(it, 3) }
        return out.toTypedArray()
    }
}

/** Parsed `package.json` / `tsconfig.json`, cached by modification stamp. */
object TsJsonFiles {
    private val cache = ConcurrentHashMap<String, Pair<Long, JsonObject?>>()

    fun read(file: VirtualFile): JsonObject? {
        val stamp = file.modificationStamp
        cache[file.path]?.let { (s, json) -> if (s == stamp) return json }
        val json = try {
            TsEnvironments.parseJson(String(file.contentsToByteArray(), Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
        cache[file.path] = stamp to json
        return json
    }

    fun string(
        json: JsonObject?,
        key: String,
    ): String? = json?.get(key)?.takeIf { it.isJsonPrimitive }?.asString

    fun obj(
        json: JsonElement?,
        key: String,
    ): JsonObject? = json?.takeIf { it.isJsonObject }?.asJsonObject?.get(key)?.takeIf { it.isJsonObject }?.asJsonObject
}

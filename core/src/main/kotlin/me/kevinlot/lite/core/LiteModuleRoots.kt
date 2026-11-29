package me.kevinlot.lite.core

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ContentEntry
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.concurrency.AppExecutorUtil
import org.jetbrains.jps.model.java.JavaResourceRootType
import org.jetbrains.jps.model.java.JavaSourceRootType
import org.jetbrains.jps.model.java.JpsJavaExtensionService

/** What a root is to the IDE: code, test code, data, code a build generated, or a folder it does not index. */
enum class RootKind { SOURCE, TEST, RESOURCE, TEST_RESOURCE, GENERATED, EXCLUDED }

/** The roots a build manifest gives its folder, in place of the import of the official plugins (Gradle, Cargo…). */
data class ModuleRoots(
    val sources: List<VirtualFile> = emptyList(),
    val tests: List<VirtualFile> = emptyList(),
    val resources: List<VirtualFile> = emptyList(),
    val testResources: List<VirtualFile> = emptyList(),
    val generated: List<VirtualFile> = emptyList(),
    val excluded: List<VirtualFile> = emptyList(),
) {
    /** Every root once (a folder found by two rules of a build counts once). */
    fun all(): List<Pair<VirtualFile, RootKind>> =
        (sources.map { it to RootKind.SOURCE } + tests.map { it to RootKind.TEST } + resources.map { it to RootKind.RESOURCE } +
            testResources.map { it to RootKind.TEST_RESOURCE } + generated.map { it to RootKind.GENERATED } + excluded.map { it to RootKind.EXCLUDED }).distinct()

    operator fun plus(other: ModuleRoots) = ModuleRoots(
        sources + other.sources, tests + other.tests, resources + other.resources, testResources + other.testResources,
        generated + other.generated, excluded + other.excluded,
    )
}

/**
 * A language's build manifests and the roots they give their folder. Registered as a `postStartupActivity`: it
 * watches its manifests in the opened project ([LiteModuleRoots]).
 */
abstract class ModuleRootsRule : ProjectActivity {
    /** File names of its manifests (`Cargo.toml`); `*.tf` stands for every file of that extension. */
    abstract val manifests: Set<String>

    /** The roots [manifest] gives its folder; folders that do not exist are left out (see [dirs]). */
    abstract fun rootsOf(manifest: VirtualFile): ModuleRoots

    fun isManifest(name: String): Boolean =
        name in manifests || manifests.any { it.startsWith("*.") && name.endsWith(it.substring(1)) }

    override suspend fun execute(project: Project) {
        // tests call LiteModuleRoots.update: the light project is shared by the tests of a module
        if (ApplicationManager.getApplication().isUnitTestMode) return
        LiteModuleRoots.watch(project, this)
    }
}

/** The folders at [paths] below this one, those that exist. */
fun VirtualFile.dirs(vararg paths: String): List<VirtualFile> = dirs(paths.asList())

fun VirtualFile.dirs(paths: Iterable<String>): List<VirtualFile> = paths.mapNotNull { at(it)?.takeIf { dir -> dir.isDirectory } }.distinct()

private fun VirtualFile.at(path: String): VirtualFile? {
    if (path.isEmpty()) return this
    return findFileByRelativePath(path)
}

/**
 * Adds to the modules of a project the roots its manifests give that they lack, as the import of a build tool does,
 * without one. A root is only ever added: one marked by hand, by an earlier import or orphaned stays as it is.
 */
object LiteModuleRoots {
    /** Folders whose manifests are not the project's own: dependencies, build outputs, caches. */
    private val FOREIGN = setOf(
        ".git", "node_modules", "target", "build", "dist", "out", ".dart_tool", ".venv", "venv", "site-packages", ".tox",
        ".terraform", ".terragrunt-cache", ".gradle",
    )

    /** Updates the roots now, then each time a manifest changes or a folder appears (`target/` after a build…). */
    fun watch(project: Project, rule: ModuleRootsRule) {
        schedule(project, rule)
        project.messageBus.connect(project).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                if (events.any { rule.isManifest(it.path.substringAfterLast('/')) || (it is VFileCreateEvent && it.isDirectory) }) schedule(project, rule)
            }
        })
    }

    private fun schedule(project: Project, rule: ModuleRootsRule) {
        ReadAction.nonBlocking<List<Pair<Module, Pair<VirtualFile, RootKind>>>> { plan(project, rule) }
            .inSmartMode(project)
            .expireWith(project)
            .coalesceBy(project, rule)
            .finishOnUiThread(ModalityState.nonModal()) { apply(it) }
            .submit(AppExecutorUtil.getAppExecutorService())
    }

    /** Updates the roots at once (on the UI thread, in smart mode): what the tests call. */
    fun update(project: Project, rule: ModuleRootsRule) = apply(runReadAction { plan(project, rule) })

    /** The roots that [rule]'s manifests give and the project lacks, each with the module whose content holds it. */
    fun plan(project: Project, rule: ModuleRootsRule): List<Pair<Module, Pair<VirtualFile, RootKind>>> {
        val index = ProjectFileIndex.getInstance(project)
        val scope = GlobalSearchScope.projectScope(project)
        val manifests = rule.manifests.flatMap { filesNamed(project, it, scope) }
        return manifests.filter { !index.isExcluded(it) && !isForeign(index, it) }.sortedBy { it.path }
            .flatMap { rule.rootsOf(it).all() }.distinct()
            .filter { (dir, kind) -> !index.isExcluded(dir) && (kind == RootKind.EXCLUDED || index.getSourceRootForFile(dir) != dir) }
            .mapNotNull { root -> index.getModuleForFile(root.first)?.let { it to root } }
    }

    private fun filesNamed(project: Project, name: String, scope: GlobalSearchScope): Collection<VirtualFile> {
        if (name.startsWith("*.")) return FilenameIndex.getAllFilesByExt(project, name.substring(2), scope)
        return FilenameIndex.getVirtualFilesByName(name, scope)
    }

    private fun isForeign(index: ProjectFileIndex, manifest: VirtualFile): Boolean {
        val content = index.getContentRootForFile(manifest) ?: return true
        return generateSequence(manifest.parent) { it.parent }.takeWhile { it != content }.any { it.name in FOREIGN }
    }

    private fun apply(plan: List<Pair<Module, Pair<VirtualFile, RootKind>>>) {
        for ((module, roots) in plan.groupBy({ it.first }, { it.second })) {
            if (module.isDisposed) continue
            ModuleRootModificationUtil.updateModel(module) { model ->
                for ((dir, kind) in roots) {
                    val entry = model.contentEntries.firstOrNull { e -> e.file?.let { VfsUtilCore.isAncestor(it, dir, false) } == true } ?: continue
                    if (entry.sourceFolders.any { it.url == dir.url } || entry.excludeFolderUrls.contains(dir.url)) continue
                    add(entry, dir, kind)
                }
            }
        }
    }

    private fun add(entry: ContentEntry, dir: VirtualFile, kind: RootKind) {
        when (kind) {
            RootKind.SOURCE -> entry.addSourceFolder(dir, false)
            RootKind.TEST -> entry.addSourceFolder(dir, true)
            RootKind.RESOURCE -> entry.addSourceFolder(dir, JavaResourceRootType.RESOURCE)
            RootKind.TEST_RESOURCE -> entry.addSourceFolder(dir, JavaResourceRootType.TEST_RESOURCE)
            RootKind.GENERATED -> entry.addSourceFolder(dir, JavaSourceRootType.SOURCE, JpsJavaExtensionService.getInstance().createSourceRootProperties("", true))
            RootKind.EXCLUDED -> entry.addExcludeFolder(dir)
        }
    }

    private val PACKAGE = Regex("""^\s*package\s+([\w.]+)""", RegexOption.MULTILINE)
    private val JVM_SOURCES = setOf("java", "kt", "groovy", "scala")

    /**
     * The package roots below [dir] (code a build generated, `build/generated/…`): the folder each source file's
     * `package` declaration starts from, as the IDE's own detection of source roots does.
     */
    fun packageRoots(dir: VirtualFile, maxDepth: Int = 12): List<VirtualFile> {
        val roots = mutableListOf<VirtualFile>()
        fun visit(d: VirtualFile, depth: Int) {
            if (depth > maxDepth || roots.any { VfsUtilCore.isAncestor(it, d, false) }) return
            val source = d.children.firstOrNull { !it.isDirectory && it.extension in JVM_SOURCES }
            if (source != null) {
                val pkg = PACKAGE.find(VfsUtilCore.loadText(source, 4096))?.groupValues?.get(1)?.split('.').orEmpty()
                var root: VirtualFile? = d
                for (part in pkg.asReversed()) root = root?.takeIf { it.name == part }?.parent
                root?.takeIf { VfsUtilCore.isAncestor(dir, it, false) }?.let { roots += it; return }
            }
            for (c in d.children) if (c.isDirectory) visit(c, depth + 1)
        }
        visit(dir, 0)
        return roots
    }

    /**
     * The source sets of a JVM build at [dir] (Gradle, Maven, sbt), `src/<set>/<language>`: `src/main/kotlin`,
     * `src/test/java`, `src/integrationTest/java`, `src/upstream/java`; a set named `test…` or `…Test` holds tests.
     */
    fun sourceSets(dir: VirtualFile, languages: Set<String>): ModuleRoots {
        val sets = dir.findChild("src")?.children?.filter { it.isDirectory }.orEmpty()
        fun isTest(set: VirtualFile) = set.name.startsWith("test") || set.name.endsWith("Test")
        val code = sets.flatMap { set -> set.children.filter { it.isDirectory && it.name in languages }.map { set to it } }
        val data = sets.mapNotNull { set -> set.findChild("resources")?.takeIf { it.isDirectory }?.let { set to it } }
        return ModuleRoots(
            sources = code.filter { !isTest(it.first) }.map { it.second }, tests = code.filter { isTest(it.first) }.map { it.second },
            resources = data.filter { !isTest(it.first) }.map { it.second }, testResources = data.filter { isTest(it.first) }.map { it.second },
        )
    }
}

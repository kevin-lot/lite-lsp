package me.kevinlot.lite.core

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ContentEntry
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.concurrency.AppExecutorUtil
import org.jetbrains.jps.model.java.JavaResourceRootType
import org.jetbrains.jps.model.java.JavaSourceRootType
import org.jetbrains.jps.model.java.JpsJavaExtensionService

/** What a root is to the IDE: code, test code, data, code a build generated, or a folder it does not index. */
enum class RootKind {
    SOURCE,
    TEST,
    RESOURCE,
    TEST_RESOURCE,
    GENERATED,
    EXCLUDED,
}

data class ModuleRoot(
    val dir: VirtualFile,
    val kind: RootKind,
)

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
    fun all(): List<ModuleRoot> {
        return listOf(
            sources to RootKind.SOURCE,
            tests to RootKind.TEST,
            resources to RootKind.RESOURCE,
            testResources to RootKind.TEST_RESOURCE,
            generated to RootKind.GENERATED,
            excluded to RootKind.EXCLUDED,
        )
            .flatMap { (dirs, kind) -> dirs.map { ModuleRoot(it, kind) } }
            .distinct()
    }

    operator fun plus(other: ModuleRoots): ModuleRoots {
        return ModuleRoots(
            sources + other.sources,
            tests + other.tests,
            resources + other.resources,
            testResources + other.testResources,
            generated + other.generated,
            excluded + other.excluded,
        )
    }
}

/** A root that the project lacks, with the module whose content holds it. */
data class PlannedRoot(
    val module: Module,
    val root: ModuleRoot,
)

/**
 * Adds to the modules of a project the roots its manifests give that they lack, as the import of a build tool does,
 * without one. A root is only ever added: one marked by hand, by an earlier import or orphaned stays as it is.
 */
object LiteModuleRoots {
    /** Folders whose manifests are not the project's own: dependencies, build outputs, caches. */
    private val FOREIGN = setOf(
        ".git",
        "node_modules",
        "target",
        "build",
        "dist",
        "out",
        ".dart_tool",
        ".venv",
        "venv",
        "site-packages",
        ".tox",
        ".terraform",
        ".terragrunt-cache",
        ".gradle",
    )

    private val PACKAGE = Regex(
        """^[ \t]*package\s+([\w.]+)""",
        RegexOption.MULTILINE,
    )

    private val JVM_SOURCES = setOf("java", "kt", "groovy", "scala")

    /**
     * The package roots below [dir] (code a build generated, `build/generated/…`): the folder each source file's
     * `package` declaration starts from, as the IDE's own detection of source roots does.
     */
    fun packageRoots(
        dir: VirtualFile,
        maxDepth: Int = 12,
    ): List<VirtualFile> {
        val roots = mutableListOf<VirtualFile>()

        fun visit(
            d: VirtualFile,
            depth: Int,
        ) {
            if (depth > maxDepth || roots.any { VfsUtilCore.isAncestor(it, d, false) }) return
            val root = d
                .children
                .firstOrNull { !it.isDirectory && it.extension in JVM_SOURCES }
                ?.let { packageRoot(d, it) }
            if (root != null && VfsUtilCore.isAncestor(dir, root, false)) {
                roots += root
                return
            }
            for (c in d.children) if (c.isDirectory) visit(c, depth + 1)
        }
        visit(dir, 0)
        return roots
    }

    /** The roots that [rule]'s manifests give and the project lacks, each with the module whose content holds it. */
    fun plan(
        project: Project,
        rule: BuildManifests,
    ): List<PlannedRoot> {
        val index = ProjectFileIndex.getInstance(project)
        val scope = GlobalSearchScope.projectScope(project)
        return rule
            .manifests
            .flatMap { filesNamed(project, it, scope) }
            .filter { !index.isExcluded(it) && !isForeign(index, it) }
            .sortedBy { it.path }
            .flatMap { rule.rootsOf(it).all() }
            .distinct()
            .filter { (dir, kind) -> !index.isExcluded(dir) && (
                kind == RootKind.EXCLUDED
                || index.getSourceRootForFile(dir) != dir
            ) }
            .mapNotNull { root -> index.getModuleForFile(root.dir)?.let { PlannedRoot(it, root) } }
    }

    /**
     * The source sets of a JVM build at [dir] (Gradle, Maven, sbt), `src/<set>/<language>`: `src/main/kotlin`,
     * `src/test/java`, `src/integrationTest/java`, `src/upstream/java`; a set named `test…` or `…Test` holds tests.
     */
    fun sourceSets(
        dir: VirtualFile,
        languages: Set<String>,
    ): ModuleRoots {
        val sets = dir
            .findChild("src")
            ?.children
            ?.filter { it.isDirectory }
            .orEmpty()
        val (testSets, mainSets) = sets.partition { it.name.startsWith("test") || it.name.endsWith("Test") }

        fun code(sets: List<VirtualFile>): List<VirtualFile> {
            return sets.flatMap { set -> set.children.filter { it.isDirectory && it.name in languages } }
        }

        fun data(sets: List<VirtualFile>): List<VirtualFile> {
            return sets.mapNotNull { set -> set.findChild("resources")?.takeIf { it.isDirectory } }
        }
        val sources = code(mainSets)
        val tests = code(testSets)
        val resources = data(mainSets)
        val testResources = data(testSets)
        return ModuleRoots(sources, tests, resources, testResources)
    }

    /** Updates the roots at once (on the UI thread, in smart mode): what the tests call. */
    fun update(
        project: Project,
        rule: BuildManifests,
    ) {
        val plan = runReadActionBlocking { plan(project, rule) }
        apply(plan)
    }

    /** Updates the roots in the background, once the indexes are ready. */
    internal fun schedule(
        project: Project,
        rule: BuildManifests,
    ) {
        val modality = LiteLibraryRoots.modality
        val executor = AppExecutorUtil.getAppExecutorService()
        ReadAction
            .nonBlocking<List<PlannedRoot>> { plan(project, rule) }
            .inSmartMode(project)
            .expireWith(project)
            .coalesceBy(project, rule)
            .finishOnUiThread(modality) { apply(it) }
            .submit(executor)
    }

    private fun add(
        entry: ContentEntry,
        dir: VirtualFile,
        kind: RootKind,
    ) {
        when (kind) {
            RootKind.EXCLUDED -> entry.addExcludeFolder(dir)
            RootKind.GENERATED -> {
                val generated = JpsJavaExtensionService
                    .getInstance()
                    .createSourceRootProperties("", true)
                entry.addSourceFolder(
                    dir,
                    JavaSourceRootType.SOURCE,
                    generated,
                )
            }
            RootKind.RESOURCE -> entry.addSourceFolder(dir, JavaResourceRootType.RESOURCE)
            RootKind.SOURCE -> entry.addSourceFolder(dir, false)
            RootKind.TEST -> entry.addSourceFolder(dir, true)
            RootKind.TEST_RESOURCE -> entry.addSourceFolder(dir, JavaResourceRootType.TEST_RESOURCE)
        }
    }

    private fun apply(plan: List<PlannedRoot>) {
        for ((module, roots) in plan.groupBy({ it.module }, { it.root })) {
            if (module.isDisposed) continue
            ModuleRootModificationUtil.updateModel(
                module,
            ) { model ->
                for ((dir, kind) in roots) {
                    val entry = model
                        .contentEntries
                        .firstOrNull { e -> e.file?.let { VfsUtilCore.isAncestor(it, dir, false) } == true }
                        ?: continue
                    val isMarked = entry.sourceFolders.any { it.url == dir.url }
                        || entry.excludeFolderUrls.contains(dir.url)
                    if (isMarked) continue
                    add(entry, dir, kind)
                }
            }
        }
    }

    private fun filesNamed(
        project: Project,
        name: String,
        scope: GlobalSearchScope,
    ): Collection<VirtualFile> {
        if (name.startsWith("*.")) {
            val extension = name.substring(2)
            return FilenameIndex.getAllFilesByExt(project, extension, scope)
        }
        return FilenameIndex.getVirtualFilesByName(name, scope)
    }

    private fun isForeign(
        index: ProjectFileIndex,
        manifest: VirtualFile,
    ): Boolean {
        val content = index.getContentRootForFile(manifest) ?: return true
        return generateSequence(manifest.parent) { it.parent }
            .takeWhile { it != content }
            .any { it.name in FOREIGN }
    }

    /** The folder that the `package` declaration of [source], a file in [folder], starts from. */
    private fun packageRoot(
        folder: VirtualFile,
        source: VirtualFile,
    ): VirtualFile? {
        val head = when (val text = LiteFiles.loadHead(source, 4096)) {
            is Outcome.Err -> return folder
            is Outcome.Ok -> text.value
        }
        val pkg = PACKAGE
            .find(head)
            ?.groupValues
            ?.get(1)
            ?.split('.')
            .orEmpty()
        var root: VirtualFile? = folder
        for (part in pkg.asReversed()) root = root?.takeIf { it.name == part }?.parent
        return root
    }
}

private fun VirtualFile.at(path: String): VirtualFile? {
    if (path.isEmpty()) return this
    return findFileByRelativePath(path)
}

/** The folders at [paths] below this one, those that exist. */
fun VirtualFile.dirs(vararg paths: String): List<VirtualFile> {
    return dirs(paths.asList())
}

fun VirtualFile.dirs(paths: Iterable<String>): List<VirtualFile> {
    return paths
        .mapNotNull { at(it)?.takeIf { dir -> dir.isDirectory } }
        .distinct()
}

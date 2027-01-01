package me.kevinlot.lite.core

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.JarFileSystem
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker

/**
 * How a language finds its project: the nearest [rootManifests], else [moduleManifests], in all the open folders. Else
 * the highest `src/` or `.git` of the content root, or the content root: the sibling projects stay apart.
 */
data class ProjectLayout(
    val rootManifests: List<String>,
    val moduleManifests: List<String> = emptyList(),
    /** Build outputs and caches inside a project (may hold copies of sources): ignored by lookups. */
    val outputDirs: Set<String>,
) {
    /**
     * The root of [file], or null when it is not on the disk: no tool can read its project. The tests have files in
     * memory (`temp`).
     */
    fun diskRootOf(
        project: Project,
        file: VirtualFile,
    ): ProjectRoot? {
        if (file.fileSystem != LocalFileSystem.getInstance() && file.fileSystem.protocol != "temp") return null
        return runReadActionBlocking { rootOf(project, file) }
    }

    fun rootOf(
        project: Project,
        file: VirtualFile?,
    ): ProjectRoot? {
        file ?: return null
        if (file.fileSystem is JarFileSystem) return null
        val content = ProjectFileIndex
            .getInstance(project)
            .getContentRootForFile(file)
        val start = file.takeIf { it.isDirectory } ?: file.parent
        val open = foldersUpTo(
            start,
            outermostContentRoot(project, file),
        )
        val root = open.firstOrNull { dir -> rootManifests.any { dir.findChild(it) != null } }
        val module = open.firstOrNull { dir -> moduleManifests.any { dir.findChild(it) != null } }
        val marked = foldersUpTo(start, content).lastOrNull { dir ->
            dir != content && (dir.findChild("src")?.isDirectory == true || dir.findChild(".git") != null)
        }
        val path = (root ?: module ?: marked ?: content)?.path
        return path?.let(::ProjectRoot)
    }

    /**
     * Lookup scope of [e]'s project (cached on its file; the provider only captures the file). [oracle] adds what the
     * language itself treats as libraries (e.g. Rust's std and Cargo crates).
     */
    fun scopeOf(
        e: PsiElement,
        key: Key<CachedValue<GlobalSearchScope>>,
        oracle: LibraryOracle? = null,
    ): GlobalSearchScope {
        val file = e.containingFile?.originalFile ?: return GlobalSearchScope.allScope(e.project)
        return CachedValuesManager.getCachedValue(
            file,
            key,
        ) {
            val project = file.project
            val extra: (VirtualFile) -> Boolean = { vf -> oracle?.isLibraryFile(project, vf) == true }
            val libraryTracker = oracle?.tracker(file)
            val deps = listOfNotNull(
                PsiModificationTracker.MODIFICATION_COUNT,
                libraryTracker,
            ).toTypedArray()
            val scope = LiteProjectScope.create(project, this, file.virtualFile, extra)
            CachedValueProvider.Result.create(scope, *deps)
        }
    }

    /** [start] and the folders above it, in [last]: all of them when it is null, none when it is one file. */
    private fun foldersUpTo(
        start: VirtualFile?,
        last: VirtualFile?,
    ): List<VirtualFile> {
        return generateSequence(start) { it.parent }
            .takeWhile { last == null || VfsUtilCore.isAncestor(last, it, false) }
            .toList()
    }
}

/** Files of one project (minus its output dirs) plus every library (JDK, jars, std, venv…). */
class LiteProjectScope
private constructor(
    project: Project,
    private val root: ProjectRoot?,
    private val ownOutput: FilePath?,
    private val outputs: Set<String>,
    private val extraLibrary: (VirtualFile) -> Boolean,
) : GlobalSearchScope(
    project,
) {
    companion object {
        fun create(
            project: Project,
            layout: ProjectLayout,
            file: VirtualFile?,
            extraLibrary: (VirtualFile) -> Boolean = { false },
        ): LiteProjectScope {
            val root = layout.rootOf(project, file)
            val ownOutput = ownOutput(
                root,
                file?.let { FilePath(it.path) },
                layout.outputDirs,
            )
            return LiteProjectScope(
                project,
                root,
                ownOutput,
                layout.outputDirs,
                extraLibrary,
            )
        }

        /** The output dir of [root] that [path] is in, when it is below one. */
        private fun ownOutput(
            root: ProjectRoot?,
            path: FilePath?,
            outputDirs: Set<String>,
        ): FilePath? {
            if (root == null || path == null || !root.contains(path)) return null
            val segments = path
                .value
                .substring(root.value.length + 1)
                .split('/')
            val i = segments.indexOfFirst { it in outputDirs }
            if (i < 0 || i >= segments.size - 1) return null
            val folder = segments
                .take(i + 1)
                .joinToString("/")
            return FilePath("$root/$folder")
        }
    }

    private val index = ProjectFileIndex.getInstance(project)

    override fun contains(file: VirtualFile): Boolean {
        if (file.fileSystem is JarFileSystem || index.isInLibrary(file) || extraLibrary(file)) return true
        val base = root ?: return true
        val path = FilePath(file.path)
        if (path.value != base.value && !base.contains(path)) return false
        // A file opened inside an output dir still sees its siblings there.
        if (ownOutput != null && path.isBelow(ownOutput)) return true
        return path
            .value
            .substring(base.value.length)
            .split('/')
            .none { it in outputs }
    }

    override fun equals(other: Any?): Boolean {
        return other is LiteProjectScope
            && other.root == root
            && other.ownOutput == ownOutput
            && other.project == project
    }

    override fun hashCode(): Int {
        return root.hashCode() * 31 + ownOutput.hashCode()
    }

    override fun isSearchInLibraries(): Boolean {
        return true
    }

    override fun isSearchInModuleContent(aModule: Module): Boolean {
        return true
    }

    override fun toString(): String {
        return "Lite project ${root ?: "<whole project>"}"
    }
}

/**
 * The highest open folder that holds [file]. The Gradle import makes a content root of each `src/main`, inside the one
 * of its module: the nearest content root does not hold the build script.
 */
fun outermostContentRoot(
    project: Project,
    file: VirtualFile,
): VirtualFile? {
    val index = ProjectFileIndex.getInstance(project)
    return generateSequence(
        index.getContentRootForFile(file),
    ) { root -> root.parent?.let { index.getContentRootForFile(it, false) } }
        .lastOrNull()
}

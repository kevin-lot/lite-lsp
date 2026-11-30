package me.kevinlot.lite.python.resolve

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.LiteEnvironment
import me.kevinlot.lite.core.LiteLibrary
import me.kevinlot.lite.core.LiteLibraryRoots
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * A Python project: its root (nearest `pyproject.toml`/`setup.py`/`setup.cfg`/`requirements.txt`, else the
 * highest folder with `src/` or `.git` below the content root), its import roots (`root`, `root/src`) and its
 * interpreter libraries: the venv's `site-packages` (`.venv`/`venv`) and the standard library.
 */
data class PyProjectEnv(
    val root: String,
    val sourceRoots: List<String>,
    val libraryRoots: List<String>,
)

@Service(Service.Level.PROJECT)
class PyEnvironments(
    private val project: Project,
) : LiteEnvironment {
    val modificationTracker = SimpleModificationTracker()
    private val envs = ConcurrentHashMap<String, PyProjectEnv>()
    private val loading = ConcurrentHashMap.newKeySet<String>()

    /** Import roots for [file], in lookup order: project sources first, then venv, then stdlib. */
    fun rootsFor(file: VirtualFile?): List<String> {
        file ?: return emptyList()
        val root = projectRoot(file) ?: return emptyList()
        val env = envs[root] ?: return listOf(root) + listOf("$root/src").filter { file.fileSystem.findFileByPath(it)?.isDirectory == true }
        return env.sourceRoots + env.libraryRoots
    }

    fun libraryRoots(): List<String> = envs.values.flatMap { it.libraryRoots }.distinct()

    @org.jetbrains.annotations.TestOnly
    fun setForTests(env: PyProjectEnv) {
        envs[env.root] = env
        modificationTracker.incModificationCount()
    }

    override fun ensureLoadedFor(file: VirtualFile) {
        if (file.extension != "py") return
        val root = projectRoot(file) ?: return
        if (envs.containsKey(root) || !loading.add(root)) return
        ApplicationManager.getApplication().executeOnPooledThread { load(root) }
    }

    /** A manifest changed: the project in its folder is inspected again (its `src/`, its venv). */
    override fun reload(changed: Collection<String>) {
        changed.map { it.substringBeforeLast('/') }.filter { envs.containsKey(it) && loading.add(it) }.forEach { root ->
            ApplicationManager.getApplication().executeOnPooledThread { load(root) }
        }
    }

    fun projectRoot(file: VirtualFile): String? {
        if (file.fileSystem != LocalFileSystem.getInstance() && file.fileSystem.protocol != "temp") return null
        return runReadAction { LAYOUT.rootOf(project, file) }
    }

    private fun load(root: String) {
        try {
            val venv = listOf(".venv", "venv", "env").map { File(root, it) }.firstOrNull { File(it, "pyvenv.cfg").isFile }
            val site = venv?.let { v -> File(v, "lib").listFiles()?.map { File(it, "site-packages") }?.filter { it.isDirectory } }.orEmpty()
            val python = venv?.let { File(it, "bin/python") }?.takeIf { it.canExecute() }?.path
                ?: PathEnvironmentVariableUtil.findInPath("python3")?.path
            val stdlib = python?.let { stdlibOf(it, root) }
            val sources = listOf(root) + listOf("$root/src").filter { File(it).isDirectory }
            val env = PyProjectEnv(root, sources, site.map { it.path } + listOfNotNull(stdlib))
            envs[root] = env
            LOG.info("lite: python project $root, venv=${venv?.name}, stdlib=$stdlib, ${site.size} site-packages")
            publish()
        } catch (e: Exception) {
            LOG.warn("lite: cannot inspect python project $root", e)
        } finally {
            loading.remove(root)
        }
    }

    private fun stdlibOf(
        python: String,
        root: String,
    ): String? {
        val out = ExecUtil.execAndGetOutput(
            GeneralCommandLine(python, "-c", "import sysconfig; print(sysconfig.get_paths()['stdlib'])").withWorkDirectory(root),
            20_000,
        )
        return out.stdout.trim().takeIf { out.exitCode == 0 && File(it, "os.py").isFile }
    }

    private fun publish() {
        modificationTracker.incModificationCount()
        val fs = LocalFileSystem.getInstance()
        val roots = libraryRoots().mapNotNull { fs.refreshAndFindFileByPath(it) }
        LiteLibraryRoots.changed(project, "Python", emptyList(), roots, "lite-python")
    }

    companion object {
        private val LOG = logger<PyEnvironments>()

        /** Python's project boundaries (same rule as every language, see [me.kevinlot.lite.core.ProjectLayout]). */
        val LAYOUT = me.kevinlot.lite.core.ProjectLayout(
            rootManifests = listOf("pyproject.toml", "setup.py", "setup.cfg", "requirements.txt", "Pipfile"),
            outputDirs = setOf("build", "dist", "__pycache__", ".tox", ".nox", ".mypy_cache", ".pytest_cache", ".idea", "node_modules"),
        )
        private val SCOPE = com.intellij.openapi.util.Key
            .create<com.intellij.psi.util.CachedValue<com.intellij.psi.search.GlobalSearchScope>>(
                "lite.py.scope",
            )

        fun scopeOf(e: com.intellij.psi.PsiElement) = LAYOUT.scopeOf(e, SCOPE, PyLibraryOracle)

        fun getInstance(project: Project): PyEnvironments = project.service()
    }
}

/** Standard library and venv packages are indexed as a library (sources: navigation shows real code). */
class PyLibraryRootsProvider : AdditionalLibraryRootsProvider() {
    override fun getAdditionalProjectLibraries(project: Project): Collection<SyntheticLibrary> {
        val fs = LocalFileSystem.getInstance()
        val roots = PyEnvironments.getInstance(project).libraryRoots().mapNotNull { fs.findFileByPath(it) }
        return listOfNotNull(LiteLibrary.of("Python interpreter", roots))
    }
}

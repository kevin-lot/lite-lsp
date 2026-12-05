package me.kevinlot.lite.python.resolve

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileSystem
import me.kevinlot.lite.core.LiteEnvironment
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.LiteGenerations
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

    /** Roots whose environment a test set: a load never replaces it. */
    private val fixed = ConcurrentHashMap.newKeySet<String>()
    private val generations = LiteGenerations()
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
        fixed.add(env.root)
        modificationTracker.incModificationCount()
    }

    override fun ensureLoadedFor(file: VirtualFile) {
        if (file.extension != "py") return
        val root = projectRoot(file) ?: return
        if (envs.containsKey(root) || !loading.add(root)) return
        ApplicationManager.getApplication().executeOnPooledThread { load(root, file.fileSystem) }
    }

    /**
     * A manifest changed: the project in its folder is inspected again (its `src/`, its venv), also while a load runs,
     * which may have read the files before the change (SECURITY-REPORT.md, S31).
     */
    override fun reload(changed: Collection<String>) {
        changed.map { it.substringBeforeLast('/') }.filter { envs.containsKey(it) }.forEach { root ->
            ApplicationManager.getApplication().executeOnPooledThread { load(root, LocalFileSystem.getInstance()) }
        }
    }

    fun projectRoot(file: VirtualFile): String? {
        if (file.fileSystem != LocalFileSystem.getInstance() && file.fileSystem.protocol != "temp") return null
        return runReadActionBlocking { LAYOUT.rootOf(project, file) }
    }

    /** Reads the project at [root], on [fs]: its `src/`, its venv and the standard library. */
    private fun load(
        root: String,
        fs: VirtualFileSystem,
    ) {
        try {
            if (root in fixed) return
            val number = generations.next(root)
            val venv = listOf(".venv", "venv", "env").map { File(root, it) }.firstOrNull { File(it, "pyvenv.cfg").isFile }
            val site = venv?.let(::sitePackages).orEmpty()
            val stdlib = venv?.let(::venvStdlib) ?: systemStdlib
            val sources = listOf(root) + listOf("$root/src").filter { fs.findFileByPath(it)?.isDirectory == true }
            val env = PyProjectEnv(root, sources, site.map { it.path } + listOfNotNull(stdlib))
            // a load that started before a newer one writes nothing (SECURITY-REPORT.md, S31, S32)
            if (!generations.ifLatest(root, number) { envs[root] = env }) return
            LOG.info("lite: python project $root, venv=${venv?.name}, stdlib=$stdlib, ${site.size} site-packages")
            publish()
        } catch (e: Exception) {
            LOG.warn("lite: cannot inspect python project $root", e)
        } finally {
            loading.remove(root)
        }
    }

    private fun publish() {
        modificationTracker.incModificationCount()
        val fs = LocalFileSystem.getInstance()
        val roots = libraryRoots().mapNotNull { fs.refreshAndFindFileByPath(it) }
        LiteLibraryRoots.changed(project, "Python", emptyList(), roots, "lite-python")
    }

    companion object {
        private val LOG = logger<PyEnvironments>()

        /**
         * The standard library of the system's `python3`. It runs isolated (`-I`: the current folder and the `PYTHON*`
         * variables are left out) in the temporary folder, so no file of a project can run (SECURITY-REPORT.md, S1).
         */
        private val systemStdlib: String? by lazy {
            val python = PathEnvironmentVariableUtil.findFirst("python3")?.toString() ?: return@lazy null
            val out = ExecUtil.execAndGetOutput(
                GeneralCommandLine(python, "-I", "-c", "import sysconfig; print(sysconfig.get_paths()['stdlib'])")
                    .withWorkDirectory(System.getProperty("java.io.tmpdir")),
                20_000,
            )
            out.stdout.trim().takeIf { out.exitCode == 0 && File(it, "os.py").isFile }
        }

        /** Python's project boundaries (same rule as every language, see [me.kevinlot.lite.core.ProjectLayout]). */
        val LAYOUT = me.kevinlot.lite.core.ProjectLayout(
            rootManifests = listOf("pyproject.toml", "setup.py", "setup.cfg", "requirements.txt", "Pipfile"),
            outputDirs = setOf("build", "dist", "__pycache__", ".tox", ".nox", ".mypy_cache", ".pytest_cache", ".idea", "node_modules"),
        )
        private val SCOPE = com.intellij.openapi.util.Key
            .create<com.intellij.psi.util.CachedValue<com.intellij.psi.search.GlobalSearchScope>>("lite.py.scope")

        fun scopeOf(e: com.intellij.psi.PsiElement) = LAYOUT.scopeOf(e, SCOPE, PyLibraryOracle)

        fun getInstance(project: Project): PyEnvironments = project.service()

        /**
         * The standard library of the interpreter [venv] was made from, found from its `pyvenv.cfg` (`home`, `version_info`
         * or `version`). The venv's own interpreter, a file of the project, never runs (SECURITY-REPORT.md, S1).
         */
        internal fun venvStdlib(venv: File): String? {
            val config = (LiteFiles.readText(File(venv, "pyvenv.cfg")) ?: return null)
                .lines()
                .map { it.split('=', limit = 2) }
                .filter { it.size == 2 }
                .associate { it[0].trim() to it[1].trim() }
            val home = config["home"] ?: return null
            val version = (config["version_info"] ?: config["version"])?.split('.')?.take(2)?.joinToString(".") ?: return null
            val prefix = File(home).parentFile ?: return null
            return listOf(File(prefix, "lib/python$version"), File(prefix, "lib64/python$version"), File(home, "Lib"))
                .firstOrNull { File(it, "os.py").isFile }
                ?.path
        }

        /**
         * The `site-packages` folders in the `lib` folder of [venv]. A link that leads out of the venv would make any folder, such as the
         * home folder, a library root that the IDE indexes (SECURITY-REPORT.md, S17).
         */
        private fun sitePackages(venv: File): List<File> {
            val home = venv.canonicalFile
            return File(venv, "lib")
                .listFiles()
                .orEmpty()
                .map { File(it, "site-packages") }
                .filter { it.isDirectory && it.canonicalFile.startsWith(home) }
        }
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

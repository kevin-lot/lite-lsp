package me.kevinlot.lite.python.resolve

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileSystem
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import me.kevinlot.lite.core.KeptValue
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.LiteLibrary
import me.kevinlot.lite.core.ProjectLayout
import me.kevinlot.lite.core.runTool
import org.jetbrains.annotations.TestOnly
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * A Python project: its root ([LAYOUT]), its import roots (`root`, `root/src`) and its interpreter libraries.
 * The libraries are the `site-packages` of the venv (`.venv`, `venv`) and the standard library.
 */
data class PyProjectEnv(
    val root: String,
    val sourceRoots: List<String>,
    val libraryRoots: List<String>,
)

@Service(Service.Level.PROJECT)
class PyEnvironments(
    project: Project,
) : LiteEnvironments<PyProjectEnv>(project, "Python", "lite-python") {
    companion object {
        private val LOG = logger<PyEnvironments>()

        private val systemStdlib = KeptValue<String>()

        /** Python's project boundaries (same rule as every language, see [ProjectLayout]). */
        val LAYOUT = ProjectLayout(
            outputDirs = setOf("build", "dist", "__pycache__", ".tox", ".nox", ".mypy_cache", ".pytest_cache", ".idea", "node_modules"),
            rootManifests = listOf("pyproject.toml", "setup.py", "setup.cfg", "requirements.txt", "Pipfile"),
        )

        private val SCOPE = Key.create<CachedValue<GlobalSearchScope>>("lite.py.scope")

        fun getInstance(project: Project): PyEnvironments = project.service()

        fun scopeOf(e: PsiElement) = LAYOUT.scopeOf(e, SCOPE, PyLibraryOracle)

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
         * The standard library of the system's `python3`. It runs isolated (`-I`: the current folder and the `PYTHON*`
         * variables are left out) in the temporary folder, so no file of a project can run (SECURITY-REPORT.md, S1).
         */
        private fun findSystemStdlib(): String? {
            val python = PathEnvironmentVariableUtil.findFirst("python3")?.toString() ?: return null
            val tempDir = System.getProperty("java.io.tmpdir")
            val command = GeneralCommandLine(python, "-I", "-c", "import sysconfig; print(sysconfig.get_paths()['stdlib'])")
                .withWorkDirectory(tempDir)
            val out = runTool(command, 20_000)
            return out.stdout.trim().takeIf { out.exitCode == 0 && File(it, "os.py").isFile }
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

    /** Roots whose environment a test set: a load never replaces it. */
    private val fixed = ConcurrentHashMap.newKeySet<String>()

    /** The file system of each root, from its first file: `temp` in the tests. */
    private val systems = ConcurrentHashMap<String, VirtualFileSystem>()

    /** The root of the project of [file]. It also records the file system that the load of the root reads. */
    override fun keyOf(file: VirtualFile): String? {
        if (file.extension != "py") return null
        val root = projectRoot(file) ?: return null
        systems.putIfAbsent(root, file.fileSystem)
        return root
    }

    fun libraryPaths(): List<String> = loaded.values.flatMap { it.libraryRoots }.distinct()

    override fun libraryRoots(): List<VirtualFile> {
        val fs = LocalFileSystem.getInstance()
        return libraryPaths().mapNotNull { fs.refreshAndFindFileByPath(it) }
    }

    fun projectRoot(file: VirtualFile): String? {
        if (file.fileSystem != LocalFileSystem.getInstance() && file.fileSystem.protocol != "temp") return null
        return runReadActionBlocking { LAYOUT.rootOf(project, file) }
    }

    /** Reads the project at [key]: its `src/`, its venv and the standard library. */
    override fun read(key: String): PyProjectEnv? {
        if (key in fixed) return null
        val fs = systems[key] ?: LocalFileSystem.getInstance()
        val venv = listOf(".venv", "venv", "env").map { File(key, it) }.firstOrNull { File(it, "pyvenv.cfg").isFile }
        val site = venv?.let(::sitePackages).orEmpty()
        val stdlib = venv?.let(::venvStdlib) ?: systemStdlib.get(::findSystemStdlib)
        val sources = sourceRoots(key, fs)
        LOG.info("lite: python project $key, venv=${venv?.name}, stdlib=$stdlib, ${site.size} site-packages")
        val libraries = site.map { it.path } + listOfNotNull(stdlib)
        return PyProjectEnv(key, sources, libraries)
    }

    /** Import roots for [file], in lookup order: project sources first, then venv, then stdlib. */
    fun rootsFor(file: VirtualFile?): List<String> {
        file ?: return emptyList()
        val root = projectRoot(file) ?: return emptyList()
        val env = loaded[root] ?: return sourceRoots(root, file.fileSystem)
        return env.sourceRoots + env.libraryRoots
    }

    @TestOnly
    fun setForTests(env: PyProjectEnv) {
        fixed.add(env.root)
        put(env.root, env)
    }

    /** A manifest changed: the project in its folder (its `src/`, its venv). */
    override fun staleKeys(
        changed: Collection<String>,
        keys: Set<String>,
    ): Collection<String> = changed.map { it.substringBeforeLast('/') }.filter { it in keys }

    /** [root] and its `src/`, when it exists. */
    private fun sourceRoots(
        root: String,
        fs: VirtualFileSystem,
    ): List<String> = listOf(root) + listOf("$root/src").filter { fs.findFileByPath(it)?.isDirectory == true }
}

/** Standard library and venv packages are indexed as a library (sources: navigation shows real code). */
class PyLibraryRootsProvider : AdditionalLibraryRootsProvider() {
    override fun getAdditionalProjectLibraries(project: Project): Collection<SyntheticLibrary> {
        val fs = LocalFileSystem.getInstance()
        val roots = PyEnvironments.getInstance(project).libraryPaths().mapNotNull { fs.findFileByPath(it) }
        val library = LiteLibrary.of("Python interpreter", roots)
        return listOfNotNull(library)
    }
}

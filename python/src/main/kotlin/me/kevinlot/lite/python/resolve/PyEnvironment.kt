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
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileSystem
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import me.kevinlot.lite.core.EnvironmentKey
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.KeptValue
import me.kevinlot.lite.core.LibraryId
import me.kevinlot.lite.core.LibraryRoot
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.LiteFailure
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.LiteLibrary
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.ProjectLayout
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.core.runTool
import org.jetbrains.annotations.TestOnly

/**
 * A Python project: its root ([LAYOUT]) and its interpreter libraries: the `site-packages` of the venv (`.venv`, `venv`) and the standard
 * library. Its source roots are not kept: a `src/` made after the load must count.
 */
data class PyProjectEnv(
    val root: ProjectRoot,
    val libraryRoots: List<LibraryRoot>,
)

@Service(Service.Level.PROJECT)
class PyEnvironments(
    project: Project,
) : LiteEnvironments<PyProjectEnv>(
    project,
    "Python",
    LibraryId("lite-python"),
) {
    companion object {
        /** Python's project boundaries (same rule as every language, see [ProjectLayout]). */
        val LAYOUT = ProjectLayout(
            outputDirs = setOf(".idea", ".mypy_cache", ".nox", ".pytest_cache", ".tox", "__pycache__", "build", "dist", "node_modules"),
            rootManifests = listOf("Pipfile", "pyproject.toml", "requirements.txt", "setup.cfg", "setup.py"),
        )

        private val LOG = logger<PyEnvironments>()

        private val systemStdlib = KeptValue<LibraryRoot>()

        fun getInstance(project: Project): PyEnvironments = project.service()

        /**
         * The standard library of [python], the system's `python3`. It runs isolated (`-I`: the current folder and the `PYTHON*` variables
         * are left out) in the temporary folder, so no file of a project can run.
         */
        internal fun stdlibOf(python: FilePath): Outcome<LibraryRoot?, LiteFailure> {
            val tempDir = System.getProperty("java.io.tmpdir")
            val command = GeneralCommandLine(python.value, "-I", "-c", "import sysconfig; print(sysconfig.get_paths()['stdlib'])")
                .withWorkDirectory(tempDir)
            val out = when (val run = runTool(command, 20_000)) {
                is Outcome.Err -> return run
                is Outcome.Ok -> run.value
            }
            val stdlib = out
                .stdout
                .trim()
                .takeIf { out.exitCode == 0 && File(it, "os.py").isFile }
                ?.let(::LibraryRoot)
            return Outcome.Ok(stdlib)
        }

        /**
         * The standard library of the interpreter [venv] was made from, found from its `pyvenv.cfg` (`home`, `version_info` or `version`).
         * The venv's own interpreter, a file of the project, never runs.
         */
        internal fun venvStdlib(venv: File): LibraryRoot? {
            val text = when (val read = LiteFiles.readText(File(venv, "pyvenv.cfg"))) {
                is Outcome.Err -> return null
                is Outcome.Ok -> read.value
            }
            val config = text
                .lines()
                .map { it.split('=', limit = 2) }
                .filter { it.size == 2 }
                .associate { it[0].trim() to it[1].trim() }
            val home = config["home"] ?: return null
            val version = (config["version_info"] ?: config["version"])
                ?.split('.')
                ?.take(2)
                ?.joinToString(".")
                ?: return null
            val prefix = File(home).parentFile ?: return null
            return listOf(File(prefix, "lib/python$version"), File(prefix, "lib64/python$version"), File(home, "Lib"))
                .firstOrNull { File(it, "os.py").isFile }
                ?.let { LibraryRoot(it.path) }
        }

        private fun findSystemStdlib(): Outcome<LibraryRoot?, LiteFailure> {
            val python = PathEnvironmentVariableUtil
                .findFirst("python3")
                ?.toString()
                ?: return Outcome.Ok(null)
            return stdlibOf(FilePath(python))
        }

        /**
         * The `site-packages` folders in the `lib` folder of [venv]. A link that leads out of the venv would make any folder, such as the
         * home folder, a library root that the IDE indexes.
         */
        private fun sitePackages(venv: File): List<File> {
            return File(venv, "lib")
                .listFiles()
                .orEmpty()
                .map { File(it, "site-packages") }
                .filter { it.isDirectory && LiteFiles.isInside(it, venv) }
        }
    }

    /** Roots whose environment a test set: a load never replaces it. */
    private val fixed = ConcurrentHashMap.newKeySet<EnvironmentKey>()

    @TestOnly
    override fun clearForTests() {
        fixed.clear()
        super.clearForTests()
    }

    /** The root of the project of [file]. */
    override fun keyOf(file: VirtualFile): EnvironmentKey? {
        if (file.extension != "py") return null
        return projectRoot(file)?.asKey()
    }

    fun libraryPaths(): List<LibraryRoot> = loaded.values.flatMap { it.libraryRoots }.distinct()

    override fun libraryRoots(): List<VirtualFile> {
        val fs = LocalFileSystem.getInstance()
        return libraryPaths().mapNotNull { fs.refreshAndFindFileByPath(it.value) }
    }

    fun projectRoot(file: VirtualFile): ProjectRoot? {
        if (file.fileSystem != LocalFileSystem.getInstance() && file.fileSystem.protocol != "temp") return null
        return runReadActionBlocking { LAYOUT.rootOf(project, file) }
    }

    /** Reads the project at [key]: its venv and the standard library. */
    override fun read(key: EnvironmentKey): Outcome<PyProjectEnv?, LiteFailure> {
        if (key in fixed) return Outcome.Ok(null)
        val venv = listOf(".venv", "venv", "env")
            .map { File(key.value, it) }
            .firstOrNull { File(it, "pyvenv.cfg").isFile }
        val site = venv
            ?.let(::sitePackages)
            .orEmpty()
        val stdlib = venv?.let(::venvStdlib) ?: when (val found = systemStdlib.get(::findSystemStdlib)) {
            is Outcome.Err -> return found
            is Outcome.Ok -> found.value
        }
        LOG.info("lite: python project $key, venv=${venv?.name}, stdlib=$stdlib, ${site.size} site-packages")
        val libraries = site.map { LibraryRoot(it.path) } + listOfNotNull(stdlib)
        return Outcome.Ok(PyProjectEnv(ProjectRoot(key.value), libraries))
    }

    /** Import roots for [file], in lookup order: project sources first, then venv, then stdlib. */
    fun rootsFor(file: VirtualFile?): List<FilePath> {
        file ?: return emptyList()
        val root = projectRoot(file) ?: return emptyList()
        val libraries = loaded[root.asKey()]
            ?.libraryRoots
            .orEmpty()
            .map { FilePath(it.value) }
        return sourceRoots(root, file.fileSystem) + libraries
    }

    @TestOnly
    fun setForTests(env: PyProjectEnv) {
        val key = env
            .root
            .asKey()
        fixed.add(key)
        put(key, env)
    }

    /** A manifest changed: the project in its folder (its `src/`, its venv). */
    override fun staleKeys(
        changed: Collection<FilePath>,
        keys: Set<EnvironmentKey>,
    ): Collection<EnvironmentKey> = changed.map { EnvironmentKey(it.parent.value) }.filter { it in keys }

    /** [root] and its `src/`, when it exists. */
    private fun sourceRoots(
        root: ProjectRoot,
        fs: VirtualFileSystem,
    ): List<FilePath> {
        val sources = FilePath("$root/src").takeIf { fs.findFileByPath(it.value)?.isDirectory == true }
        return listOfNotNull(FilePath(root.value), sources)
    }
}

/** Standard library and venv packages are indexed as a library (sources: navigation shows real code). */
class PyLibraryRootsProvider : AdditionalLibraryRootsProvider() {
    override fun getAdditionalProjectLibraries(project: Project): Collection<SyntheticLibrary> {
        val fs = LocalFileSystem.getInstance()
        val roots = PyEnvironments
            .getInstance(project)
            .libraryPaths()
            .mapNotNull { fs.findFileByPath(it.value) }
        val library = LiteLibrary.of("Python interpreter", roots)
        return listOfNotNull(library)
    }
}

package me.kevinlot.lite.python

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import kotlin.io.path.createTempDirectory
import me.kevinlot.lite.core.EnvironmentKey
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.LibraryRoot
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.LiteLoads
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.core.loadNow
import me.kevinlot.lite.core.parseTime
import me.kevinlot.lite.core.runningLoad
import me.kevinlot.lite.python.resolve.PyEnvironments
import me.kevinlot.lite.python.resolve.PyProjectEnv
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Code of an opened project must not run, and must not freeze the IDE: each test fails while its flaw is there. */
@RunWith(JUnit4::class)
class PySecurityTest : BasePlatformTestCase() {
    /** A manifest that changes while its project loads is read again: else the project keeps the old venv. */
    @Test
    fun `a change during a load is read after it`() {
        val root = createTempDirectory("lite").toFile()
        try {
            File(root, "pyproject.toml").writeText("[project]\nname = \"p\"\n")
            File(root, ".venv/pyvenv.cfg")
                .apply { parentFile.mkdirs() }
                .writeText("home = /usr/bin\n")
            val site = File(
                root,
                ".venv/lib/python3.12/site-packages",
            ).apply { mkdirs() }
            val library = LibraryRoot(site.path)
            val envs = PyEnvironments.getInstance(project)
            val key = EnvironmentKey(root.path)
            // the state of a load that read the project before the venv was made and is still running
            val fields = LiteEnvironments::class
                .java
                .declaredFields
                .associateBy { it.name }
                .onEach { it.value.isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val known = fields.getValue("loaded").get(envs) as MutableMap<EnvironmentKey, PyProjectEnv>
            @Suppress("UNCHECKED_CAST") (fields.getValue("keys").get(envs) as MutableSet<EnvironmentKey>).add(key)
            known[key] = PyProjectEnv(ProjectRoot(root.path), emptyList())
            val running = runningLoad(
                fields.getValue("loads").get(envs) as LiteLoads,
                key,
            )
            envs.reload(listOf(
                FilePath("${root.path}/pyproject.toml"),
            ))
            running()
            val deadline = System.currentTimeMillis() + 5_000
            while (library !in known.getValue(key).libraryRoots && System.currentTimeMillis() < deadline) {
                Thread.sleep(50)
            }
            assertTrue(
                known.getValue(key).libraryRoots.toString(),
                library in known.getValue(key).libraryRoots,
            )
        } finally {
            root.deleteRecursively()
        }
    }

    /** The load of the project then fails, and the next file starts it again. */
    @Test
    fun `a python that does not start is a failure`() {
        assertTrue(PyEnvironments.stdlibOf(FilePath("/lite-gone/python3")) is Outcome.Err)
    }

    /** A `site-packages` that links out of its venv must not become a library root, which the IDE indexes. */
    @Test
    fun `a site-packages link never leaves the venv`() {
        val base = createTempDirectory("lite").toFile()
        try {
            val outside = File(base, "home").apply { mkdirs() }
            File(outside, "secret.txt").writeText("fake secret for a test\n")
            val root = File(base, "project")
            File(root, "pyproject.toml")
                .apply { parentFile.mkdirs() }
                .writeText("[project]\nname = \"p\"\n")
            File(root, ".venv/pyvenv.cfg")
                .apply { parentFile.mkdirs() }
                .writeText("home = /nowhere/bin\n")
            val lib = File(root, ".venv/lib/python3.15").apply { mkdirs() }
            java.nio.file.Files.createSymbolicLink(
                File(lib, "site-packages").toPath(),
                outside.toPath(),
            )
            load(root)
            val roots = PyEnvironments
                .getInstance(project)
                .libraryPaths()
            assertTrue(
                "a library root leads out of the venv: $roots",
                roots.none { File(it.value).canonicalPath == outside.canonicalPath },
            )
        } finally {
            base.deleteRecursively()
        }
    }

    /**
     * Without a venv, `python3` must not run in the project folder: Python would import the project's `sysconfig.py`.
     */
    @Test
    fun `a sysconfig module of the project does not run`() {
        if (PathEnvironmentVariableUtil.findFirst("python3") == null) return
        val root = createTempDirectory("lite").toFile()
        try {
            val marker = File(root, "marker")
            File(root, "pyproject.toml").writeText("[project]\nname = \"p\"\n")
            File(root, "sysconfig.py").writeText("open('${marker.path}', 'w').write('ran')\n")
            load(root)
            assertFalse(
                "the project's sysconfig.py ran",
                marker.isFile,
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `long chains parse in linear time`() {
        listOf(" + b", ".b", "(b)", "[b]").forEach { link ->
            LinearTime(
                32_000,
                from = 2_000,
            ) { "a = b" + link.repeat(it) }.check(::parseTime)
        }
        LinearTime(
            32_000,
            from = 2_000,
        ) { "import a" + ".a".repeat(it) }.check(::parseTime)
    }

    /** The standard library of a venv comes from its `pyvenv.cfg`, as `python -m venv` and uv write it. */
    @Test
    fun `the stdlib of a venv comes from its config`() {
        val root = createTempDirectory("lite").toFile()
        try {
            val stdlib = File(root, "python/lib/python3.15").apply { mkdirs() }
            File(stdlib, "os.py").writeText("")
            val venv = File(root, ".venv").apply { mkdirs() }
            File(venv, "pyvenv.cfg")
                .writeText("home = ${root.path}/python/bin\ninclude-system-site-packages = false\nversion = 3.15.2\n")
            assertEquals(
                LibraryRoot(stdlib.path),
                PyEnvironments.venvStdlib(venv),
            )
        } finally {
            root.deleteRecursively()
        }
    }

    /** Lite must not run the interpreter of a venv that the repository holds. */
    @Test
    fun `the venv python of the project does not run`() {
        val root = createTempDirectory("lite").toFile()
        try {
            val marker = File(root, "marker")
            File(root, "pyproject.toml").writeText("[project]\nname = \"p\"\n")
            File(root, ".venv/pyvenv.cfg")
                .apply { parentFile.mkdirs() }
                .writeText("home = /usr/bin\n")
            File(root, ".venv/bin/python").apply {
                parentFile.mkdirs()
                writeText("#!/bin/sh\necho ran > '${marker.path}'\n")
                setExecutable(true)
            }
            load(root)
            assertFalse(
                "the project's .venv/bin/python ran",
                marker.isFile,
            )
        } finally {
            root.deleteRecursively()
        }
    }

    private fun load(root: File) {
        val environments = PyEnvironments.getInstance(project)
        loadNow(environments, EnvironmentKey(root.path))
    }

    private fun parseTime(code: String): Long {
        return parseTime(project, PyLanguage, "a.py", code)
    }
}

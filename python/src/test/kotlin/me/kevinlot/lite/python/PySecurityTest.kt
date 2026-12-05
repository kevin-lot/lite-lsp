package me.kevinlot.lite.python

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFileSystem
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.python.resolve.PyEnvironments
import java.io.File
import kotlin.io.path.createTempDirectory

/** Code of an opened project must not run: each test fails while its flaw of SECURITY-REPORT.md is there. */
class PySecurityTest : BasePlatformTestCase() {
    /** S1: Lite runs the interpreter of a venv that the repository holds when it reads the project. */
    fun `test the venv python of the project does not run`() {
        val root = createTempDirectory("lite-s1").toFile()
        try {
            val marker = File(root, "marker")
            File(root, "pyproject.toml").writeText("[project]\nname = \"p\"\n")
            File(root, ".venv/pyvenv.cfg").apply { parentFile.mkdirs() }.writeText("home = /usr/bin\n")
            File(root, ".venv/bin/python").apply {
                parentFile.mkdirs()
                writeText("#!/bin/sh\necho ran > '${marker.path}'\n")
                setExecutable(true)
            }
            load(root)
            assertFalse("the project's .venv/bin/python ran", marker.isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    /** S1: without a venv, `python3 -c` runs in the project folder, where Python imports the project's `sysconfig.py`. */
    fun `test a sysconfig module of the project does not run`() {
        if (PathEnvironmentVariableUtil.findFirst("python3") == null) return
        val root = createTempDirectory("lite-s1").toFile()
        try {
            val marker = File(root, "marker")
            File(root, "pyproject.toml").writeText("[project]\nname = \"p\"\n")
            File(root, "sysconfig.py").writeText("open('${marker.path}', 'w').write('ran')\n")
            load(root)
            assertFalse("the project's sysconfig.py ran", marker.isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    /** The fix of S1: the standard library of a venv comes from its `pyvenv.cfg`, as `python -m venv` and uv write it. */
    fun `test the stdlib of a venv comes from its config`() {
        val root = createTempDirectory("lite-s1").toFile()
        try {
            val stdlib = File(root, "python/lib/python3.15").apply { mkdirs() }
            File(stdlib, "os.py").writeText("")
            val venv = File(root, ".venv").apply { mkdirs() }
            File(venv, "pyvenv.cfg").writeText("home = ${root.path}/python/bin\ninclude-system-site-packages = false\nversion = 3.15.2\n")
            assertEquals(stdlib.path, PyEnvironments.venvStdlib(venv))
        } finally {
            root.deleteRecursively()
        }
    }

    /** S17: a `site-packages` of the venv that links out of the venv makes any folder a library root, which the IDE indexes. */
    fun `test a site-packages link never leaves the venv`() {
        val base = createTempDirectory("lite-s17").toFile()
        try {
            val outside = File(base, "home").apply { mkdirs() }
            File(outside, "secret.txt").writeText("fake secret for a test\n")
            val root = File(base, "project")
            File(root, "pyproject.toml").apply { parentFile.mkdirs() }.writeText("[project]\nname = \"p\"\n")
            File(root, ".venv/pyvenv.cfg").apply { parentFile.mkdirs() }.writeText("home = /nowhere/bin\n")
            val lib = File(root, ".venv/lib/python3.15").apply { mkdirs() }
            java.nio.file.Files.createSymbolicLink(File(lib, "site-packages").toPath(), outside.toPath())
            load(root)
            val roots = PyEnvironments.getInstance(project).libraryRoots()
            assertTrue("a library root leads out of the venv: $roots", roots.none { File(it).canonicalPath == outside.canonicalPath })
        } finally {
            base.deleteRecursively()
        }
    }

    private fun load(root: File) {
        val load = PyEnvironments::class.java.getDeclaredMethod("load", String::class.java, VirtualFileSystem::class.java)
        load.isAccessible = true
        load.invoke(PyEnvironments.getInstance(project), root.path, LocalFileSystem.getInstance())
    }
}

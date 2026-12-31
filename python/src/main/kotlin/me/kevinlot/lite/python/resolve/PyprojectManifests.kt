package me.kevinlot.lite.python.resolve

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.BuildManifests
import me.kevinlot.lite.core.ModuleRoots
import me.kevinlot.lite.core.dirs

/**
 * The roots of a Python project (`pyproject.toml`, `setup.cfg`, `setup.py`): `src/` (the src layout), `tests/`; out, its virtual
 * environment (a folder with `pyvenv.cfg`: its packages are a library, PyLibraryRootsProvider), caches and builds.
 */
class PyprojectManifests : BuildManifests() {
    override val manifests = setOf(
        "pyproject.toml",
        "setup.cfg",
        "setup.py",
    )

    override fun environment(project: Project): PyEnvironments {
        return PyEnvironments.getInstance(project)
    }

    override fun rootsOf(manifest: VirtualFile): ModuleRoots {
        val dir = manifest.parent
        val venvs = dir
            .dirs(".venv", "venv", "env")
            .filter { it.findChild("pyvenv.cfg") != null }
        return ModuleRoots(
            excluded = venvs + dir.dirs(
                ".tox",
                ".nox",
                ".mypy_cache",
                ".pytest_cache",
                ".ruff_cache",
                "build",
                "dist",
            ),
            sources = dir.dirs("src"),
            tests = dir.dirs("tests", "test"),
        )
    }
}

package me.kevinlot.lite.rust.cargo

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.BuildManifests
import me.kevinlot.lite.core.ModuleRoots
import me.kevinlot.lite.core.dirs

/**
 * The roots of a crate (`Cargo.toml`), as the Rust plugin's import: `src/` its code, tests, benches, examples,
 * `target/` out.
 */
class CargoManifests : BuildManifests() {
    override val manifests = setOf("Cargo.toml")
    override val lockFiles = setOf("Cargo.lock")

    override fun environment(project: Project): CargoProjects {
        return CargoProjects.getInstance(project)
    }

    override fun rootsOf(manifest: VirtualFile): ModuleRoots {
        val dir = manifest.parent
        return ModuleRoots(
            excluded = dir.dirs("target"),
            sources = dir.dirs("src"),
            tests = dir.dirs("tests", "benches", "examples"),
        )
    }
}

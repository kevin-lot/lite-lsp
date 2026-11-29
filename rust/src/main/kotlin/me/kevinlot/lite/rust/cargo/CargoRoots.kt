package me.kevinlot.lite.rust.cargo

import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.ModuleRoots
import me.kevinlot.lite.core.ModuleRootsRule
import me.kevinlot.lite.core.dirs

/** The roots of a crate (`Cargo.toml`), as the Rust plugin's import: `src/` its code, tests, benches, examples, `target/` out. */
class CargoRoots : ModuleRootsRule() {
    override val manifests = setOf("Cargo.toml")

    override fun rootsOf(manifest: VirtualFile): ModuleRoots {
        val dir = manifest.parent
        return ModuleRoots(sources = dir.dirs("src"), tests = dir.dirs("tests", "benches", "examples"), excluded = dir.dirs("target"))
    }
}

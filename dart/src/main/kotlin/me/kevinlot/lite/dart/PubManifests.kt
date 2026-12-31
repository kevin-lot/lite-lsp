package me.kevinlot.lite.dart

import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.BuildManifests
import me.kevinlot.lite.core.ModuleRoots
import me.kevinlot.lite.core.dirs

/**
 * The roots of a Dart package (`pubspec.yaml`): `lib/` and `bin/` its code, `test/` and `integration_test/`, its caches
 * out.
 */
class PubManifests : BuildManifests() {
    override val manifests = setOf("pubspec.yaml")

    override fun rootsOf(manifest: VirtualFile): ModuleRoots {
        val dir = manifest.parent
        return ModuleRoots(
            excluded = dir.dirs(".dart_tool", "build"),
            sources = dir.dirs("lib", "bin"),
            tests = dir.dirs("test", "integration_test"),
        )
    }
}

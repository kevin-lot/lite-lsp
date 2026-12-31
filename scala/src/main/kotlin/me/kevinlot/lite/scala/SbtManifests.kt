package me.kevinlot.lite.scala

import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.BuildManifests
import me.kevinlot.lite.core.LiteModuleRoots
import me.kevinlot.lite.core.ModuleRoots
import me.kevinlot.lite.core.dirs

/**
 * The roots of an sbt project (`build.sbt`): its source sets (`src/main/scala`…), `target/` and the build's own out.
 */
class SbtManifests : BuildManifests() {
    override val manifests = setOf("build.sbt")

    override fun rootsOf(manifest: VirtualFile): ModuleRoots {
        val dir = manifest.parent
        return (
            LiteModuleRoots.sourceSets(dir, setOf("scala", "java"))
            + ModuleRoots(excluded = dir.dirs(
                "target",
                "project/target",
                "project/project",
                ".bsp",
                ".bloop",
                ".metals",
            ))
        )
    }
}

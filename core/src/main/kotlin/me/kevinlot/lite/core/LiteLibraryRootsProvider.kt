package me.kevinlot.lite.core

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.vfs.VirtualFileManager

/** Gives the IDE the libraries of the environments of a language. */
abstract class LiteLibraryRootsProvider(
    private val environmentsOf: (Project) -> LiteEnvironments<*>,
) : AdditionalLibraryRootsProvider() {
    /** The platform calls it in a read action, where a refresh of the disk is refused. */
    final override fun getAdditionalProjectLibraries(project: Project): Collection<SyntheticLibrary> {
        val files = VirtualFileManager.getInstance()
        return environmentsOf(project).libraries { files.findFileByUrl(it.value) }
    }
}

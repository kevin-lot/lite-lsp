package me.kevinlot.lite.core

import com.intellij.openapi.module.Module
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile

/**
 * The roots [rule] gives [manifest]'s folder, `<KIND> <path below it>` (`.` the folder itself), sorted: what the tests
 * of a rule compare.
 */
fun BuildManifests.rootsBelow(manifest: VirtualFile): List<String> {
    return rootsOf(manifest)
        .all()
        .map { (dir, kind) -> "$kind ${pathBelow(manifest.parent, dir)}" }
        .sorted()
}

/**
 * Removes from [module] the source and excluded roots below [dir]: the light project is shared by the tests of a
 * module.
 */
fun removeRootsBelow(
    module: Module,
    dir: VirtualFile,
) {
    ModuleRootModificationUtil.updateModel(
        module,
    ) { model ->
        for (entry in model.contentEntries) {
            entry
                .sourceFolders
                .filter { it.url.startsWith(dir.url + "/") || it.url == dir.url }
                .forEach(entry::removeSourceFolder)
            entry
                .excludeFolderUrls
                .filter { it.startsWith(dir.url + "/") || it == dir.url }
                .forEach(entry::removeExcludeFolder)
        }
    }
}

private fun pathBelow(
    base: VirtualFile,
    dir: VirtualFile,
): String {
    if (dir == base) return "."
    return VfsUtilCore.getRelativePath(dir, base) ?: dir.path
}

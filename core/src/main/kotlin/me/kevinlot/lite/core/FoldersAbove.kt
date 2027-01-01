package me.kevinlot.lite.core

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/** The folders above a file, the nearest first. A folder counts as the first one above itself. */
class FoldersAbove
private constructor(
    folders: List<VirtualFile>,
) : Iterable<VirtualFile> by folders {
    companion object {
        /** Up to the root of the disk, for a tool that climbs with no limit itself. */
        fun all(file: VirtualFile?): FoldersAbove {
            return FoldersAbove(climb(file).toList())
        }

        /** Up to the folder that is open in the IDE. A file outside the open folders has no such limit. */
        fun inProject(
            project: Project,
            file: VirtualFile?,
        ): FoldersAbove {
            val open = file?.let { outermostContentRoot(project, it) } ?: return all(file)
            return upTo(ProjectRoot(open.path), file)
        }

        /** Up to [root], included. No limit when [root] is not above [file]. */
        fun upTo(
            root: ProjectRoot,
            file: VirtualFile?,
        ): FoldersAbove {
            val folders = climb(file).toList()
            val last = folders.indexOfFirst { it.path == root.value }
            if (last < 0) return FoldersAbove(folders)
            return FoldersAbove(folders.take(last + 1))
        }

        private fun climb(file: VirtualFile?): Sequence<VirtualFile> {
            return generateSequence(
                file?.takeIf { it.isDirectory } ?: file?.parent,
            ) { it.parent }
        }
    }

    /** What is at [path] from the nearest folder that has it. */
    fun find(path: LinkPath): VirtualFile? {
        return firstNotNullOfOrNull { it.findFileByRelativePath(path.value) }
    }

    /** The nearest folder that holds one of [names]. */
    fun holding(names: Collection<String>): VirtualFile? {
        return firstOrNull { folder -> names.any { folder.findChild(it) != null } }
    }
}

package me.kevinlot.lite.formats.template

import com.intellij.openapi.vfs.VirtualFile

/** The file that shares the most folders with [origin], and the first path when two share as many. */
internal fun Collection<VirtualFile>.nearestTo(origin: VirtualFile): VirtualFile? {
    val folders = origin
        .path
        .split('/')
    return sortedBy { it.path }.maxByOrNull { file ->
        file
            .path
            .split('/')
            .zip(folders)
            .takeWhile { (own, other) -> own == other }
            .size
    }
}

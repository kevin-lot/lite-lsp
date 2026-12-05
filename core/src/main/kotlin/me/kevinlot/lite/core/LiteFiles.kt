package me.kevinlot.lite.core

import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import java.io.File

/**
 * Reads of the manifests and configs that a project holds (`package.json`, `pyvenv.cfg`, Gradle scripts), with a size
 * limit: a huge file of a repository costs no memory (SECURITY-REPORT.md, files outside the project).
 */
object LiteFiles {
    /** 8 MB: far over any real manifest. */
    const val MAX_BYTES = 8L * 1024 * 1024

    /**
     * The text of [file] through the VFS, or null when it is a folder or holds more than [MAX_BYTES]. `VfsUtilCore.loadText`
     * alone reads a file of any size: a manifest of 1 GB filled the memory of the IDE (SECURITY-REPORT.md, S23).
     */
    fun loadText(file: VirtualFile): String? {
        if (file.isDirectory || file.length > MAX_BYTES) return null
        return VfsUtilCore.loadText(file)
    }

    /** The text of [file], or null when it is not a regular file or holds more than [MAX_BYTES]. */
    fun readText(file: File): String? {
        if (!file.isFile || file.length() > MAX_BYTES) return null
        return file.readText()
    }
}

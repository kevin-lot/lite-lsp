package me.kevinlot.lite.core

import com.intellij.openapi.vfs.VfsUtilCore

/** The folder of a library that the IDE indexes: a `site-packages`, an npm package, a standard library. */
@JvmInline
value class LibraryRoot(
    val value: String,
) {
    val url: VfsUrl
        get() = VfsUrl(VfsUtilCore.pathToUrl(value))

    /** Whether [path] is below the root. */
    fun contains(path: FilePath): Boolean = path.isBelow(FilePath(value))

    override fun toString() = value
}

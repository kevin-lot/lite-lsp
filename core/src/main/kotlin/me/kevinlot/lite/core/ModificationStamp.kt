package me.kevinlot.lite.core

import com.intellij.openapi.vfs.VirtualFile

/** The version of the content of a file: a cache compares two of them to know if the file changed. */
@JvmInline
value class ModificationStamp(
    val value: Long,
) {
    companion object {
        fun of(file: VirtualFile): ModificationStamp {
            return ModificationStamp(file.modificationStamp)
        }
    }

    override fun toString(): String {
        return value.toString()
    }
}

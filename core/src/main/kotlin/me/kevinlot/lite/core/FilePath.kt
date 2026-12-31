package me.kevinlot.lite.core

/** The full path of a file or a folder: `/src/app/main.py`. Never an address, see [VfsUrl]. */
@JvmInline
value class FilePath(
    val value: String,
) {
    val name: String
        get() {
            return value.substringAfterLast('/')
        }

    /** The folder that holds this file. */
    val parent: FilePath
        get() {
            return FilePath(value.substringBeforeLast('/'))
        }

    /** Whether this file is in [folder], at any depth. A folder is not below itself. */
    fun isBelow(folder: FilePath): Boolean {
        // no `"$folder/"`: a search scope asks this for each file of the index
        return value.length > folder.value.length && value[folder.value.length] == '/' && value.startsWith(folder.value)
    }

    override fun toString(): String {
        return value
    }
}

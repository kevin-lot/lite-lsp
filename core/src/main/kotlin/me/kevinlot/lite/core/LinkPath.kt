package me.kevinlot.lite.core

/** A path as a file writes it, to name another file: `docs/setup.md`, `../common.yml`. Each format says where it starts from. */
@JvmInline
value class LinkPath(
    val value: String,
) {
    /** All that is before the last segment; empty when there is one segment only. */
    val folder: String
        get() = value.substringBeforeLast('/', "")

    /** The last segment. */
    val name: String
        get() = value.substringAfterLast('/')

    /** The path after the file it names is renamed to [newName]: the folder stays. */
    fun renamed(newName: String): LinkPath {
        if (folder.isEmpty()) return LinkPath(newName)
        return LinkPath("$folder/$newName")
    }

    /** [renamed] for a path that can leave [extension] out (`.just`): it stays out when it was. */
    fun renamed(
        newName: String,
        extension: String,
    ): LinkPath = renamed(if (name.endsWith(extension)) newName else newName.removeSuffix(extension))

    override fun toString() = value
}

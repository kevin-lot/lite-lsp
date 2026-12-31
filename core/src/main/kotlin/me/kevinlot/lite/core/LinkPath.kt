package me.kevinlot.lite.core

/**
 * A path as a file writes it, to name another file: `docs/setup.md`, `../common.yml`. Each format says where it starts
 * from.
 */
@JvmInline
value class LinkPath(
    val value: String,
) {
    /** All that is before the last segment; empty when there is one segment only. */
    val folder: String
        get() {
            return value.substringBeforeLast('/', "")
        }

    /** The last segment. */
    val name: String
        get() {
            return value.substringAfterLast('/')
        }

    override fun toString(): String {
        return value
    }
}

package me.kevinlot.lite.core

/**
 * The address of a file for the virtual file system: `file:///a/lib.rs`, `jar:///a.jar!/`, `temp:///src`. Never a path.
 */
@JvmInline
value class VfsUrl(
    val value: String,
) {
    companion object {
        private const val SCHEME_END = "://"

        fun parseOrNull(value: String): VfsUrl? {
            if (SCHEME_END !in value) return null
            return VfsUrl(value)
        }
    }

    init {
        require(
            SCHEME_END in value,
        ) { "The address of a file must have a scheme: $value" }
    }

    /** The address of [path], relative to this folder. */
    fun child(path: String): VfsUrl {
        return VfsUrl("$value/$path")
    }

    /** Whether [other] is below this folder. */
    fun contains(other: VfsUrl): Boolean {
        return other.value.length > value.length && other.value[value.length] == '/' && other.value.startsWith(value)
    }

    override fun toString(): String {
        return value
    }
}

package me.kevinlot.lite.formats

/**
 * What ties a use to its declaration: a kind, `:`, then the name with its scope if it has one (`var:HOME`,
 * `param:build:target`).
 */
@JvmInline
value class LinkKey(
    val value: String,
) {
    companion object {
        /** The key of a YAML file, by its place. */
        fun of(pointer: JsonPointer): LinkKey {
            return LinkKey("key:$pointer")
        }
    }

    val kind: String
        get() {
            return value.substringBefore(':')
        }

    /** All that follows the kind. */
    val name: String
        get() {
            return value.substringAfter(':')
        }

    override fun toString(): String {
        return value
    }
}

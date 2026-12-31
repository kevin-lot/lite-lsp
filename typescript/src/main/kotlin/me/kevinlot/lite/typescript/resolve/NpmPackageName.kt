package me.kevinlot.lite.typescript.resolve

/**
 * The name of an npm package: one part, or `@scope/` and one part. Never `.` or `..`, which would lead out of
 * `node_modules` and make any folder a library root.
 */
@JvmInline
value class NpmPackageName(
    val value: String,
) {
    companion object {
        fun parseOrNull(value: String): NpmPackageName? {
            if (!isValid(value)) return null
            return NpmPackageName(value)
        }

        private fun isValid(value: String): Boolean {
            val parts = value.split('/')
            val expected = if (value.startsWith("@")) 2 else 1
            if (parts.size != expected) return false
            return parts.none { it.isEmpty() || it == "." || it == ".." || it == "@" || '\\' in it }
        }
    }

    init {
        require(
            isValid(value),
        ) { "Not the name of an npm package: $value" }
    }

    override fun toString(): String {
        return value
    }
}

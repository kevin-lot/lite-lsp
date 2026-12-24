package me.kevinlot.lite.typescript.resolve

/**
 * The name of an npm package: one part, or `@scope/` and one part. Never `.` or `..`, which would lead out of `node_modules` and make any
 * folder a library root.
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
            val scoped = parts.size == 2 && parts[0].startsWith("@")
            if (parts.size != 1 && !scoped) return false
            return parts.none { it.isEmpty() || it == "." || it == ".." || it == "@" || '\\' in it }
        }
    }

    init {
        require(isValid(value)) { "Not the name of an npm package: $value" }
    }

    override fun toString() = value
}

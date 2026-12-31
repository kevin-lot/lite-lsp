package me.kevinlot.lite.core

/** The folder of a project, that [ProjectLayout] finds: `/src/app`. */
@JvmInline
value class ProjectRoot(
    val value: String,
) {
    /** The key of the environment that the project loads. */
    fun asKey(): EnvironmentKey {
        return EnvironmentKey(value)
    }

    /** Whether [path] is below the root. */
    fun contains(path: FilePath): Boolean {
        return path.isBelow(FilePath(value))
    }

    override fun toString(): String {
        return value
    }
}

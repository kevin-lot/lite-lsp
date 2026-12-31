package me.kevinlot.lite.core

/** What a [LiteEnvironments] loads one state for: the path of a project root, or of a manifest. */
@JvmInline
value class EnvironmentKey(
    val value: String,
) {
    override fun toString(): String {
        return value
    }
}

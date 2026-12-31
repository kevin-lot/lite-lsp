package me.kevinlot.lite.core

/**
 * The artifact of a Maven module: `kotlin-stdlib`. It is one folder of the Gradle cache: a path in it would leave the
 * cache.
 */
@JvmInline
value class MavenArtifact(
    val value: String,
) {
    companion object {
        fun parseOrNull(value: String): MavenArtifact? {
            if (!isFolderName(value)) return null
            return MavenArtifact(value)
        }
    }

    init {
        require(
            isFolderName(value),
        ) { "This cannot be a folder of the Gradle cache: $value" }
    }

    override fun toString(): String {
        return value
    }
}

/**
 * The group of a Maven module: `org.jetbrains.kotlin`. It is one folder of the Gradle cache: a path in it would leave
 * the cache.
 */
@JvmInline
value class MavenGroup(
    val value: String,
) {
    companion object {
        fun parseOrNull(value: String): MavenGroup? {
            if (!isFolderName(value)) return null
            return MavenGroup(value)
        }
    }

    init {
        require(
            isFolderName(value),
        ) { "This cannot be a folder of the Gradle cache: $value" }
    }

    override fun toString(): String {
        return value
    }
}

/** The version of a Maven module: `2.1.0`. It is one folder of the Gradle cache: a path in it would leave the cache. */
@JvmInline
value class MavenVersion(
    val value: String,
) {
    companion object {
        fun parseOrNull(value: String): MavenVersion? {
            if (!isFolderName(value)) return null
            return MavenVersion(value)
        }
    }

    init {
        require(
            isFolderName(value),
        ) { "This cannot be a folder of the Gradle cache: $value" }
    }

    override fun toString(): String {
        return value
    }
}

/** A dependency declared as `"group:artifact:version"` (or the Kotlin stdlib of the Kotlin plugin version). */
data class Coordinates(
    val group: MavenGroup,
    val artifact: MavenArtifact,
    val version: MavenVersion,
) {
    companion object {
        /** Null when a part cannot be a folder of the Gradle cache. */
        fun parseOrNull(
            group: String,
            artifact: String,
            version: String,
        ): Coordinates? {
            return Coordinates(
                MavenGroup.parseOrNull(group) ?: return null,
                MavenArtifact.parseOrNull(artifact) ?: return null,
                MavenVersion.parseOrNull(version) ?: return null,
            )
        }
    }
}

/** Whether [text] names one folder: not its parent, and not a path. */
private fun isFolderName(text: String): Boolean {
    return ".." !in text && '/' !in text && '\\' !in text
}

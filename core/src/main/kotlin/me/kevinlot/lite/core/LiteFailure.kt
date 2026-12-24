package me.kevinlot.lite.core

/** Why the plugin cannot read a file or a text of a project, or run a tool. */
sealed interface LiteFailure : Failure {
    /** The `%` escapes of [text] are not correct. */
    data class Decode(
        val text: String,
    ) : LiteFailure {
        override val message = "a wrong % escape in $text"
    }

    /** The links of [path] lead nowhere, or in a circle. */
    data class FollowLinks(
        val path: FilePath,
        val cause: String,
    ) : LiteFailure {
        override val message = "cannot follow the links of $path: $cause"
    }

    data class NoRegularFile(
        val path: FilePath,
    ) : LiteFailure {
        override val message = "$path is not a regular file"
    }

    data class ParseJson(
        val cause: String,
    ) : LiteFailure {
        override val message = "not a JSON object: $cause"
    }

    data class ParseUri(
        val text: String,
    ) : LiteFailure {
        override val message = "not an address: $text"
    }

    /** The state that [key] has holds more than what can be read now. */
    data class PartialState(
        val key: EnvironmentKey,
    ) : LiteFailure {
        override val message = "only a part of $key can be read"
    }

    data class Read(
        val path: FilePath,
        val cause: String,
    ) : LiteFailure {
        override val message = "cannot read $path: $cause"
    }

    data class RunTool(
        val tool: String,
        val cause: String,
    ) : LiteFailure {
        override val message = "cannot run $tool: $cause"
    }

    data class TooLarge(
        val path: FilePath,
    ) : LiteFailure {
        override val message = "$path holds more than ${LiteFiles.MAX_BYTES} bytes"
    }
}

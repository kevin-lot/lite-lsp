package me.kevinlot.lite.core

/**
 * What a function that can fail returns: the value, or the failure. `Result` of Kotlin takes any `Throwable` as its
 * failure.
 */
sealed interface Outcome<out T, out F : Failure> {
    data class Err<out F : Failure>(
        val failure: F,
    ) : Outcome<Nothing, F>

    data class Ok<out T>(
        val value: T,
    ) : Outcome<T, Nothing>
}

interface Failure {
    /** For the logs, not for the user. */
    val message: String
}

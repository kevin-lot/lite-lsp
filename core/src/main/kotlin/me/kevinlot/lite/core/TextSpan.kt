package me.kevinlot.lite.core

import com.intellij.openapi.util.TextRange

/** A piece of a file: where it is, and its [text]. */
data class TextSpan(
    val range: TextRange,
    val text: String,
)

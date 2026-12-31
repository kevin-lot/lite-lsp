package me.kevinlot.lite.dart

/** What a directive writes to name a file: `package:a/b.dart`, `dart:core`, or a relative path. */
@JvmInline
value class DartUri(
    val value: String,
) {
    companion object {
        val CORE = DartUri("dart:core")
    }

    override fun toString(): String {
        return value
    }
}

package me.kevinlot.lite.core

/** The identifier of a library root set, that the platform compares between two changes of its roots. */
@JvmInline
value class LibraryId(
    val value: String,
) {
    override fun toString(): String {
        return value
    }
}

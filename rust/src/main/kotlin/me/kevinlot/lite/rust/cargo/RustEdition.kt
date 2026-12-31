package me.kevinlot.lite.rust.cargo

/** The edition of a crate: a year, `2021`, or `future`, the one that nightly Rust prepares. */
@JvmInline
value class RustEdition(
    val value: String,
) {
    companion object {
        private const val FUTURE = "future"
        private const val YEAR_LENGTH = 4

        /** For a crate that gives none. */
        val DEFAULT = RustEdition("2021")

        fun parseOrNull(value: String): RustEdition? {
            if (!isEdition(value)) return null
            return RustEdition(value)
        }

        private fun isEdition(value: String): Boolean {
            return value == FUTURE || isYear(value)
        }

        private fun isYear(value: String): Boolean {
            return value.length == YEAR_LENGTH && value.all { it in '0'..'9' }
        }
    }

    init {
        require(
            isEdition(value),
        ) { "An edition is a year of 4 digits or `$FUTURE`: $value" }
    }

    /** The module of `std::prelude` that this edition reads: `rust_2021`. */
    val preludeModule: String
        get() {
            return "rust_$value"
        }

    override fun toString(): String {
        return value
    }
}

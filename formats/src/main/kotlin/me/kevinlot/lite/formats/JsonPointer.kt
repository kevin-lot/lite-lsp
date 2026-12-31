package me.kevinlot.lite.formats

/** The place of a value in a JSON or YAML file: `/paths/~1pets/get`. Empty: the whole file. */
@JvmInline
value class JsonPointer(
    val value: String,
) {
    companion object {
        val ROOT = JsonPointer("")

        fun of(segments: List<String>): JsonPointer {
            return segments.fold(ROOT, JsonPointer::child)
        }

        fun parseOrNull(value: String): JsonPointer? {
            if (!isValid(value)) return null
            return JsonPointer(value)
        }

        private fun isValid(value: String): Boolean {
            return value.isEmpty() || value.startsWith("/")
        }
    }

    init {
        require(
            isValid(value),
        ) { "A JSON pointer is empty or starts with a slash: $value" }
    }

    /** The keys and the indices on the way to the value, as the file writes them. */
    val segments: List<String>
        get() {
            return value
                .split('/')
                .drop(1)
                .map(Pointers::unescape)
        }

    fun child(segment: String): JsonPointer {
        return JsonPointer("$value/${Pointers.escape(segment)}")
    }

    override fun toString(): String {
        return value
    }
}

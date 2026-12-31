package me.kevinlot.lite.markdown

/** What a diagram is drawn from, as a SHA-1 in 40 hexadecimal characters: the same key gives the same image. */
@JvmInline
value class DiagramKey(
    val value: String,
) {
    companion object {
        private val SHA1 = Regex("[0-9a-f]{40}")

        fun parseOrNull(value: String): DiagramKey? {
            if (!SHA1.matches(value)) return null
            return DiagramKey(value)
        }
    }

    init {
        require(
            SHA1.matches(value),
        ) { "Not a SHA-1: $value" }
    }

    override fun toString(): String {
        return value
    }
}

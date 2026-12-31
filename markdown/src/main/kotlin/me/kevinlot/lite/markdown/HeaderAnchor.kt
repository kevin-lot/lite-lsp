package me.kevinlot.lite.markdown

/** What a link writes after `#` to name a header: `getting-started`. */
@JvmInline
value class HeaderAnchor(
    val value: String,
) {
    override fun toString(): String {
        return value
    }
}

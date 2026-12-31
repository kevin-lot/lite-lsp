package me.kevinlot.lite.formats

/** The name of a format in the code: `Yaml`. The id of its language is `LiteYaml`. */
@JvmInline
value class FormatId(
    val value: String,
) {
    override fun toString(): String {
        return value
    }
}

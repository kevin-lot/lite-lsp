package me.kevinlot.lite.dart

/**
 * The key of a message without its case and underscores: `Button_Cancel` and its getter `buttonCancel` have the same
 * one.
 */
@JvmInline
value class ArbKey
private constructor(
    val value: String,
) {
    companion object {
        /** The key of [name], as an `.arb` file or the generated getter writes it. */
        fun of(name: String): ArbKey {
            return ArbKey(name.replace("_", "").lowercase())
        }
    }

    override fun toString(): String {
        return value
    }
}

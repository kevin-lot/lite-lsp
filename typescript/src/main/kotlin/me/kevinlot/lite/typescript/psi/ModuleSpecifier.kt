package me.kevinlot.lite.typescript.psi

/** What a file writes to name a module: `./util`, `@scope/lib/sub`, `node:fs`. */
@JvmInline
value class ModuleSpecifier(
    val value: String,
) {
    val isRelative: Boolean
        get() {
            return value.startsWith("./") || value.startsWith("../") || value == "." || value == ".."
        }

    override fun toString(): String {
        return value
    }
}

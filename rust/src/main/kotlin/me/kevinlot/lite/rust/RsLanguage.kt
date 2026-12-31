package me.kevinlot.lite.rust

import com.intellij.lang.Language
import com.intellij.psi.FileViewProvider
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType

class RsFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    RsLanguage,
    RsFileType,
    "Rust file",
)

object RsFileType : LiteFileType(
    RsLanguage,
    description = "Rust source file",
    extension = "rs",
    icon = "/icons/rust.svg",
    name = "Rust (Lite)",
)

/** Distinct id from the official plugin ("Rust") so both can coexist on disk. */
object RsLanguage : Language(
    "LiteRust",
) {
    override fun getDisplayName(): String {
        return "Rust"
    }

    override fun isCaseSensitive(): Boolean {
        return true
    }

    private fun readResolve(): Any {
        return RsLanguage
    }
}

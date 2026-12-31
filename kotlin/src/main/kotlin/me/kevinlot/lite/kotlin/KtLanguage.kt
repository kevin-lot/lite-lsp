package me.kevinlot.lite.kotlin

import com.intellij.lang.Language
import com.intellij.psi.FileViewProvider
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType

class KtFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    KtLanguage,
    KtFileType,
    "Kotlin file",
) {
    val isScript: Boolean
        get() {
            return name.endsWith(".kts")
        }
}

object KtFileType : LiteFileType(
    KtLanguage,
    description = "Kotlin source file",
    extension = "kt",
    icon = "/icons/kotlin.svg",
    name = "Kotlin (Lite)",
)

/** Distinct id from the official plugin ("kotlin") so both can coexist on disk. */
object KtLanguage : Language(
    "LiteKotlin",
) {
    override fun getDisplayName(): String {
        return "Kotlin"
    }

    private fun readResolve(): Any {
        return KtLanguage
    }
}

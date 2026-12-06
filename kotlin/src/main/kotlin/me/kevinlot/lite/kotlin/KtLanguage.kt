package me.kevinlot.lite.kotlin

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.Language
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.FileViewProvider
import javax.swing.Icon

class KtFile(
    viewProvider: FileViewProvider,
) : PsiFileBase(viewProvider, KtLanguage) {
    val isScript: Boolean get() = name.endsWith(".kts")

    override fun getFileType() = KtFileType

    override fun toString(): String = "Kotlin file"
}

object KtFileType : LanguageFileType(KtLanguage) {
    private val ICON: Icon by lazy { IconLoader.getIcon("/icons/kotlin.svg", KtFileType::class.java) }

    override fun getDefaultExtension(): String = "kt"

    override fun getDescription(): String = "Kotlin source file"

    override fun getIcon(): Icon = ICON

    override fun getName(): String = "Kotlin (Lite)"
}

/** Distinct id from the official plugin ("kotlin") so both can coexist on disk. */
object KtLanguage : Language("LiteKotlin") {
    override fun getDisplayName(): String = "Kotlin"

    private fun readResolve(): Any = KtLanguage
}

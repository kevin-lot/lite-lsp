package me.kevinlot.lite.rust

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.Language
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.FileViewProvider
import javax.swing.Icon

class RsFile(
    viewProvider: FileViewProvider,
) : PsiFileBase(viewProvider, RsLanguage) {
    override fun getFileType() = RsFileType

    override fun toString(): String = "Rust file"
}

object RsFileType : LanguageFileType(RsLanguage) {
    private val ICON: Icon by lazy { IconLoader.getIcon("/icons/rust.svg", RsFileType::class.java) }

    override fun getDefaultExtension(): String = "rs"

    override fun getDescription(): String = "Rust source file"

    override fun getIcon(): Icon = ICON

    override fun getName(): String = "Rust (Lite)"
}

/** Distinct id from the official plugin ("Rust") so both can coexist on disk. */
object RsLanguage : Language("LiteRust") {
    override fun getDisplayName(): String = "Rust"

    override fun isCaseSensitive(): Boolean = true

    private fun readResolve(): Any = RsLanguage
}

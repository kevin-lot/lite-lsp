package me.kevinlot.lite.typescript

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.Language
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.FileViewProvider
import javax.swing.Icon

class TsFile(
    viewProvider: FileViewProvider,
) : PsiFileBase(viewProvider, TsLanguage) {
    companion object {
        private val JS = setOf("js", "jsx", "mjs", "cjs")
        private val NO_JSX = setOf("ts", "mts", "cts")

        /** JSX everywhere but in `.ts` files (where `<T>x` is a type assertion). */
        fun hasJsx(name: String?) = name == null || name.substringAfterLast('.') !in NO_JSX

        fun isDeclaration(name: String) = name.endsWith(".d.ts") || name.endsWith(".d.mts") || name.endsWith(".d.cts")

        fun isJavaScript(name: String) = name.substringAfterLast('.') in JS
    }

    val isDeclarationFile: Boolean get() = isDeclaration(name)

    override fun getFileType() = when {
        isJavaScript(name) -> JsFileType
        else -> TsFileType
    }

    override fun toString(): String = "TypeScript file"
}

object JsFileType : LanguageFileType(TsLanguage, true) {
    private val ICON: Icon by lazy { IconLoader.getIcon("/icons/javascript.svg", JsFileType::class.java) }

    override fun getDefaultExtension(): String = "js"

    override fun getDescription(): String = "JavaScript source file"

    override fun getDisplayName(): String = "JavaScript"

    override fun getIcon(): Icon = ICON

    override fun getName(): String = "JavaScript (Lite)"
}

object TsFileType : LanguageFileType(TsLanguage) {
    private val ICON: Icon by lazy { IconLoader.getIcon("/icons/typescript.svg", TsFileType::class.java) }

    override fun getDefaultExtension(): String = "ts"

    override fun getDescription(): String = "TypeScript source file"

    override fun getDisplayName(): String = "TypeScript"

    override fun getIcon(): Icon = ICON

    override fun getName(): String = "TypeScript (Lite)"
}

/**
 * One language for TypeScript and JavaScript (TypeScript is a superset: one parser, one resolver).
 * Distinct id from the official plugin ("TypeScript", "JavaScript") so both can coexist on disk.
 */
object TsLanguage : Language("LiteTypeScript") {
    override fun getDisplayName(): String = "TypeScript/JavaScript"

    private fun readResolve(): Any = TsLanguage
}

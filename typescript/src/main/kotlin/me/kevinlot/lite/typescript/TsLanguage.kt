package me.kevinlot.lite.typescript

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.Language
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import me.kevinlot.lite.core.LiteFileType

class TsFile(
    viewProvider: FileViewProvider,
) : PsiFileBase(
    viewProvider,
    TsLanguage,
) {
    companion object {
        private val JS = setOf("js", "jsx", "mjs", "cjs")
        private val NO_JSX = setOf("ts", "mts", "cts")

        /** JSX everywhere but in `.ts` files (where `<T>x` is a type assertion). */
        fun hasJsx(name: String?): Boolean {
            return name == null || name.substringAfterLast('.') !in NO_JSX
        }

        fun isDeclaration(name: String): Boolean {
            return name.endsWith(".d.ts") || name.endsWith(".d.mts") || name.endsWith(".d.cts")
        }

        fun isJavaScript(name: String): Boolean {
            return name.substringAfterLast('.') in JS
        }
    }

    val isDeclarationFile: Boolean
        get() {
            return isDeclaration(name)
        }

    override fun getFileType(): FileType {
        return if (isJavaScript(name)) JsFileType else TsFileType
    }

    override fun toString(): String {
        return "TypeScript file"
    }
}

object JsFileType : LiteFileType(
    TsLanguage,
    description = "JavaScript source file",
    displayName = "JavaScript",
    extension = "js",
    icon = "/icons/javascript.svg",
    name = "JavaScript (Lite)",
    secondary = true,
)

object TsFileType : LiteFileType(
    TsLanguage,
    description = "TypeScript source file",
    displayName = "TypeScript",
    extension = "ts",
    icon = "/icons/typescript.svg",
    name = "TypeScript (Lite)",
)

/**
 * One language for TypeScript and JavaScript (TypeScript is a superset: one parser, one resolver). Distinct id from the
 * official plugin ("TypeScript", "JavaScript") so both can coexist on disk.
 */
object TsLanguage : Language(
    "LiteTypeScript",
) {
    override fun getDisplayName(): String {
        return "TypeScript/JavaScript"
    }

    private fun readResolve(): Any {
        return TsLanguage
    }
}

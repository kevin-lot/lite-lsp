package me.kevinlot.lite.shell

import com.intellij.lang.Language
import com.intellij.psi.FileViewProvider
import com.intellij.psi.tree.IFileElementType
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType
import me.kevinlot.lite.core.LiteParserDefinition

class ShFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    ShLanguage,
    ShFileType,
    "Shell file",
)

class ShParserDefinition : LiteParserDefinition(
    comments = ShTokens.COMMENTS,
    element = ShPsi::create,
    file = ::ShFile,
    fileNode = FILE,
    lexer = ::ShLexer,
    parser = ::ShParser,
    strings = ShTokens.STRINGS,
) {
    companion object {
        val FILE = IFileElementType("LITE_SHELL_FILE", ShLanguage)
    }
}

object ShFileType : LiteFileType(
    ShLanguage,
    description = "Shell script",
    displayName = "Shell",
    extension = "sh",
    icon = "/icons/shell.svg",
    name = "Shell (Lite)",
)

/** POSIX sh, bash and zsh: one language (their common syntax; zsh/bash extensions are tolerated). */
object ShLanguage : Language(
    "LiteShell",
) {
    override fun getDisplayName(): String {
        return "Shell"
    }

    private fun readResolve(): Any {
        return ShLanguage
    }
}

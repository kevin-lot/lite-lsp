package me.kevinlot.lite.shell

import com.intellij.lang.Language
import com.intellij.psi.FileViewProvider
import com.intellij.psi.tree.IFileElementType
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.shell.upstream.ShLexer
import me.kevinlot.lite.shell.upstream.ShParser
import me.kevinlot.lite.shell.upstream.ShTokenTypes

class ShFile(
    viewProvider: FileViewProvider,
) : LiteFile(viewProvider, ShLanguage, ShFileType, "Shell file")

/** The lexer and parser imported from intellij-community (`tools/import_shell.py`); the PSI is [ShPsi]. */
class ShParserDefinition :
    LiteParserDefinition(
        comments = ShTokenTypes.commentTokens,
        element = ShPsi::create,
        file = ::ShFile,
        fileNode = FILE,
        lexer = ::ShLexer,
        parser = ::ShParser,
        strings = ShTokenTypes.stringLiterals,
        whitespaces = ShTokenTypes.whitespaceTokens,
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
object ShLanguage : Language("LiteShell") {
    override fun getDisplayName(): String = "Shell"

    private fun readResolve(): Any = ShLanguage
}

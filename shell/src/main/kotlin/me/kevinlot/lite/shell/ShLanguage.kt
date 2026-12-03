package me.kevinlot.lite.shell

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.ASTNode
import com.intellij.lang.Language
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.shell.upstream.ShLexer
import me.kevinlot.lite.shell.upstream.ShParser
import me.kevinlot.lite.shell.upstream.ShTokenTypes
import javax.swing.Icon

/** POSIX sh, bash and zsh: one language (their common syntax; zsh/bash extensions are tolerated). */
object ShLanguage : Language("LiteShell") {
    private fun readResolve(): Any = ShLanguage

    override fun getDisplayName(): String = "Shell"
}

object ShFileType : LanguageFileType(ShLanguage) {
    override fun getName(): String = "Shell (Lite)"

    override fun getDisplayName(): String = "Shell"

    override fun getDescription(): String = "Shell script"

    override fun getDefaultExtension(): String = "sh"

    override fun getIcon(): Icon = ICON

    private val ICON: Icon by lazy { IconLoader.getIcon("/icons/shell.svg", ShFileType::class.java) }
}

class ShFile(
    viewProvider: FileViewProvider,
) : PsiFileBase(viewProvider, ShLanguage) {
    override fun getFileType() = ShFileType

    override fun toString(): String = "Shell file"
}

/** The lexer and parser imported from intellij-community (`tools/import_shell.py`); the PSI is [ShPsi]. */
class ShParserDefinition : ParserDefinition {
    override fun createLexer(project: Project?): Lexer = ShLexer()

    override fun createParser(project: Project?): PsiParser = ShParser()

    override fun getFileNodeType(): IFileElementType = FILE

    override fun getCommentTokens(): TokenSet = ShTokenTypes.commentTokens

    override fun getStringLiteralElements(): TokenSet = ShTokenTypes.stringLiterals

    override fun getWhitespaceTokens(): TokenSet = ShTokenTypes.whitespaceTokens

    override fun createElement(node: ASTNode): PsiElement = ShPsi.create(node)

    override fun createFile(viewProvider: FileViewProvider): PsiFile = ShFile(viewProvider)

    companion object {
        val FILE = IFileElementType("LITE_SHELL_FILE", ShLanguage)
    }
}

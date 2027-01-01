package me.kevinlot.lite.core

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.icons.AllIcons
import com.intellij.lang.ASTNode
import com.intellij.lang.Language
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lang.refactoring.RefactoringSupportProvider
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import javax.swing.Icon

/**
 * The color keys of a language. Each key name starts with [prefix] (`SCALA_KEYWORD`): the saved colors of the user use
 * these names.
 */
open class LiteColors(
    private val prefix: String,
) {
    protected fun key(
        name: String,
        fallback: TextAttributesKey,
    ): TextAttributesKey {
        return TextAttributesKey.createTextAttributesKey("${prefix}_$name", fallback)
    }
}

/** The PSI file of a language: its [fileType], and [label] in the PSI tree. */
open class LiteFile(
    viewProvider: FileViewProvider,
    language: Language,
    private val fileType: FileType,
    private val label: String,
) : PsiFileBase(
    viewProvider,
    language,
) {
    override fun getFileType(): FileType {
        return fileType
    }

    override fun toString(): String {
        return label
    }
}

/**
 * A file type of a language. [name] is unique in the IDE; [displayName] is null when the name of the language is
 * correct. [icon] is a resource of the module of the subclass, else the text icon: with none, the name shifts.
 */
open class LiteFileType(
    language: Language,
    private val description: String,
    private val displayName: String? = null,
    private val extension: String,
    private val icon: String? = null,
    private val name: String,
    secondary: Boolean = false,
) : LanguageFileType(
    language,
    secondary,
) {
    private val loadedIcon: Icon by lazy { icon?.let { IconLoader.getIcon(it, javaClass) } ?: AllIcons.FileTypes.Text }

    override fun getDefaultExtension(): String {
        return extension
    }

    override fun getDescription(): String {
        return description
    }

    override fun getDisplayName(): String {
        return displayName ?: super.getDisplayName()
    }

    override fun getIcon(): Icon {
        return loadedIcon
    }

    override fun getName(): String {
        return name
    }
}

/** A syntax highlighter factory that gives a new highlighter from [create] for each file. */
open class LiteHighlighterFactory(
    private val create: () -> SyntaxHighlighter,
) : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(
        project: Project?,
        virtualFile: VirtualFile?,
    ): SyntaxHighlighter {
        return create()
    }
}

/** The parser definition of a language, from its parts. The default whitespace is the platform token. */
open class LiteParserDefinition(
    private val comments: TokenSet,
    private val element: (ASTNode) -> PsiElement,
    private val file: (FileViewProvider) -> PsiFile,
    private val fileNode: IFileElementType,
    private val lexer: () -> Lexer,
    private val parser: () -> PsiParser,
    private val strings: TokenSet = TokenSet.EMPTY,
    private val whitespaces: TokenSet = TokenSet.WHITE_SPACE,
) : ParserDefinition {
    override fun createElement(node: ASTNode): PsiElement {
        return element(node)
    }

    override fun createFile(viewProvider: FileViewProvider): PsiFile {
        return file(viewProvider)
    }

    override fun createLexer(project: Project?): Lexer {
        return lexer()
    }

    override fun createParser(project: Project?): PsiParser {
        return parser()
    }

    override fun getCommentTokens(): TokenSet {
        return comments
    }

    override fun getFileNodeType(): IFileElementType {
        return fileNode
    }

    override fun getStringLiteralElements(): TokenSet {
        return strings
    }

    override fun getWhitespaceTokens(): TokenSet {
        return whitespaces
    }
}

/**
 * In-place rename in the editor: of a [local] element (a scope of one file), and of a [member] (usages in other files
 * too). A member of the [hierarchy] is never local: its rename changes its whole family.
 */
open class LiteRefactoringSupport(
    private val hierarchy: LiteHierarchy? = null,
    private val local: (PsiElement) -> Boolean = { false },
    private val member: (PsiElement) -> Boolean,
) : RefactoringSupportProvider() {
    override fun isInplaceRenameAvailable(
        element: PsiElement,
        context: PsiElement?,
    ): Boolean {
        return local(element) && hierarchy?.isMember(element) != true
    }

    override fun isMemberInplaceRenameAvailable(
        element: PsiElement,
        context: PsiElement?,
    ): Boolean {
        return member(element)
    }
}

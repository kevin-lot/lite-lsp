/*
 * The file of an Angular template: HTML with the template syntax laid over it (the platform's template languages).
 * This language holds `{{ … }}`, `@if (…)`, `@for (…)`, `@let …;`; the rest is the HTML plugin's own tree.
 */

package me.kevinlot.lite.typescript.angular

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.icons.AllIcons
import com.intellij.lang.ASTNode
import com.intellij.lang.Language
import com.intellij.lang.LanguageParserDefinitions
import com.intellij.lang.html.HTMLLanguage
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.ex.util.LayerDescriptor
import com.intellij.openapi.editor.ex.util.LayeredLexerEditorHighlighter
import com.intellij.openapi.editor.highlighter.EditorHighlighter
import com.intellij.openapi.fileTypes.EditorHighlighterProvider
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.fileTypes.TemplateLanguageFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.FileViewProvider
import com.intellij.psi.FileViewProviderFactory
import com.intellij.psi.LiteralTextEscaper
import com.intellij.psi.MultiplePsiFilesPerDocumentFileViewProvider
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.PsiManager
import com.intellij.psi.TokenType
import com.intellij.psi.impl.source.PsiFileImpl
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.templateLanguages.TemplateDataElementType
import com.intellij.psi.templateLanguages.TemplateLanguage
import com.intellij.psi.templateLanguages.TemplateLanguageFileViewProvider
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.OuterLanguageElementType
import com.intellij.psi.tree.TokenSet
import javax.swing.Icon
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.LiteLexer
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.core.LiteParserDefinition

/** The HTML between the template syntax keeps the colors of HTML. */
class AngularEditorHighlighterProvider : EditorHighlighterProvider {
    override fun getEditorHighlighter(
        project: Project?,
        fileType: FileType,
        virtualFile: VirtualFile?,
        colors: EditorColorsScheme,
    ): EditorHighlighter {
        return LayeredLexerEditorHighlighter(AngularHighlighter(), colors).apply {
            SyntaxHighlighterFactory
                .getSyntaxHighlighter(
                    HTMLLanguage.INSTANCE,
                    project,
                    virtualFile,
                )
                .let { registerLayer(
                    AngularTokens.CONTENT,
                    LayerDescriptor(it, ""),
                ) }
        }
    }
}

class AngularFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    AngularLanguage,
    AngularFileType,
    "Angular template",
)

/** An expression of the template, read as TypeScript (see [AngularInjector]). */
class AngularFragment(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
), PsiLanguageInjectionHost {
    val kind: IElementType
        get() {
            return node.firstChildNode.elementType
        }

    override fun createLiteralTextEscaper(): LiteralTextEscaper<AngularFragment> {
        return LiteralTextEscaper.createSimple(this)
    }

    override fun isValidHost(): Boolean {
        return true
    }

    override fun updateText(text: String): PsiLanguageInjectionHost {
        (node.firstChildNode as LeafElement).replaceWithText(text)
        return this
    }
}

class AngularHighlighter : SyntaxHighlighterBase() {
    private companion object {
        val BRACES = arrayOf(DefaultLanguageHighlighterColors.BRACES)
        val KEYWORD = arrayOf(DefaultLanguageHighlighterColors.KEYWORD)
    }

    override fun getHighlightingLexer(): Lexer {
        return AngularLexer()
    }

    override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> {
        return when (tokenType) {
            AngularTokens.BRACES,
            AngularTokens.PUNCTUATION -> BRACES
            AngularTokens.KEYWORD -> KEYWORD
            else -> TextAttributesKey.EMPTY_ARRAY
        }
    }
}

class AngularHighlighterFactory : LiteHighlighterFactory(
    ::AngularHighlighter,
)

/** HTML until `{{` or a block keyword; the state says what the template syntax expects next. */
class AngularLexer : LiteLexer() {
    private companion object {
        const val BLOCK = 2
        const val DEFER = 4
        const val DEFER_HEADER = 7
        const val HEADER = 5
        const val HEADER_OF = HEADER - BLOCK
        const val INTERPOLATION = 1
        const val LET = 8
        const val LOOP = 3
        const val LOOP_HEADER = 6

        const val TEXT = 0
        val DEFERRED = setOf(
            "@defer",
            "@error",
            "@loading",
            "@placeholder",
        )
        val HEADERS = mapOf(
            DEFER_HEADER to AngularTokens.TRIGGERS,
            HEADER to AngularTokens.HEADER,
            LOOP_HEADER to AngularTokens.LOOP,
        )
    }

    private var text = ""
    private var state = TEXT

    override fun next(): IElementType {
        val c = text[start]
        return when (state) {
            BLOCK,
            LOOP,
            DEFER -> {
                when {
                    c.isWhitespace() -> token(TokenType.WHITE_SPACE, blanks(), state)
                    c == '(' -> token(
                        AngularTokens.PUNCTUATION,
                        start + 1,
                        state + HEADER_OF,
                    )
                    else -> content()
                }
            }
            HEADER,
            LOOP_HEADER,
            DEFER_HEADER -> {
                when {
                    c == ')' -> token(
                        AngularTokens.PUNCTUATION,
                        start + 1,
                        TEXT,
                    )
                    else -> token(
                        HEADERS.getValue(state),
                        AngularSyntax.closing(text, start, ')') ?: end,
                        state,
                    )
                }
            }
            INTERPOLATION -> {
                when {
                    text.startsWith("}}", start) -> token(AngularTokens.BRACES, start + 2, TEXT)
                    else -> {
                        token(
                            AngularTokens.EXPRESSION,
                            text.indexOf("}}", start).takeIf { it in start until end } ?: end,
                            INTERPOLATION,
                        )
                    }
                }
            }
            LET -> {
                when {
                    c.isWhitespace() -> token(TokenType.WHITE_SPACE, blanks(), LET)
                    c == ';' -> token(
                        AngularTokens.PUNCTUATION,
                        start + 1,
                        TEXT,
                    )
                    else -> token(
                        AngularTokens.DECLARATION,
                        AngularSyntax.closing(text, start, ';') ?: end,
                        LET,
                    )
                }
            }
            else -> content()
        }
    }

    override fun reset(initialState: Int) {
        text = buf.toString()
        state = initialState
    }

    override fun stateHere(): Int {
        return state
    }

    private fun blanks(): Int {
        return (start until end).firstOrNull { !text[it].isWhitespace() } ?: end
    }

    private fun content(): IElementType {
        val keyword = keywordAt(start)
        return when {
            text.startsWith("{{", start) -> token(
                AngularTokens.BRACES,
                start + 2,
                INTERPOLATION,
            )
            keyword != null -> {
                token(
                    AngularTokens.KEYWORD,
                    start + keyword.length,
                    when (keyword) {
                        "@let" -> LET
                        "@for" -> LOOP
                        in DEFERRED -> DEFER
                        else -> BLOCK
                    },
                )
            }
            else -> {
                token(
                    AngularTokens.CONTENT,
                    (start + 1 until end).firstOrNull { text.startsWith("{{", it) || keywordAt(it) != null } ?: end,
                    TEXT,
                )
            }
        }
    }

    private fun keywordAt(at: Int): String? {
        if (text[at] != '@' || text.getOrNull(at - 1)?.let { it.isLetterOrDigit() || it == '@' } == true) return null
        return AngularSyntax.KEYWORD
            .matchAt(text, at)
            ?.value
    }

    private fun token(
        type: IElementType,
        stop: Int,
        next: Int,
    ): IElementType {
        pos = stop.coerceIn(start + 1, end)
        state = next
        return type
    }
}

class AngularParser : LiteParser() {
    override fun file() {
        while (!b.eof()) {
            when (b.tokenType) {
                in AngularTokens.FRAGMENTS -> leaf(AngularTokens.FRAGMENT)
                else -> advance()
            }
        }
    }
}

class AngularParserDefinition : LiteParserDefinition(
    comments = TokenSet.EMPTY,
    element = ::AngularFragment,
    file = ::AngularFile,
    fileNode = AngularTokens.FILE,
    lexer = ::AngularLexer,
    parser = ::AngularParser,
)

class AngularViewProvider(
    manager: PsiManager,
    file: VirtualFile,
    eventSystemEnabled: Boolean,
) : MultiplePsiFilesPerDocumentFileViewProvider(
    manager,
    file,
    eventSystemEnabled,
), TemplateLanguageFileViewProvider {
    override fun cloneInner(copy: VirtualFile): MultiplePsiFilesPerDocumentFileViewProvider {
        return AngularViewProvider(manager, copy, false)
    }

    override fun createFile(language: Language): PsiFile? {
        val file = LanguageParserDefinitions.INSTANCE
            .forLanguage(language)
            ?.createFile(this)
            ?: return null
        if (language == HTMLLanguage.INSTANCE) (file as PsiFileImpl).contentElementType = AngularTokens.TEMPLATE_DATA
        return file
    }

    override fun getBaseLanguage(): Language {
        return AngularLanguage
    }

    override fun getLanguages(): Set<Language> {
        return setOf(AngularLanguage, HTMLLanguage.INSTANCE)
    }

    override fun getTemplateDataLanguage(): Language {
        return HTMLLanguage.INSTANCE
    }
}

class AngularViewProviderFactory : FileViewProviderFactory {
    override fun createFileViewProvider(
        file: VirtualFile,
        language: Language?,
        manager: PsiManager,
        eventSystemEnabled: Boolean,
    ): FileViewProvider {
        return AngularViewProvider(manager, file, eventSystemEnabled)
    }
}

object AngularFileType : LanguageFileType(
    AngularLanguage,
), TemplateLanguageFileType {
    override fun getDefaultExtension(): String {
        return "component.html"
    }

    override fun getDescription(): String {
        return "Angular template (Lite)"
    }

    override fun getIcon(): Icon {
        return AllIcons.FileTypes.Html
    }

    override fun getName(): String {
        return "Angular template (Lite)"
    }
}

object AngularLanguage : Language(
    "LiteAngular",
), TemplateLanguage {
    override fun getDisplayName(): String {
        return "Angular template (Lite)"
    }
}

object AngularTokens {
    val BRACES = IElementType("BRACES", AngularLanguage)
    val CONTENT = IElementType("CONTENT", AngularLanguage)
    val DECLARATION = IElementType("DECLARATION", AngularLanguage)
    val EXPRESSION = IElementType("EXPRESSION", AngularLanguage)
    val HEADER = IElementType("HEADER", AngularLanguage)
    val KEYWORD = IElementType("KEYWORD", AngularLanguage)
    val LOOP = IElementType("LOOP", AngularLanguage)
    val OUTER = OuterLanguageElementType("OUTER", AngularLanguage)
    val PUNCTUATION = IElementType("PUNCTUATION", AngularLanguage)
    val TRIGGERS = IElementType("TRIGGERS", AngularLanguage)

    val FILE = IFileElementType(AngularLanguage)
    val FRAGMENT = IElementType("FRAGMENT", AngularLanguage)
    val FRAGMENTS = TokenSet.create(
        DECLARATION,
        EXPRESSION,
        HEADER,
        LOOP,
        TRIGGERS,
    )
    val TEMPLATE_DATA = TemplateDataElementType(
        "LITE_ANGULAR_HTML",
        AngularLanguage,
        CONTENT,
        OUTER,
    )
}

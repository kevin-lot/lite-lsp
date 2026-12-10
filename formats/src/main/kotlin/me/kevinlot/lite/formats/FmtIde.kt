package me.kevinlot.lite.formats

import com.intellij.lang.BracePair
import com.intellij.lang.Commenter
import com.intellij.lang.PairedBraceMatcher
import com.intellij.lang.cacheBuilder.DefaultWordsScanner
import com.intellij.lang.cacheBuilder.WordsScanner
import com.intellij.lang.findUsages.FindUsagesProvider
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

open class FmtBraceMatcher(
    format: Format,
) : PairedBraceMatcher {
    private val pairs = arrayOf(
        bracePair(format, Cat.LBRACE, Cat.RBRACE, structural = true),
        bracePair(format, Cat.LBRACKET, Cat.RBRACKET, structural = false),
        bracePair(format, Cat.LPAREN, Cat.RPAREN, structural = false),
    )

    override fun getCodeConstructStart(
        file: PsiFile?,
        openingBraceOffset: Int,
    ) = openingBraceOffset

    override fun getPairs() = pairs

    override fun isPairedBracesAllowedBeforeType(
        lbraceType: IElementType,
        contextType: IElementType?,
    ) = true

    private fun bracePair(
        format: Format,
        left: Cat,
        right: Cat,
        structural: Boolean,
    ): BracePair {
        val leftToken = format.token(left)
        val rightToken = format.token(right)
        return BracePair(leftToken, rightToken, structural)
    }
}

open class FmtCommenter(
    private val format: Format,
) : Commenter {
    override fun getBlockCommentPrefix() = format.blockComment?.first

    override fun getBlockCommentSuffix() = format.blockComment?.second

    override fun getCommentedBlockCommentPrefix(): String? = null

    override fun getCommentedBlockCommentSuffix(): String? = null

    override fun getLineCommentPrefix() = format.lineComment
}

open class FmtFindUsagesProvider(
    private val format: Format,
) : FindUsagesProvider {
    override fun canFindUsagesFor(element: PsiElement) = element is FmtWord && element.decl != null

    override fun getDescriptiveName(element: PsiElement) = (element as? FmtWord)?.name.orEmpty()

    override fun getHelpId(element: PsiElement): String? = null

    override fun getNodeText(
        element: PsiElement,
        useFullName: Boolean,
    ) = getDescriptiveName(element)

    override fun getType(element: PsiElement) = (element as? FmtWord)?.decl?.key?.substringBefore(':') ?: "name"

    override fun getWordsScanner(): WordsScanner {
        val lexer = format.lexer()
        return DefaultWordsScanner(lexer, format.nameTokens, TokenSet.create(format.token(Cat.COMMENT)), TokenSet.EMPTY)
    }
}

open class FmtHighlighterFactory(
    private val format: Format,
) : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(
        project: Project?,
        virtualFile: VirtualFile?,
    ): SyntaxHighlighter {
        return object : SyntaxHighlighterBase() {
            override fun getHighlightingLexer(): Lexer = format.lexer()

            override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> = pack((t as? FmtToken)?.cat?.key)
        }
    }
}

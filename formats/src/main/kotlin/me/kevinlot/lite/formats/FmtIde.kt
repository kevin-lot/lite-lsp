package me.kevinlot.lite.formats

import com.intellij.lang.BracePair
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteCommenter
import me.kevinlot.lite.core.LiteFindUsagesProvider

class FmtBraceMatcher(
    format: Format,
) : LiteBraceMatcher(
    BracePair(
        format.token(Cat.LBRACE),
        format.token(Cat.RBRACE),
        true,
    ),
    BracePair(
        format.token(Cat.LBRACKET),
        format.token(Cat.RBRACKET),
        false,
    ),
    BracePair(
        format.token(Cat.LPAREN),
        format.token(Cat.RPAREN),
        false,
    ),
)

class FmtCommenter(
    format: Format,
) : LiteCommenter(
    format.lineComment,
    format.blockComment,
)

class FmtFindUsagesProvider(
    format: Format,
) : LiteFindUsagesProvider(
    format::lexer,
    format.nameTokens,
    TokenSet.create(format.token(Cat.COMMENT)),
    TokenSet.EMPTY,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is FmtWord && element.decl != null
    }

    override fun kindOf(element: PsiElement): String {
        return (element as? FmtWord)?.decl?.key?.kind ?: "name"
    }
}

class FmtHighlighterFactory(
    private val format: Format,
) : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(
        project: Project?,
        virtualFile: VirtualFile?,
    ): SyntaxHighlighter {
        return object : SyntaxHighlighterBase() {
            override fun getHighlightingLexer(): Lexer {
                return format.lexer()
            }

            override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
                return pack((t as? FmtToken)?.cat?.key)
            }
        }
    }
}

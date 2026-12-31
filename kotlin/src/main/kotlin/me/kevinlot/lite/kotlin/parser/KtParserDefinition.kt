package me.kevinlot.lite.kotlin.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilderFactory
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IFileElementType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.kotlin.KtFile
import me.kevinlot.lite.kotlin.KtLanguage
import me.kevinlot.lite.kotlin.lexer.KtLexer
import me.kevinlot.lite.kotlin.lexer.KtTokens
import me.kevinlot.lite.kotlin.psi.KtPsiFactoryImpl

class KtParserDefinition : LiteParserDefinition(
    comments = KtTokens.COMMENTS,
    element = KtPsiFactoryImpl::create,
    file = ::KtFile,
    fileNode = KtFileElementType,
    lexer = ::KtLexer,
    parser = { KtParser(isScript = false) },
    strings = KtTokens.STRINGS,
    whitespaces = KtTokens.WHITESPACES,
)

/** File root: `.kts` files are parsed as scripts (top-level statements), `.kt` as regular files. */
object KtFileElementType : IFileElementType(
    "LITE_KOTLIN_FILE",
    KtLanguage,
) {
    // null for an empty file: its tree has no node
    override fun doParseContents(
        chameleon: ASTNode,
        psi: PsiElement,
    ): ASTNode? {
        val builder = PsiBuilderFactory
            .getInstance()
            .createBuilder(
                psi.project,
                chameleon,
                KtLexer(),
                language,
                chameleon.chars,
            )
        val isScript = psi.containingFile?.name?.endsWith(".kts") == true
        return KtParser(isScript)
            .parse(this, builder)
            .firstChildNode
    }
}

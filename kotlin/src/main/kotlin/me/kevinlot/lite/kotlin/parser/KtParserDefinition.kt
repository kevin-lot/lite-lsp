package me.kevinlot.lite.kotlin.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilderFactory
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.kotlin.KtFile
import me.kevinlot.lite.kotlin.KtLanguage
import me.kevinlot.lite.kotlin.psi.KtPsiFactoryImpl
import me.kevinlot.lite.kotlin.upstream.lexer.KotlinLexer
import me.kevinlot.lite.kotlin.upstream.lexer.KtTokens
import me.kevinlot.lite.kotlin.upstream.parser.KtParser

class KtParserDefinition : LiteParserDefinition(
    comments = COMMENTS,
    element = KtPsiFactoryImpl::create,
    file = ::KtFile,
    fileNode = KtFileElementType,
    lexer = ::KotlinLexer,
    parser = { KtParser(false) },
    strings = KtTokens.STRINGS,
    whitespaces = KtTokens.WHITESPACES,
) {
    companion object {
        /** KDoc included: it is a plain comment token here. */
        val COMMENTS: TokenSet = TokenSet.orSet(KtTokens.COMMENTS, TokenSet.create(KtTokens.DOC_COMMENT))
    }
}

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
            .createBuilder(psi.project, chameleon, KotlinLexer(), language, chameleon.chars)
        val script = psi.containingFile?.name?.endsWith(".kts") == true
        return KtParser(script)
            .parse(this, builder)
            .firstChildNode
    }
}

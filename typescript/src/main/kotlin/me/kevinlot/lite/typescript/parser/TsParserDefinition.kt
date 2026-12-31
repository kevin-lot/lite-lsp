package me.kevinlot.lite.typescript.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilderFactory
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IFileElementType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.typescript.TsFile
import me.kevinlot.lite.typescript.TsLanguage
import me.kevinlot.lite.typescript.lexer.TsLexer
import me.kevinlot.lite.typescript.lexer.TsTokens
import me.kevinlot.lite.typescript.psi.TsPsiFactoryImpl

class TsParserDefinition : LiteParserDefinition(
    comments = TsTokens.COMMENTS,
    element = TsPsiFactoryImpl::create,
    file = ::TsFile,
    fileNode = TsFileElementType,
    lexer = ::TsLexer,
    parser = { TsParser(jsx = true) },
    strings = TsTokens.STRINGS,
    whitespaces = TsTokens.WHITESPACES,
)

/** File root: JSX is enabled from the file name (everything but `.ts`/`.mts`/`.cts`). */
object TsFileElementType : IFileElementType(
    "LITE_TS_FILE",
    TsLanguage,
) {
    // null for an empty file: its tree has no node
    override fun doParseContents(
        chameleon: ASTNode,
        psi: PsiElement,
    ): ASTNode? {
        val jsx = TsFile.hasJsx(psi.containingFile?.name)
        val builder = PsiBuilderFactory
            .getInstance()
            .createBuilder(
                psi.project,
                chameleon,
                TsLexer(jsx),
                language,
                chameleon.chars,
            )
        return TsParser(jsx)
            .parse(this, builder)
            .firstChildNode
    }
}

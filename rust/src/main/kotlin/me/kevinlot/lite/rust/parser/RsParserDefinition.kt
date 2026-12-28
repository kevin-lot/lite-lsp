package me.kevinlot.lite.rust.parser

import com.intellij.psi.tree.IFileElementType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.rust.RsFile
import me.kevinlot.lite.rust.RsLanguage
import me.kevinlot.lite.rust.lexer.RsLexer
import me.kevinlot.lite.rust.lexer.RsTokens
import me.kevinlot.lite.rust.psi.RsPsi

class RsParserDefinition : LiteParserDefinition(
    comments = RsTokens.COMMENTS,
    element = RsPsi::create,
    file = ::RsFile,
    fileNode = FILE,
    lexer = ::RsLexer,
    parser = ::RsParser,
    strings = RsTokens.STRINGS,
) {
    private companion object {
        val FILE = IFileElementType(RsLanguage)
    }
}

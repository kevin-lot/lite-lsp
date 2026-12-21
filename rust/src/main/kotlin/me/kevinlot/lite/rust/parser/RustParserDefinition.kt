package me.kevinlot.lite.rust.parser

import com.intellij.lexer.FlexAdapter
import com.intellij.psi.tree.IFileElementType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.rust.RsFile
import me.kevinlot.lite.rust.RsLanguage
import me.kevinlot.lite.rust.lexer._RustLexer
import me.kevinlot.lite.rust.psi.RS_ALL_STRING_LITERALS
import me.kevinlot.lite.rust.psi.RS_COMMENTS
import me.kevinlot.lite.rust.psi.RsPsi
import me.kevinlot.lite.rust.psi.RsTokenType

class RsLexer : FlexAdapter(
    _RustLexer(),
)

class RustParserDefinition : LiteParserDefinition(
    comments = RS_COMMENTS,
    element = RsPsi::create,
    file = ::RsFile,
    fileNode = FILE,
    lexer = ::RsLexer,
    parser = ::RustParser,
    strings = RS_ALL_STRING_LITERALS,
) {
    companion object {
        @JvmField
        val FILE = IFileElementType(RsLanguage)

        @JvmField
        val BLOCK_COMMENT = RsTokenType("<BLOCK_COMMENT>")

        @JvmField
        val EOL_COMMENT = RsTokenType("<EOL_COMMENT>")

        @JvmField
        val INNER_BLOCK_DOC_COMMENT = RsTokenType("<INNER_BLOCK_DOC_COMMENT>")

        @JvmField
        val OUTER_BLOCK_DOC_COMMENT = RsTokenType("<OUTER_BLOCK_DOC_COMMENT>")

        @JvmField
        val INNER_EOL_DOC_COMMENT = RsTokenType("<INNER_EOL_DOC_COMMENT>")

        @JvmField
        val OUTER_EOL_DOC_COMMENT = RsTokenType("<OUTER_EOL_DOC_COMMENT>")
    }
}

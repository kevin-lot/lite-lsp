package me.kevinlot.lite.python.parser

import com.intellij.psi.tree.IFileElementType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.python.PyFile
import me.kevinlot.lite.python.PyLanguage
import me.kevinlot.lite.python.PyStubLanguage
import me.kevinlot.lite.python.lexer.PyLexer
import me.kevinlot.lite.python.lexer.PyTokens as T
import me.kevinlot.lite.python.psi.PyPsiFactoryImpl

open class PyParserDefinition(
    fileNode: IFileElementType = FILE,
) : LiteParserDefinition(
    comments = T.COMMENTS,
    element = PyPsiFactoryImpl::create,
    file = ::PyFile,
    fileNode = fileNode,
    lexer = ::PyLexer,
    parser = ::PyParser,
    strings = T.STRINGS,
    whitespaces = T.WHITESPACES,
) {
    private companion object {
        val FILE = IFileElementType("LITE_PYTHON_FILE", PyLanguage)
    }
}

/** The platform wants the root node of a stub in the language of the stub. */
class PyiParserDefinition : PyParserDefinition(
    STUB_FILE,
) {
    private companion object {
        val STUB_FILE = IFileElementType("LITE_PYTHON_STUB_FILE", PyStubLanguage)
    }
}

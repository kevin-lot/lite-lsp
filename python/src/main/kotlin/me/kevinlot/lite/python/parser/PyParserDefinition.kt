package me.kevinlot.lite.python.parser

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.Language
import com.intellij.psi.FileViewProvider
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.python.psi.PyPsiFactoryImpl
import me.kevinlot.lite.python.upstream.PyTokenTypes
import me.kevinlot.lite.python.upstream.PythonLanguage
import me.kevinlot.lite.python.upstream.lexer.PythonIndentingLexer
import me.kevinlot.lite.python.upstream.parsing.PyParser
import me.kevinlot.lite.python.upstream.pyi.PyiLanguageDialect

open class PyParserDefinition :
    LiteParserDefinition(
        comments = COMMENTS,
        element = PyPsiFactoryImpl::create,
        file = ::PyFile,
        fileNode = FILE,
        lexer = ::PythonIndentingLexer,
        parser = ::PyParser,
        strings = PyTokenTypes.STRING_NODES,
        // line breaks are whitespace for the builder: the indenting lexer emits STATEMENT_BREAK/INDENT/DEDENT itself
        whitespaces = PyTokenTypes.WHITESPACE_OR_LINEBREAK,
    ) {
    companion object {
        val FILE = IFileElementType("LITE_PYTHON_FILE", PythonLanguage.INSTANCE)
        val STUB_FILE = IFileElementType("LITE_PYTHON_STUB_FILE", PyiLanguageDialect.getInstance())
        val COMMENTS: TokenSet = TokenSet.create(PyTokenTypes.END_OF_LINE_COMMENT)
    }
}

/** A `.py` file, or a `.pyi` stub: its language is then the stub dialect, which the view provider requires. */
class PyFile(
    viewProvider: FileViewProvider,
) : PsiFileBase(
    viewProvider,
    languageOf(viewProvider),
) {
    private companion object {
        fun languageOf(viewProvider: FileViewProvider): Language {
            return viewProvider
                .baseLanguage
                .takeIf { it.isKindOf(PythonLanguage.INSTANCE) }
                ?: PythonLanguage.INSTANCE
        }
    }

    override fun getFileType() = viewProvider.fileType

    override fun toString() = "Python file"
}

/** `.pyi` stubs: the platform wants the root node of a file in the language of that file, here the stub dialect. */
class PyiParserDefinition : PyParserDefinition() {
    override fun getFileNodeType(): IFileElementType = STUB_FILE
}

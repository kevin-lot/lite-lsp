package me.kevinlot.lite.groovy

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.ASTNode
import com.intellij.lang.Language
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.groovy.upstream.lexer.GroovyLexer
import me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes
import me.kevinlot.lite.groovy.upstream.parser.GroovyParser
import me.kevinlot.lite.groovy.upstream.psi.GroovyTokenSets
import javax.swing.Icon
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes as G

class GroovyFile(
    viewProvider: FileViewProvider,
) : PsiFileBase(viewProvider, GroovyLanguage) {
    override fun getFileType() = GroovyFileType

    override fun toString(): String = "Groovy file"
}

/** The lexer and parser imported from intellij-community (`tools/import_groovy.py`); the PSI is [GroovyPsi]. */
class GroovyParserDefinition : ParserDefinition {
    companion object {
        val FILE = IFileElementType("LITE_GROOVY_FILE", GroovyLanguage)
        val COMMENTS: TokenSet = TokenSet.create(
            GroovyTokenTypes.mSL_COMMENT,
            GroovyTokenTypes.mML_COMMENT,
            GroovyTokenTypes.mSH_COMMENT,
            GroovyTokenTypes.mDOC_COMMENT,
        )
        val WHITESPACES: TokenSet = TokenSet.create(TokenType.WHITE_SPACE)
    }

    override fun createElement(node: ASTNode): PsiElement = GroovyPsi.create(node)

    override fun createFile(viewProvider: FileViewProvider): PsiFile = GroovyFile(viewProvider)

    override fun createLexer(project: Project?): Lexer = GroovyLexer()

    override fun createParser(project: Project?): PsiParser = GroovyParser()

    override fun getCommentTokens(): TokenSet = COMMENTS

    override fun getFileNodeType(): IFileElementType = FILE

    override fun getStringLiteralElements(): TokenSet = GroovyTokenSets.STRING_LITERALS

    override fun getWhitespaceTokens(): TokenSet = WHITESPACES
}

object GroovyFileType : LanguageFileType(GroovyLanguage) {
    private val ICON: Icon by lazy { IconLoader.getIcon("/icons/groovy.svg", GroovyFileType::class.java) }

    override fun getDefaultExtension(): String = "groovy"

    override fun getDescription(): String = "Groovy source, Gradle build script or Jenkins pipeline"

    override fun getDisplayName(): String = "Groovy (Lite)"

    override fun getIcon(): Icon = ICON

    override fun getName(): String = "Groovy (Lite)"
}

/** Groovy 2 to 5: scripts, classes, Gradle build scripts and Jenkins pipelines are one language. */
object GroovyLanguage : Language("LiteGroovy") {
    override fun getDisplayName(): String = "Groovy"

    private fun readResolve(): Any = GroovyLanguage
}

/** Token sets of the imported lexer, as Lite reads them. */
object GroovyTokens {
    val STRINGS: TokenSet = GroovyTokenSets.STRING_LITERALS
    val GSTRING_PARTS: TokenSet = TokenSet.create(
        G.GSTRING_BEGIN,
        G.GSTRING_CONTENT,
        G.GSTRING_END,
        G.SLASHY_BEGIN,
        G.SLASHY_CONTENT,
        G.SLASHY_END,
        G.DOLLAR_SLASHY_BEGIN,
        G.DOLLAR_SLASHY_CONTENT,
        G.DOLLAR_SLASHY_END,
    )
    val NUMBERS: TokenSet = TokenSet.create(G.NUM_INT, G.NUM_LONG, G.NUM_BIG_INT, G.NUM_BIG_DECIMAL, G.NUM_FLOAT, G.NUM_DOUBLE)

    /** The name of a declaration: an identifier, a contextual keyword (`def var`, `def record`) or a string (`def "spock style name"()`). */
    val NAMES: TokenSet = TokenSet.orSet(TokenSet.create(G.IDENTIFIER), GroovyTokenSets.CONTEXTUAL_KEYWORDS, STRINGS)

    /** The name after `.`: also a keyword (`a.class`) or a string (`map.'b'`). */
    val MEMBER_NAMES: TokenSet = TokenSet.orSet(NAMES, GroovyTokenSets.KEYWORDS)
    val KEYWORDS: TokenSet = GroovyTokenSets.KEYWORDS
    val OPERATORS: TokenSet = TokenSet.orSet(
        GroovyTokenSets.ASSIGNMENTS,
        TokenSet.create(
            G.T_LAND,
            G.T_ARROW,
            G.T_BAND,
            G.T_BNOT,
            G.T_BOR,
            G.T_DEC,
            G.T_DIV,
            G.T_ELVIS,
            G.T_EQ,
            G.T_GE,
            G.T_GT,
            G.T_ID,
            G.T_INC,
            G.T_LE,
            G.T_LT,
            G.T_MINUS,
            G.T_REM,
            G.T_STAR,
            G.T_NEQ,
            G.T_NOT,
            G.T_NID,
            G.T_LOR,
            G.T_PLUS,
            G.T_POW,
            G.T_Q,
            G.T_RANGE,
            G.T_RANGE_RIGHT_OPEN,
            G.T_RANGE_LEFT_OPEN,
            G.T_RANGE_BOTH_OPEN,
            G.T_REGEX_FIND,
            G.T_REGEX_MATCH,
            G.T_COMPARE,
            G.T_XOR,
            G.T_NOT_IN,
            G.T_NOT_INSTANCEOF,
            G.T_IMPL,
        ),
    )
}

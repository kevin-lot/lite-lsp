package me.kevinlot.lite.formats

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.icons.AllIcons
import com.intellij.lang.ASTNode
import com.intellij.lang.Language
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.project.Project
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import java.util.regex.Matcher
import javax.swing.Icon
import me.kevinlot.lite.core.LiteLexer

/**
 * [icon]: the platform icon of the kind of file, else a text file: a file type with no icon shifts its name in the
 * tree.
 */
open class FmtFileType(
    language: FmtLanguage,
    private val icon: Icon = AllIcons.FileTypes.Text,
) : LanguageFileType(
    language,
) {
    val format: Format = language.format

    override fun getDefaultExtension(): String {
        return format.extension
    }

    override fun getDescription(): String {
        return "${format.displayName} file"
    }

    override fun getDisplayName(): String {
        return format.displayName
    }

    override fun getIcon(): Icon {
        return icon
    }

    override fun getName(): String {
        return "${format.displayName} (Lite)"
    }
}

open class FmtLanguage(
    val format: Format,
) : Language(
    "Lite${format.id}",
) {
    override fun getDisplayName(): String {
        return format.displayName
    }
}

/** Whitespace, then the first [Format.rules] that matches; else a word, else one character. */
open class FmtLexer(
    protected val format: Format,
) : LiteLexer() {
    private var lineFrom = 0 // the start of the line that holds [lineRead]
    private var lineRead = 0 // [lineStart] has read the text up to here
    private var rules: List<BoundRule> = emptyList()

    override fun next(): IElementType {
        whitespace()?.let { return it }
        val c = buf[pos]
        val indentOnly = onlyIndentBefore()
        match(rules, indentOnly)?.let { return format.token(it) }
        if (c.isLetterOrDigit() || c == '_') {
            skipWhile { it.isLetterOrDigit() || it == '_' || it == '-' }
            return format.token(Cat.WORD)
        }
        pos++
        return format.token(
            when (c) {
                '(' -> Cat.LPAREN
                ')' -> Cat.RPAREN
                '=',
                ':',
                '+',
                '-',
                '*',
                '/',
                '<',
                '>',
                '!',
                '&',
                '|',
                '%',
                '?',
                '^',
                '~' -> Cat.OPERATOR
                '[' -> Cat.LBRACKET
                ']' -> Cat.RBRACKET
                '{' -> Cat.LBRACE
                '}' -> Cat.RBRACE
                else -> Cat.PUNCT
            },
        )
    }

    override fun reset(initialState: Int) {
        lineRead = pos
        lineFrom = buf.lastIndexOf('\n', pos - 1) + 1
        rules = format
            .rules
            .map { BoundRule(it, buf) }
    }

    /**
     * The start of the line of [pos]. The lexer only moves forward, so all the calls together read the text once: a
     * search back for each token was quadratic on a long line.
     */
    protected fun lineStart(): Int {
        if (pos < lineRead) {
            lineRead = pos
            lineFrom = buf.lastIndexOf('\n', pos - 1) + 1
        }
        while (lineRead < pos) {
            if (buf[lineRead] == '\n') lineFrom = lineRead + 1
            lineRead++
        }
        return lineFrom
    }

    /** The category of the first of [rules] that matches before [limit], and the position then moves past the match. */
    protected fun match(
        rules: List<BoundRule>,
        lineStart: Boolean = true,
        limit: Int = end,
    ): Cat? {
        for (index in rules.indices) {
            val bound = rules[index]
            if (bound.rule.lineStart && !lineStart) continue
            val m = bound
                .matcher
                .region(pos, limit)
            if (m.lookingAt() && m.end() > pos) {
                pos = m.end()
                return bound.rule.cat
            }
        }
        return null
    }

    protected fun onlyIndentBefore(): Boolean {
        var i = pos - 1
        while (i >= 0 && buf[i] != '\n') {
            if (buf[i] != ' ' && buf[i] != '\t') return false
            i--
        }
        return true
    }

    protected fun token(c: Cat): IElementType {
        return format.token(c)
    }

    /** A whitespace token that moves past all the blanks at the current position, or null when there is none. */
    protected fun whitespace(): IElementType? {
        return TokenType.WHITE_SPACE.takeIf { skipWhile(Char::isWhitespace) }
    }

    /**
     * A rule and the matcher every token of a buffer reuses: one matcher per attempt is the lexer's main allocation.
     */
    protected class BoundRule(
        val rule: Rule,
        buffer: CharSequence,
    ) {
        val matcher: Matcher = rule
            .pattern
            .matcher(buffer)
            .useTransparentBounds(true)
            .useAnchoringBounds(false)
    }
}

class FmtElementType(
    name: String,
    language: Language,
) : IElementType(
    name,
    language,
)

class FmtFile(
    viewProvider: FileViewProvider,
    val format: Format,
) : PsiFileBase(
    viewProvider,
    format.language,
) {
    override fun getFileType(): FileType {
        return viewProvider.fileType
    }

    override fun toString(): String {
        return "${format.displayName} file"
    }
}

/** Name-holding tokens get a node: it carries the references and declarations the [Linker] found there. */
class FmtParser(
    private val format: Format,
) : PsiParser {
    override fun parse(
        root: IElementType,
        builder: PsiBuilder,
    ): ASTNode {
        val m = builder.mark()
        val wrap = format.linker != null
        while (!builder.eof()) {
            val isName = wrap && builder.tokenType in format.nameTokens
            val word = builder
                .takeIf { isName }
                ?.mark()
            builder.advanceLexer()
            word?.done(format.wordType)
        }
        m.done(root)
        return builder.treeBuilt
    }
}

class FmtParserDefinition(
    private val format: Format,
) : ParserDefinition {
    override fun createElement(node: ASTNode): PsiElement {
        return FmtWord(node)
    }

    override fun createFile(viewProvider: FileViewProvider): PsiFile {
        return FmtFile(viewProvider, format)
    }

    override fun createLexer(project: Project?): Lexer {
        return format.lexer()
    }

    override fun createParser(project: Project?): PsiParser {
        return FmtParser(format)
    }

    override fun getCommentTokens(): TokenSet {
        return TokenSet.create(format.token(Cat.COMMENT))
    }

    override fun getFileNodeType(): IFileElementType {
        return format.fileElementType
    }

    /** None: names live in strings (`variable "region"`), and literal tokens are not offered for rename. */
    override fun getStringLiteralElements(): TokenSet {
        return TokenSet.EMPTY
    }
}

class FmtToken(
    val cat: Cat,
    language: Language,
) : IElementType(
    cat.name,
    language,
)

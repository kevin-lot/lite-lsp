package me.kevinlot.lite.core

import com.intellij.lang.BracePair
import com.intellij.lang.Commenter
import com.intellij.lang.PairedBraceMatcher
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.cacheBuilder.DefaultWordsScanner
import com.intellij.lang.cacheBuilder.WordsScanner
import com.intellij.lang.findUsages.FindUsagesProvider
import com.intellij.lang.refactoring.NamesValidator
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

/** Find usages / rename candidates come from the identifier word index built with the language lexer. */
abstract class LiteFindUsagesProvider(
    private val lexer: () -> Lexer,
    private val identifiers: TokenSet,
    private val comments: TokenSet,
    private val literals: TokenSet,
) : FindUsagesProvider {
    abstract fun isDeclaration(element: PsiElement): Boolean

    /** Kind shown in usage views ("function", "class"…). */
    abstract fun kindOf(element: PsiElement): String

    override fun canFindUsagesFor(element: PsiElement): Boolean {
        return isDeclaration(element)
    }

    override fun getDescriptiveName(element: PsiElement): String {
        return (element as? PsiNamedElement)
            ?.name
            .orEmpty()
    }

    override fun getHelpId(element: PsiElement): String? {
        return null
    }

    override fun getNodeText(
        element: PsiElement,
        useFullName: Boolean,
    ): String {
        return getDescriptiveName(element)
    }

    override fun getType(element: PsiElement): String {
        return kindOf(element)
    }

    override fun getWordsScanner(): WordsScanner {
        val wordLexer = lexer()
        return DefaultWordsScanner(
            wordLexer,
            identifiers,
            comments,
            literals,
        )
    }
}

open class LiteBraceMatcher(
    private vararg val pairs: BracePair,
) : PairedBraceMatcher {
    override fun getCodeConstructStart(
        file: PsiFile?,
        openingBraceOffset: Int,
    ): Int {
        return openingBraceOffset
    }

    override fun getPairs(): Array<out BracePair> {
        return pairs
    }

    override fun isPairedBracesAllowedBeforeType(
        lbraceType: IElementType,
        contextType: IElementType?,
    ): Boolean {
        return true
    }
}

/** The comment of a line starts with [line]; a block comment has the form [block]. Null when the language has none. */
open class LiteCommenter(
    private val line: String?,
    private val block: BlockComment?,
) : Commenter {
    override fun getBlockCommentPrefix(): String? {
        return block?.prefix
    }

    override fun getBlockCommentSuffix(): String? {
        return block?.suffix
    }

    override fun getCommentedBlockCommentPrefix(): String? {
        return null
    }

    override fun getCommentedBlockCommentSuffix(): String? {
        return null
    }

    override fun getLineCommentPrefix(): String? {
        return line
    }
}

/** `//` and `/* */` comments (shared by C-like languages). */
open class LiteCStyleCommenter : LiteCommenter(
    "//",
    BlockComment("/*", "*/"),
)

/** Identifier = letter or `_` then letters/digits/`_`, not a keyword, or a name that [isEscapedName] accepts. */
open class LiteNamesValidator(
    private val keywords: Set<String>,
) : NamesValidator {
    override fun isIdentifier(
        name: String,
        project: Project?,
    ): Boolean {
        return isEscapedName(name) || (isPlainName(name) && name !in keywords)
    }

    override fun isKeyword(
        name: String,
        project: Project?,
    ): Boolean {
        return name in keywords
    }

    /** Whether [name] is valid with the escape of the language: `r#type`, or a name in backticks. */
    protected open fun isEscapedName(name: String): Boolean {
        return false
    }

    protected fun isPlainName(name: String): Boolean {
        return name.isNotEmpty()
            && name != "_"
            && (name[0].isLetter() || name[0] == '_')
            && name.all { it.isLetterOrDigit() || it == '_' }
    }
}

/** Adds an information-level coloring annotation (no inspection, no message). */
fun AnnotationHolder.color(
    element: PsiElement?,
    key: TextAttributesKey,
) {
    element ?: return
    newSilentAnnotation(HighlightSeverity.INFORMATION)
        .range(element)
        .textAttributes(key)
        .create()
}

/** The same, on [range] of the element being annotated (a part of a token: `$NAME` inside a heredoc line). */
fun AnnotationHolder.color(
    range: TextRange,
    key: TextAttributesKey,
) {
    newSilentAnnotation(HighlightSeverity.INFORMATION)
        .range(range)
        .textAttributes(key)
        .create()
}

/**
 * Use scope of a declaration that is only visible inside [container] (locals, parameters, private members): Find Usages
 * and rename then search that element only, intersected with the scope the user picked.
 */
fun localUseScope(container: PsiElement?): SearchScope? {
    return container?.let { LocalSearchScope(it) }
}

/** [scope] without the files of other types than [type]. A local scope names its elements, so it stays as it is. */
fun restrictedScope(
    scope: SearchScope,
    type: FileType,
): SearchScope {
    if (scope !is GlobalSearchScope) return scope
    return GlobalSearchScope.getScopeRestrictedByFileTypes(scope, type)
}

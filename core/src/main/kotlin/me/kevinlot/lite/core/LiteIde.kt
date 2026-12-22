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

/**
 * Use scope of a declaration that is only visible inside [container] (locals, parameters, private members): Find Usages and rename then
 * search that element only, intersected with the scope the user picked.
 */
fun localUseScope(container: PsiElement?): SearchScope? = container?.let { LocalSearchScope(it) }

/** [scope] without the files of other types than [type]. A local scope names its elements, so it stays as it is. */
fun restrictedScope(
    scope: SearchScope,
    type: FileType,
): SearchScope {
    if (scope !is GlobalSearchScope) return scope
    return GlobalSearchScope.getScopeRestrictedByFileTypes(scope, type)
}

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

    override fun canFindUsagesFor(element: PsiElement): Boolean = isDeclaration(element)

    override fun getDescriptiveName(element: PsiElement): String = (element as? PsiNamedElement)?.name.orEmpty()

    override fun getHelpId(element: PsiElement): String? = null

    override fun getNodeText(
        element: PsiElement,
        useFullName: Boolean,
    ): String = getDescriptiveName(element)

    override fun getType(element: PsiElement): String = kindOf(element)

    override fun getWordsScanner(): WordsScanner {
        val wordLexer = lexer()
        return DefaultWordsScanner(wordLexer, identifiers, comments, literals)
    }
}

/** Brace matching from (open, close, structural) triples. */
open class LiteBraceMatcher(
    vararg pairs: Triple<IElementType, IElementType, Boolean>,
) : PairedBraceMatcher {
    private val pairs = pairs
        .map { (l, r, structural) -> BracePair(l, r, structural) }
        .toTypedArray()

    override fun getCodeConstructStart(
        file: PsiFile?,
        openingBraceOffset: Int,
    ) = openingBraceOffset

    override fun getPairs(): Array<BracePair> = pairs

    override fun isPairedBracesAllowedBeforeType(
        lbraceType: IElementType,
        contextType: IElementType?,
    ) = true
}

/** The comment of a line starts with [line]; a block comment sits between the two texts of [block]. Null when the language has none. */
open class LiteCommenter(
    private val line: String?,
    private val block: Pair<String, String>?,
) : Commenter {
    override fun getBlockCommentPrefix() = block?.first

    override fun getBlockCommentSuffix() = block?.second

    override fun getCommentedBlockCommentPrefix(): String? = null

    override fun getCommentedBlockCommentSuffix(): String? = null

    override fun getLineCommentPrefix() = line
}

/** `//` and `/* */` comments (shared by C-like languages). */
open class LiteCStyleCommenter : LiteCommenter(
    "//",
    "/*" to "*/",
)

/** Identifier = letter or `_` then letters/digits/`_`, not a keyword (unless escaped by the language). */
open class LiteNamesValidator(
    private val keywords: Set<String>,
) : NamesValidator {
    override fun isIdentifier(
        name: String,
        project: Project?,
    ): Boolean {
        val n = unescape(name)
        return n.isNotEmpty()
            && n != "_"
            && (n[0].isLetter() || n[0] == '_')
            && n.all { it.isLetterOrDigit() || it == '_' }
            && (isEscaped(name) || n !in keywords)
    }

    override fun isKeyword(
        name: String,
        project: Project?,
    ): Boolean = name in keywords

    protected open fun isEscaped(name: String): Boolean = false

    protected open fun unescape(name: String): String = name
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
) = newSilentAnnotation(HighlightSeverity.INFORMATION).range(range).textAttributes(key).create()

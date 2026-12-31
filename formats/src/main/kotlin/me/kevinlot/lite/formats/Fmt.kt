/*
 * Configuration and data formats: each [Format] has lexing rules (regexes, in order), and a [Linker] when names link.
 * Coloring, Ctrl+Click, rename and Find Usages are generic.
 */

package me.kevinlot.lite.formats

import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.lang.Language
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FileTypeIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import me.kevinlot.lite.core.BlockComment
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.TextSpan

abstract class Format(
    val id: FormatId,
    val displayName: String,
    val extension: String,
) {
    open val lineComment: String? = null
    open val blockComment: BlockComment? = null
    open val linker: Linker? = null

    /** Token kinds that may hold names (wrapped in PSI elements carrying references). */
    open val nameCategories: Set<Cat> = setOf(
        Cat.KEY,
        Cat.VARIABLE,
        Cat.TYPE,
        Cat.DECL,
        Cat.STRING,
        Cat.WORD,
        Cat.SECTION,
        Cat.FUNCTION,
        Cat.CONSTANT,
    )

    /** The shell scripts the format holds, as one [Cat.TEXT] token each (see Scripts.kt). */
    open val scripts: ScriptRules? = null

    /** The platform keys languages by class: each format has its own (see Registrations.kt). */
    val language: Language by lazy { fileType.language }

    val fileType: FmtFileType by lazy { FMT_FILE_TYPES.getValue(id) }

    val tokens: Map<Cat, IElementType> by lazy { Cat.entries.associateWith { FmtToken(it, language) } }

    /** The tokens of [nameCategories]. */
    val nameTokens: TokenSet by lazy {
        val types = nameCategories
            .map(::token)
            .toTypedArray()
        TokenSet.create(*types)
    }

    val fileElementType: IFileElementType by lazy { IFileElementType(
        "LITE_${id.value.uppercase()}_FILE",
        language,
    ) }
    val wordType: IElementType by lazy { FmtElementType("NAME", language) }

    abstract val rules: List<Rule>

    /** A per-file lexer setup (e.g. the CSV delimiter guessed from the first line). */
    open fun lexer(): FmtLexer {
        return FmtLexer(this)
    }

    fun token(c: Cat): IElementType {
        return tokens.getValue(c)
    }
}

/** Finds names in a file's text; files sharing names (includes, a Terraform folder) are its [scope]. */
abstract class Linker {
    abstract fun links(
        text: CharSequence,
        fileName: String,
    ): Links

    /** Own resolution of [ref] (e.g. a JSON pointer), or null for the generic one: declarations by key in [scope]. */
    open fun resolve(
        file: PsiFile,
        ref: Ref,
    ): List<PsiElement>? {
        return null
    }

    /** Relative to the file's folder by default. */
    open fun resolvePath(
        file: PsiFile,
        path: LinkPath,
    ): PsiFileSystemItem? {
        val dir = file.originalFile.virtualFile?.parent ?: return null
        val found = if (path.value.startsWith("/")) {
            dir
                .fileSystem
                .findFileByPath(path.value)
        } else {
            dir.findFileByRelativePath(path.value)
        }
        val vf = found ?: return null
        return PsiManager
            .getInstance(file.project)
            .findItem(vf)
    }

    open fun scope(file: PsiFile): List<PsiFile> {
        return listOf(file) + included(file)
    }

    /** How the path [old] gives the name of its file, renamed to [newName]. */
    open fun writtenName(
        old: LinkPath,
        newName: String,
    ): String {
        return newName
    }

    /** The files that the paths of [file] name. */
    protected fun included(file: PsiFile): List<PsiFile> {
        return Fmt
            .links(file)
            .paths
            .mapNotNull { resolvePath(file, it.path) as? PsiFile }
    }
}

/** What a token is, for coloring (and whether it may hold a name). */
enum class Cat(
    val key: TextAttributesKey?,
) {
    COMMENT(C.LINE_COMMENT),
    STRING(C.STRING),
    NUMBER(C.NUMBER),
    KEYWORD(C.KEYWORD),
    CONSTANT(C.CONSTANT),
    KEY(C.INSTANCE_FIELD),
    SECTION(C.CLASS_NAME),
    VARIABLE(C.LOCAL_VARIABLE),
    TYPE(C.CLASS_REFERENCE),
    FUNCTION(C.FUNCTION_CALL),
    DECL(C.FUNCTION_DECLARATION),
    TAG(C.MARKUP_TAG),
    ATTRIBUTE(C.MARKUP_ATTRIBUTE),
    META(C.METADATA),
    OPERATOR(C.OPERATION_SIGN),
    WORD(null),
    PUNCT(null),
    TEXT(null),
    LBRACE(C.BRACES),
    RBRACE(C.BRACES),
    LBRACKET(C.BRACKETS),
    RBRACKET(C.BRACKETS),
    LPAREN(C.PARENTHESES),
    RPAREN(C.PARENTHESES),
    COL0(C.KEYWORD),
    COL1(C.STRING),
    COL2(C.NUMBER),
    COL3(C.INSTANCE_FIELD),
    COL4(C.FUNCTION_CALL),
    COL5(C.METADATA),
    LOG_DEBUG(ConsoleViewContentType.LOG_DEBUG_OUTPUT_KEY),
    LOG_ERROR(ConsoleViewContentType.LOG_ERROR_OUTPUT_KEY),
    LOG_INFO(ConsoleViewContentType.LOG_INFO_OUTPUT_KEY),
    LOG_LINE(null),
    LOG_WARNING(ConsoleViewContentType.LOG_WARNING_OUTPUT_KEY),
}

data class Decl(
    val range: TextRange,
    val key: LinkKey,
)

data class PathLink(
    val range: TextRange,
    val path: LinkPath,
    /** The extension that this path can leave out; null when the path is the exact name of the file. */
    val omittedExtension: String? = null,
)

/** A use of a name: [keys] tried in order; [nameRange] is what a rename replaces (default: all of [range]). */
data class Ref(
    val range: TextRange,
    val keys: List<LinkKey>,
    val nameRange: TextRange = range,
)

class Links(
    val decls: List<Decl> = emptyList(),
    val refs: List<Ref> = emptyList(),
    val paths: List<PathLink> = emptyList(),
) {
    private val declsByKey by lazy { decls.groupBy { it.key } }
    private val declsByOffset by lazy { ByOffset(decls) { it.range } }
    private val pathsByOffset by lazy { ByOffset(paths) { it.range } }
    private val refsByOffset by lazy { ByOffset(refs) { it.range } }

    fun declared(key: LinkKey): List<Decl> {
        return declsByKey[key].orEmpty()
    }

    fun declsIn(range: TextRange): List<Decl> {
        return declsByOffset.within(range)
    }

    fun pathsIn(range: TextRange): List<PathLink> {
        return pathsByOffset.within(range)
    }

    fun refsIn(range: TextRange): List<Ref> {
        return refsByOffset.within(range)
    }
}

/** A lexing rule: [regex] tried at the current position (only after indentation when [lineStart]). */
class Rule(
    regex: String,
    val cat: Cat,
    val lineStart: Boolean = false,
    flags: Int = 0,
) {
    val pattern: Pattern = Pattern.compile(regex, flags)
}

object Fmt {
    private const val MAX_PROJECT_FILES = 500

    private val LINKS = Key.create<CachedValue<Links>>("lite.fmt.links")
    private val LINKS_AS = ConcurrentHashMap<Format, Key<CachedValue<Links>>>()
    private val NO_LINKS = Links()
    private val PROJECT_FILES = ConcurrentHashMap<Format, Key<CachedValue<List<VirtualFile>>>>()
    private val SCOPE = Key.create<CachedValue<List<PsiFile>>>("lite.fmt.scope")

    /** The declarations of [key] in [files], each read with [format]'s linker. */
    fun declarations(
        files: List<PsiFile>,
        format: Format,
        key: LinkKey,
    ): List<PsiElement> {
        return files
            .flatMap { f -> linksAs(f, format).declared(key).mapNotNull(f::elementOf) }
            .distinct()
    }

    fun links(file: PsiFile?): Links {
        val f = file as? FmtFile ?: return NO_LINKS
        val linker = f.format.linker ?: return NO_LINKS
        return cachedLinks(f, linker, LINKS)
    }

    /**
     * The project's files of [format], sorted by path and capped. Cached: a resolve must not list the project again.
     */
    fun projectFiles(
        project: Project,
        format: Format,
    ): List<VirtualFile> {
        val key = PROJECT_FILES.computeIfAbsent(
            format,
        ) { Key.create("lite.fmt.files.${it.id}") }
        return CachedValuesManager
            .getManager(project)
            .getCachedValue(
                project,
                key,
                {
                    val scope = GlobalSearchScope.projectScope(project)
                    val files = FileTypeIndex.getFiles(format.fileType, scope)
                    val capped = files
                        .sortedBy { it.path }
                        .take(MAX_PROJECT_FILES)
                    CachedValueProvider.Result.create(
                        capped,
                        PsiModificationTracker.MODIFICATION_COUNT,
                        VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
                    )
                },
                false,
            )
    }

    /** Declarations with the first key that has any, in the reference's file and its scope. */
    fun resolve(
        place: FmtWord,
        ref: Ref,
    ): List<PsiElement> {
        val file = place.containingFile as? FmtFile ?: return emptyList()
        file
            .format
            .linker
            ?.resolve(file, ref)
            ?.let { return it }
        val scope = scope(file)
        for (key in ref.keys) {
            val found = declarations(scope, file.format, key)
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    /**
     * The [Linker.scope] of [file], without duplicates. Cached: every resolve asks for it, and it may list the project.
     */
    fun scope(file: PsiFile): List<PsiFile> {
        val f = file as? FmtFile ?: return emptyList()
        val linker = f.format.linker ?: return emptyList()
        return CachedValuesManager.getCachedValue(
            f,
            SCOPE,
        ) {
            CachedValueProvider.Result.create(
                linker.scope(f).distinct(),
                PsiModificationTracker.MODIFICATION_COUNT,
                VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
            )
        }
    }

    private fun cachedLinks(
        file: PsiFile,
        linker: Linker,
        key: Key<CachedValue<Links>>,
    ): Links {
        return CachedValuesManager.getCachedValue(
            file,
            key,
        ) {
            val links = linker.links(file.text, file.name)
            CachedValueProvider.Result.create(
                links,
                PsiModificationTracker.MODIFICATION_COUNT,
            )
        }
    }

    /** A file of the scope read with [format]'s linker (an included `defaults.conf` is HOCON, whatever its type). */
    private fun linksAs(
        f: PsiFile,
        format: Format,
    ): Links {
        if ((f as? FmtFile)?.format == format) return links(f)
        val linker = format.linker ?: return NO_LINKS
        val key = LINKS_AS.computeIfAbsent(
            format,
        ) { Key.create("lite.fmt.links.${it.id}") }
        return cachedLinks(f, linker, key)
    }
}

/** Offsets covered by [ranges], which must not overlap (the matches of one regex never do). */
internal class Offsets(
    ranges: Sequence<IntRange>,
) {
    private val ends = ranges.associateTo(TreeMap()) { it.first to it.last }

    operator fun contains(offset: Int): Boolean {
        return ends.floorEntry(offset)?.let { offset <= it.value } == true
    }
}

// Strings are matched run by run (`[^"\\]*+`), never character by character inside a repeated alternation:
// java.util.regex recurses once per iteration of `(?:a|b)*`, and a 6000-character string then overflows the stack.
internal object R {
    const val BLOCK = """/\*[\s\S]*?(?:\*/|\z)"""
    const val DQ = """"[^"\\\n]*+(?:\\.[^"\\\n]*+)*+"?"""

    const val HASH = """#[^\n]*"""
    const val NUMBER = (
        """(?<![\w.])[-+]?(?:0[xX][0-9a-fA-F_]+|0[oO][0-7_]+|0[bB][01_]+|"""
        + """(?:\d[\d_]*)?\.?\d[\d_]*(?:[eE][-+]?\d+)?)(?![\w])"""
    )
    const val SLASH = """//[^\n]*"""
    const val SQ = """'[^'\\\n]*+(?:\\.[^'\\\n]*+)*+'?"""
}

/** Items by the start of their range: a token finds its own without scanning the whole file's. */
private class ByOffset<T>(
    items: List<T>,
    private val range: (T) -> TextRange,
) {
    private val byStart = items
        .withIndex()
        .groupByTo(
            TreeMap(),
        ) { range(it.value).startOffset }

    /** The items inside [outer], in the order of the list they come from. */
    fun within(outer: TextRange): List<T> {
        return byStart
            .subMap(
                outer.startOffset,
                true,
                outer.endOffset,
                true,
            )
            .values
            .flatten()
            .filter {
                val itemRange = range(it.value)
                outer.contains(itemRange)
            }
            .sortedBy { it.index }
            .map { it.value }
    }
}

/** A group its pattern always fills when it matches. */
internal fun MatchResult.group(index: Int): MatchGroup {
    return groups[index] ?: error("the pattern does not fill the group $index")
}

/** The name token that holds [decl], else the leaf where it starts. */
internal fun PsiFile.elementOf(decl: Decl): PsiElement? {
    val leaf = findElementAt(decl.range.startOffset)
    return PsiTreeUtil.getParentOfType(leaf, FmtWord::class.java, false) ?: leaf
}

/** The folder or the file [vf] is. */
internal fun PsiManager.findItem(vf: VirtualFile): PsiFileSystemItem? {
    return if (vf.isDirectory) findDirectory(vf) else findFile(vf)
}

/** Helpers for linkers: matches of a regex group as ranges. */
fun Regex.ranges(
    text: CharSequence,
    group: Int = 1,
): Sequence<TextSpan> {
    return findAll(text).mapNotNull { m -> m.groups[group]?.let { g -> TextSpan(range(0, g.range), g.value) } }
}

internal fun range(
    base: Int,
    r: IntRange,
): TextRange {
    return TextRange(base + r.first, base + r.last + 1)
}

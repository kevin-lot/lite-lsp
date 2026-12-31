package me.kevinlot.lite.markdown

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.lang.Language
import com.intellij.lang.injection.MultiHostInjector
import com.intellij.lang.injection.MultiHostRegistrar
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.fileTypes.UnknownFileType
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.LiteralTextEscaper
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.FakePsiElement
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.UsageSearchContext
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.EmbeddedCode
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.LiteText
import me.kevinlot.lite.core.LiteWordSearcher
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.incorrectOperation
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.core.renamePath
import me.kevinlot.lite.markdown.MdElementTypes as E
import me.kevinlot.lite.markdown.MdTokens as T

open class MdElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
)

/** An element made of one token (a destination, a code span, an HTML tag), with [range] of its text replaced. */
private fun MdElement.rewritten(
    range: TextRange,
    replacement: String,
): PsiElement {
    firstChild.renameLeaf(replacement, range)
    return this
}

open class MdFileReference(
    element: MdElement,
    range: TextRange,
    protected val path: LinkPath,
) : PsiPolyVariantReferenceBase<MdElement>(
    element,
    range,
    true,
) {
    /**
     * A renamed file keeps its links: the last path segment changes, and stays without `.md` when it had no extension.
     */
    override fun handleElementRename(newElementName: String): PsiElement {
        val old = LinkPath(rangeInElement.substring(element.text))
        val name = if ('.' in old.name) newElementName else newElementName.removeSuffix(".md")
        element
            .firstChild
            .renamePath(written(name), rangeInElement)
        return element
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val file = target()
        return PsiElementResolveResult.createResults(listOfNotNull(file))
    }

    protected open fun target(): PsiFileSystemItem? {
        return Md.target(element, path)
    }

    /** How the path writes [fileName]: `#` starts an anchor, and a destination without `<…>` ends at a space. */
    protected open fun written(fileName: String): String {
        val encoded = fileName
            .replace("%", "%25")
            .replace("#", "%23")
        val isBracketed = element
            .text
            .getOrNull(rangeInElement.startOffset - 1) == '<'
        if (isBracketed) return encoded
        return encoded
            .replace(" ", "%20")
            .replace("(", "%28")
            .replace(")", "%29")
    }
}

class MdAnchorReference(
    element: MdElement,
    range: TextRange,
    private val path: LinkPath,
    private val anchor: String,
) : PsiPolyVariantReferenceBase<MdElement>(
    element,
    range,
    true,
) {
    /** Renaming the header `Getting started` → `Setup` turns `#getting-started` into `#setup`. */
    override fun handleElementRename(newElementName: String): PsiElement {
        val slug = Md.slug(newElementName)
        return element.rewritten(rangeInElement, slug.value)
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val file = if (path.value.isEmpty()) element.containingFile else Md.target(element, path) as? MdFile
        val wanted = HeaderAnchor(Md.decode(anchor).lowercase())
        val anchors = file
            ?.let { Md.anchors(it) }
            .orEmpty()
        val headers = anchors
            .filterValues { it == wanted }
            .keys
        return PsiElementResolveResult.createResults(headers)
    }
}

/** Anchors are slugs (`#getting-started`), not the header text: searched as such in Markdown files. */
class MdAnchorSearcher : LiteWordSearcher(
    caseSensitive = false,
    context = UsageSearchContext.ANY,
    fileType = MdFileType,
) {
    override fun words(target: PsiElement): List<String> {
        val slug = (target as? MdHeader)
            ?.anchor
            ?.value
            .orEmpty()
        return listOfNotNull(slug.split('-', '_').filter { it.isNotEmpty() }.maxByOrNull { it.length })
    }
}

/** A fenced block: its code is colored (and navigable) as the language of its info string. */
class MdCodeBlock(
    node: ASTNode,
) : MdElement(
    node,
), PsiLanguageInjectionHost {
    private companion object {
        val CODE = TokenSet.create(T.CODE_TEXT)
        val INFO_END = Regex("[\\s{,]")
    }

    /** The code alone: in a block quote, every line of the block starts with a `>` that is not code. */
    val codeRanges: List<TextRange>
        get() {
            return node
                .getChildren(CODE)
                .map { TextRange.from(it.startOffsetInParent, it.textLength) }
                .fold(
                    mutableListOf(),
                ) { ranges, range ->
                    val last = ranges.lastOrNull()
                    when (last?.endOffset) {
                        range.startOffset -> ranges[ranges.lastIndex] = last.union(range)
                        else -> ranges += range
                    }
                    ranges
                }
        }

    val info: String
        get() {
            return node
                .findChildByType(T.FENCE_INFO)
                ?.text
                ?.trim()
                ?.split(INFO_END)
                ?.firstOrNull()
                .orEmpty()
        }

    override fun createLiteralTextEscaper(): LiteralTextEscaper<out PsiLanguageInjectionHost> {
        return LiteralTextEscaper.createSimple(this)
    }

    override fun isValidHost(): Boolean {
        return true
    }

    override fun updateText(text: String): PsiLanguageInjectionHost {
        val block = MdFactory(project).codeBlock(text)
        return replace(block) as PsiLanguageInjectionHost
    }
}

/** ```` ```rust ```` blocks are Lite Rust, ```` ```bash ```` Lite Shell…: languages found by id, no compile dependency. */
class MdCodeInjector : MultiHostInjector {
    companion object {
        private val LANGUAGES = mapOf(
            "rust" to "LiteRust",
            "rs" to "LiteRust",
            "kotlin" to "LiteKotlin",
            "kt" to "LiteKotlin",
            "kts" to "LiteKotlin",
            "python" to "LitePython",
            "py" to "LitePython",
            "python3" to "LitePython",
            "typescript" to "LiteTypeScript",
            "ts" to "LiteTypeScript",
            "tsx" to "LiteTypeScript",
            "javascript" to "LiteTypeScript",
            "js" to "LiteTypeScript",
            "jsx" to "LiteTypeScript",
            "mjs" to "LiteTypeScript",
            "qml" to "LiteQml",
            "bash" to "LiteShell",
            "sh" to "LiteShell",
            "shell" to "LiteShell",
            "zsh" to "LiteShell",
            "json" to "JSON",
            "jsonc" to "JSON",
            "xml" to "XML",
            "html" to "HTML",
            "markdown" to "LiteMarkdown",
            "md" to "LiteMarkdown",
            "lua" to "LiteLua",
            "luajit" to "LiteLua",
            "proto" to "LiteProto",
            "protobuf" to "LiteProto",
        )

        /** The language of a fence's info string: known names, else a file extension or name (`toml`, `Dockerfile`). */
        fun languageOf(info: String): Language? {
            val id = info
                .trim()
                .substringBefore(' ')
                .substringBefore('{')
                .lowercase()
            if (id.isEmpty()) return null
            LANGUAGES[id]
                ?.let { Language.findLanguageByID(it) }
                ?.let { return it }
            val types = FileTypeManager.getInstance()
            val type = types
                .getFileTypeByExtension(id)
                .takeIf { it !is UnknownFileType }
                ?: types.getFileTypeByFileName(id).takeIf { it !is UnknownFileType }
                ?: types.getFileTypeByFileName(id.replaceFirstChar { it.uppercase() })
            return (type as? LanguageFileType)?.language
        }
    }

    override fun elementsToInjectIn(): List<Class<out PsiElement>> {
        return listOf(MdCodeBlock::class.java)
    }

    override fun getLanguagesToInject(
        registrar: MultiHostRegistrar,
        context: PsiElement,
    ) {
        val block = context as? MdCodeBlock ?: return
        val language = languageOf(block.info) ?: return
        EmbeddedCode(block.codeRanges.map { EmbeddedCode.Piece(it) }).inject(registrar, language, block)
    }
}

/**
 * `` `MdLexer.kt` ``, `` `docs/setup.md` ``: a code span naming a file links to it; any other code has no reference.
 */
class MdCodeSpan(
    node: ASTNode,
) : MdElement(
    node,
) {
    override fun getReference(): PsiReference? {
        return references.firstOrNull()
    }

    override fun getReferences(): Array<PsiReference> {
        val ticks = text
            .takeWhile { it == '`' }
            .length
        val path = text
            .substring(ticks, text.length - ticks)
            .trim()
        if (!Md.looksLikePath(path)) return PsiReference.EMPTY_ARRAY
        val start = text.indexOf(path, ticks)
        return arrayOf(MdCodeSpanReference(
            this,
            TextRange.from(start, path.length),
            LinkPath(path),
        ))
    }
}

class MdCodeSpanReference(
    element: MdCodeSpan,
    range: TextRange,
    path: LinkPath,
) : MdFileReference(
    element,
    range,
    path,
) {
    override fun target(): PsiFileSystemItem? {
        return Md.named(element, path)
    }

    /** A code span has no escape. */
    override fun written(fileName: String): String {
        return fileName
    }
}

class MdFactory(
    private val project: Project,
) {
    fun codeBlock(text: String): PsiElement {
        val dummy = file(text)
        return PsiTreeUtil.findChildOfType(dummy, MdCodeBlock::class.java) ?: incorrectOperation(text)
    }

    fun definitionLabel(label: String): PsiElement {
        val dummy = file("[$label]: x")
        return PsiTreeUtil
            .findChildOfType(dummy, MdLinkDefinition::class.java)
            ?.nameIdentifier
            ?: incorrectOperation(label)
    }

    fun header(text: String): PsiElement {
        val dummy = file(text)
        return PsiTreeUtil.findChildOfType(dummy, MdHeader::class.java) ?: incorrectOperation(text)
    }

    fun labelRef(label: String): PsiElement {
        val dummy = file("[x][$label]")
        return PsiTreeUtil.findChildOfType(dummy, MdLinkLabelRef::class.java) ?: incorrectOperation(label)
    }

    private fun file(text: String): PsiFile {
        return PsiFileFactory
            .getInstance(project)
            .createFileFromText("dummy.md", MdFileType, text)
    }
}

/**
 * `## Title`, or `Title` over a `===` or `---` line: a link target (`#title`); renaming it updates the anchors that
 * point to it.
 */
class MdHeader(
    node: ASTNode,
) : MdElement(
    node,
), PsiNameIdentifierOwner {
    val anchor: HeaderAnchor
        get() {
            return Md.anchors(containingFile)[this] ?: Md.slug(name)
        }

    val level: Int
        get() {
            return node
                .findChildByType(T.HEADER_MARKER)
                ?.textLength
                ?: if (underline?.chars?.firstOrNull() == '-') 2 else 1
        }

    private val underline: ASTNode?
        get() {
            return node.findChildByType(T.SETEXT_MARKER)
        }

    override fun getName(): String {
        return underline?.let { text.substring(0, it.startOffsetInParent).trim() }
            ?: text.substring(level).trim().trimEnd('#').trim()
    }

    override fun getNameIdentifier(): PsiElement? {
        return underline?.let { firstChild }
            ?: node.findChildByType(T.HEADER_MARKER)?.treeNext?.let { n ->
                var e = n
                while (e.elementType == T.WHITE_SPACE && e.treeNext != null) e = e.treeNext
                e.psi
            }
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    override fun setName(name: String): PsiElement {
        val width = maxOf(name.length, 3)
        val underlined = underline?.let { name + "\n" + it.text.take(1).repeat(width) }
        val written = underlined ?: ("#".repeat(level) + " " + name)
        val header = MdFactory(project).header(written)
        return replace(header)
    }
}

/** `<img src="docs/a.png">`, `<a href="docs/x.md#part">`: a local path is a link. */
class MdHtmlTag(
    node: ASTNode,
) : MdElement(
    node,
) {
    private companion object {
        val TARGET = Regex(
            "(?<![\\w-])(?:src|href)\\s*=\\s*[\"']([^\"'<>]+)[\"']",
            RegexOption.IGNORE_CASE,
        )
    }

    override fun getReference(): PsiReference? {
        return references.firstOrNull()
    }

    override fun getReferences(): Array<PsiReference> {
        return TARGET
            .findAll(text)
            .mapNotNull { it.groups[1] }
            .flatMap { Md.references(this, it.range.first, it.value) }
            .toList()
            .toTypedArray()
    }
}

class MdLabelReference(
    element: MdLinkLabelRef,
) : PsiPolyVariantReferenceBase<MdLinkLabelRef>(
    element,
    TextRange(0, element.textLength),
    true,
) {
    private companion object {
        val BLANKS = Regex("\\s+")
    }

    override fun handleElementRename(newElementName: String): PsiElement {
        val label = MdFactory(element.project).labelRef(newElementName)
        return element.replace(label)
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val label = normalize(element.text)
        val definitions = PsiTreeUtil
            .findChildrenOfType(
                element.containingFile,
                MdLinkDefinition::class.java,
            )
            .filter {
                val name = it
                    .name
                    .orEmpty()
                normalize(name) == label
            }
        return PsiElementResolveResult.createResults(definitions)
    }

    private fun normalize(s: String): String {
        return s
            .trim()
            .lowercase()
            .replace(BLANKS, " ")
    }
}

/** The start of a line, in a file of any language (a plain-text file has no element there). */
class MdLine(
    private val file: PsiFile,
    private val offset: Int,
) : FakePsiElement() {
    override fun equals(other: Any?): Boolean {
        return other is MdLine && other.file == file && other.offset == offset
    }

    override fun getName(): String {
        return file.name
    }

    override fun getParent(): PsiElement {
        return file
    }

    override fun getText(): String {
        return ""
    }

    override fun getTextOffset(): Int {
        return offset
    }

    override fun getTextRange(): TextRange {
        return TextRange.from(offset, 0)
    }

    override fun hashCode(): Int {
        return 31 * file.hashCode() + offset
    }

    override fun isValid(): Boolean {
        return file.isValid
    }
}

/** `src/Foo.kt#L10-L20`: line 10 of the file. A place, not a usage: no rename reaches it. */
class MdLineReference(
    element: MdElement,
    range: TextRange,
    private val path: LinkPath,
    private val line: Int,
) : PsiReferenceBase<MdElement>(
    element,
    range,
    true,
) {
    override fun handleElementRename(newElementName: String): PsiElement {
        return element
    }

    override fun isReferenceTo(element: PsiElement): Boolean {
        return false
    }

    override fun resolve(): PsiElement? {
        return (Md.target(element, path) as? PsiFile)?.let { Md.line(it, line) }
    }
}

/** `[label]: destination`. */
class MdLinkDefinition(
    node: ASTNode,
) : MdElement(
    node,
), PsiNameIdentifierOwner {
    override fun getName(): String? {
        return nameIdentifier?.text
    }

    override fun getNameIdentifier(): PsiElement? {
        return node
            .findChildByType(T.LINK_LABEL)
            ?.psi
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    override fun setName(name: String): PsiElement {
        val identifier = nameIdentifier ?: incorrectOperation("No label")
        val label = MdFactory(project).definitionLabel(name)
        identifier.replace(label)
        return this
    }
}

/**
 * `docs/setup.md#install`: the file (or folder), then the header of the anchor; `src/Foo.kt#L10`: the file, then its
 * line.
 */
class MdLinkDestination(
    node: ASTNode,
) : MdElement(
    node,
) {
    val dest: String
        get() {
            return text
                .removePrefix("<")
                .removeSuffix(">")
        }

    private val offset: Int
        get() {
            return if (text.startsWith("<")) 1 else 0
        }

    override fun getReference(): PsiReference? {
        return references.firstOrNull()
    }

    override fun getReferences(): Array<PsiReference> {
        return Md
            .references(this, offset, dest)
            .toTypedArray()
    }
}

/** `[text][label]` / `[label]`: the definition with that label (case-insensitive). */
class MdLinkLabelRef(
    node: ASTNode,
) : MdElement(
    node,
) {
    override fun getReference(): PsiReference? {
        return text
            .takeIf { it.isNotBlank() }
            ?.let { MdLabelReference(this) }
    }
}

object Md {
    private const val MAX_PATH = 260

    private val EXTERNAL = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*:|//)")
    private val FILE_NAME = Regex("\\.[a-zA-Z][a-zA-Z0-9]*$")
    private val LINE = Regex("^L(\\d{1,9})(C\\d+)?(-L?\\d+(C\\d+)?)?$")
    private val PATH = Regex("^[\\w./@~+-]+$")
    private val SLUG_DROPPED = Regex("`|\\[|]\\([^)]*\\)|]")
    private val ANCHORS = Key.create<CachedValue<Map<MdHeader, HeaderAnchor>>>("lite.md.anchors")

    /** The anchor of every header of [file]; GitHub numbers repeated titles: `#macos`, then `#macos-1`. */
    fun anchors(file: PsiFile): Map<MdHeader, HeaderAnchor> {
        return CachedValuesManager.getCachedValue(
            file,
            ANCHORS,
        ) {
            val numbers = AnchorNumbers()
            val anchors = PsiTreeUtil
                .findChildrenOfType(file, MdHeader::class.java)
                .associateWith { header ->
                    val slug = slug(header.name)
                    numbers.next(slug)
                }
            CachedValueProvider.Result.create(anchors, file)
        }
    }

    fun decode(s: String): String {
        return when (val decoded = LiteText.decode(s)) {
            is Outcome.Err -> s
            is Outcome.Ok -> decoded.value
        }
    }

    /** Where `#L10` lands in [file]; a line past the end is the last one. */
    fun line(
        file: PsiFile,
        number: Int,
    ): PsiElement? {
        val document = file
            .viewProvider
            .document
            ?.takeIf { it.lineCount > 0 }
            ?: return null
        val index = (number - 1).coerceIn(0, document.lineCount - 1)
        val start = document.getLineStartOffset(index)
        return MdLine(file, start)
    }

    /** Checked before any lookup: a code span is a path when it has a `/`, or is a file name with an extension. */
    fun looksLikePath(text: String): Boolean {
        return text.length <= MAX_PATH
            && PATH.matches(text)
            && text.any { it.isLetterOrDigit() }
            && ('/' in text || FILE_NAME.containsMatchIn(text))
    }

    /**
     * The file a code span names: as a link would, else from the content root, else the only project file of that name.
     */
    fun named(
        from: PsiElement,
        path: LinkPath,
    ): PsiFileSystemItem? {
        return target(from, path)
            ?: path.value.takeIf { '/' in it && !it.startsWith("/") && !it.startsWith("~") }?.let { target(
                from,
                LinkPath("/$it"),
            ) }
            ?: path.value.takeIf { '/' !in it }?.let { unique(from.project, it) }
    }

    /** The references of the link target written at [start] in [element]: the file, then `#header` or `#L10`. */
    fun references(
        element: MdElement,
        start: Int,
        dest: String,
    ): List<PsiReference> {
        if (EXTERNAL.containsMatchIn(dest)) return emptyList()
        val hash = dest.indexOf('#')
        val path = LinkPath(if (hash >= 0) dest.substring(0, hash) else dest.substringBefore('?'))
        val file = path
            .takeIf { it.value.isNotEmpty() }
            ?.let { MdFileReference(
                element,
                TextRange.from(start, it.value.length),
                it,
            ) }
        val fragment = dest
            .substring(hash + 1)
            .takeIf { hash >= 0 && it.isNotEmpty() }
            ?: return listOfNotNull(file)
        val range = TextRange.from(start + hash + 1, fragment.length)
        val line = LINE
            .find(fragment)
            ?.groupValues
            ?.get(1)
            ?.toInt()
            ?.takeIf { path.value.isNotEmpty() }
        val place = line?.let { MdLineReference(element, range, path, it) }
            ?: MdAnchorReference(element, range, path, fragment)
        return listOfNotNull(file, place)
    }

    /** GitHub anchors: lower case, punctuation dropped (but `-` and `_`), spaces → `-`. */
    fun slug(title: String): HeaderAnchor {
        val text = title
            .lowercase()
            .replace(SLUG_DROPPED, "")
            .filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
            .replace(' ', '-')
        return HeaderAnchor(text)
    }

    /**
     * A link path: relative to the document, `/…` from its content root, `~/…` from home; `%20` decoded, `.md`
     * optional.
     */
    fun target(
        from: PsiElement,
        path: LinkPath,
    ): PsiFileSystemItem? {
        val vf = from.containingFile.originalFile.virtualFile ?: return null
        val decoded = LinkPath(decode(path.value))
        val target = find(from.project, vf, decoded) ?: find(
            from.project,
            vf,
            LinkPath("$decoded.md"),
        ) ?: return null
        val manager = PsiManager.getInstance(from.project)
        if (target.isDirectory) return manager.findDirectory(target)
        return manager.findFile(target)
    }

    private fun find(
        project: Project,
        from: VirtualFile,
        path: LinkPath,
    ): VirtualFile? {
        val written = path.value
        val relative = written
            .removePrefix("/")
            .ifEmpty { "." }
        return when {
            // `~/bin/CLAUDE.md`: the home folder (personal notes link across projects)
            written.startsWith("~/") -> {
                val home = System.getProperty("user.home")
                from
                    .fileSystem
                    .findFileByPath(home + written.substring(1))
            }
            written.startsWith("/") -> ProjectFileIndex
                .getInstance(project)
                .getContentRootForFile(from)
                ?.findFileByRelativePath(relative)
            else -> from.parent?.findFileByRelativePath(relative)
        }
    }

    private fun unique(
        project: Project,
        name: String,
    ): PsiFile? {
        if (DumbService.isDumb(project)) return null
        val scope = GlobalSearchScope.projectScope(project)
        val file = FilenameIndex
            .getVirtualFilesByName(name, scope)
            .singleOrNull()
            ?: return null
        return PsiManager
            .getInstance(project)
            .findFile(file)
    }

    /** GitHub numbers repeated anchors: the first `#macos`, then `#macos-1`, `#macos-2`. */
    class AnchorNumbers {
        private val seen = HashMap<HeaderAnchor, Int>()

        fun next(slug: HeaderAnchor): HeaderAnchor {
            val before = seen.getOrDefault(slug, 0)
            seen[slug] = before + 1
            if (before == 0) return slug
            return HeaderAnchor("$slug-$before")
        }
    }
}

object MdPsiFactoryImpl {
    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            E.CODE_BLOCK -> MdCodeBlock(node)
            E.CODE_SPAN -> MdCodeSpan(node)
            E.HEADER -> MdHeader(node)
            E.HTML_TAG -> MdHtmlTag(node)
            E.LINK_DEFINITION -> MdLinkDefinition(node)
            E.LINK_DESTINATION -> MdLinkDestination(node)
            E.LINK_LABEL_REF -> MdLinkLabelRef(node)
            else -> MdElement(node)
        }
    }
}

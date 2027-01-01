package me.kevinlot.lite.formats.data

import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.impl.FakePsiElement
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.FoldersAbove
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.FmtLexer
import me.kevinlot.lite.formats.Format
import me.kevinlot.lite.formats.FormatId
import me.kevinlot.lite.formats.LinkKey
import me.kevinlot.lite.formats.Linker
import me.kevinlot.lite.formats.Links
import me.kevinlot.lite.formats.Ref
import me.kevinlot.lite.formats.Rule
import me.kevinlot.lite.formats.group

/** A line of a file, whatever its type: the file is not parsed to point at it. */
class LogTarget(
    private val file: PsiFile,
    val line: Int,
    val column: Int,
) : FakePsiElement() {
    override fun canNavigate(): Boolean {
        return true
    }

    override fun equals(other: Any?): Boolean {
        return other is LogTarget && other.file == file && other.line == line && other.column == column
    }

    override fun getContainingFile(): PsiFile {
        return file
    }

    override fun getName(): String {
        return "${file.name}:$line"
    }

    override fun getParent(): PsiElement {
        return file
    }

    override fun getPresentableText(): String {
        return name
    }

    override fun hashCode(): Int {
        return file.hashCode() * 31 + line
    }

    override fun isValid(): Boolean {
        return file.isValid
    }

    override fun navigate(requestFocus: Boolean) {
        val target = file.virtualFile ?: return
        OpenFileDescriptor(
            file.project,
            target,
            line - 1,
            column - 1,
        ).navigate(requestFocus)
    }
}

/**
 * Log files: each line is one token, colored by the first level it names (`ERROR`, `level=warn`, `[info]`, `error:`).
 * The lines of a stack trace keep the level of the line they follow. Stack frames and `path:line` lead to the source.
 */
object Log : Format(
    FormatId("Log"),
    "Log",
    "log",
) {
    private val CONTINUATION = Regex("""^(?:at |Caused by|Suppressed:|\.\.\. \d+ (?:more|common frames))""")
    private val KEYED = """\b(?:level|levelname|loglevel|lvl|severity)"?\s*[=:]\s*"?"""
    private val STARTERS = (
        """^(?:Exception in thread|Traceback \(most recent call last\)|thread '[^']*' panicked|panic:|"""
        + """[\w.$]*(?:Exception|Error):)"""
    )
    private val WORDS = mapOf(
        Cat.LOG_ERROR to "ERROR|FATAL|SEVERE|CRITICAL|PANIC|ERR|EMERG|ALERT",
        Cat.LOG_WARNING to "WARN|WARNING",
        Cat.LOG_INFO to "INFO|NOTICE",
        Cat.LOG_DEBUG to "DEBUG|TRACE|VERBOSE|FINE|FINER|FINEST",
    )
    private val LEVEL = WORDS
        .entries
        .joinToString(
            "|",
        ) { (cat, words) ->
                val starters = "|$STARTERS"
                    .takeIf { cat == Cat.LOG_ERROR }
                    .orEmpty()
                "(?<${cat.name.replace("_", "")}>\\b(?:$words)\\b|(?i:$KEYED(?:$words)\\b)|\\[(?i:$words)]|^(?i:$words)(?:\\[\\w+])?:$starters)"
            }
        .toPattern()

    override val linker: Linker = LogLinks
    override val nameCategories = setOf(
        Cat.LOG_DEBUG,
        Cat.LOG_ERROR,
        Cat.LOG_INFO,
        Cat.LOG_LINE,
        Cat.LOG_WARNING,
    )
    override val rules = emptyList<Rule>()

    /** [line] goes on with the event above it: it is indented, or a part of a stack trace. */
    fun continues(
        line: CharSequence,
        indented: Boolean,
    ): Boolean {
        return indented || CONTINUATION.containsMatchIn(line)
    }

    /** The level the first level word of [line] names, the leftmost one: `INFO … ERROR code` is an `INFO` line. */
    fun level(line: CharSequence): Cat? {
        val matcher = LEVEL.matcher(line)
        if (!matcher.find()) return null
        return WORDS
            .keys
            .firstOrNull {
                val group = it
                    .name
                    .replace("_", "")
                matcher.group(group) != null
            }
    }

    override fun lexer(): FmtLexer {
        return object : FmtLexer(this) {
            private var current: Cat? = null

            override fun next(): IElementType {
                whitespace()?.let { return it }
                val indented = pos > 0 && buf[pos - 1] != '\n'
                val from = pos
                skipLine()
                val line = buf.subSequence(from, pos)
                val cat = level(line) ?: current.takeIf { continues(line, indented) } ?: Cat.LOG_LINE
                current = cat
                return token(cat)
            }

            /** The level of the event the first line belongs to is the one of a line above. */
            override fun reset(initialState: Int) {
                current = lines(buf, pos).firstNotNullOfOrNull { (line, indented) ->
                    level(line) ?: Cat.LOG_LINE.takeIf { !continues(line, indented) }
                }
                super.reset(initialState)
            }
        }
    }

    /** The bounds of the line ending at the line break before [offset]; null at the top. */
    private fun above(
        buffer: CharSequence,
        offset: Int,
    ): TextRange? {
        val end = StringUtil
            .lastIndexOf(buffer, '\n', 0, offset)
            .takeIf { it >= 0 }
            ?: return null
        val start = StringUtil.lastIndexOf(buffer, '\n', 0, end) + 1
        return TextRange(start, end)
    }

    /** The lines above [offset] that are not blank, the nearest first. */
    private fun lines(
        buffer: CharSequence,
        offset: Int,
    ): Sequence<Line> {
        return generateSequence(
            above(buffer, offset),
        ) { above(buffer, it.startOffset) }
            .map { buffer.subSequence(it.startOffset, it.endOffset) }
            .filter { it.isNotBlank() }
            .map { Line(it.trimStart(), it[0].isWhitespace()) }
    }

    /** A line without its [indented] blanks. */
    private data class Line(
        val text: CharSequence,
        val indented: Boolean,
    )
}

/**
 * Where a log points to: stack frames of the JVM and of Python, and any `path:line`, `path:line:col` or
 * `path(line,col)`.
 */
internal object LogLinks : Linker() {
    private const val SEPARATOR = "\n"

    // possessive: a repeated group takes one stack frame per turn, and a long line overflowed the stack
    private val JVM = Regex("""\bat (?:[\w$.@-]*/+)*+([\w$.]+)\.[\w$<>]+\((\w[\w$.-]*\.\w+):(\d+)\)""")

    // The folders are one class then `/`, not a repeated group: java.util.regex takes a stack frame for each turn of a
    // group, and a path of 5 000 folders overflowed the stack.
    private val PATH =
        Regex("""(?<![\w/.\\-])((?:file://)?(?:[\w@.~+/-]*/)?[\w@+-][\w@.+-]*\.[A-Za-z]\w{0,9})(?::(\d+)(?::(\d+))?|\((\d+),(\d+)\))""")
    private val PYTHON = Regex("""File "([^"\n]+)", line (\d+)""")

    override fun links(
        text: CharSequence,
        fileName: String,
    ): Links {
        val frames = JVM
            .findAll(text)
            .map { m ->
                val file = m.group(2)
                ref(
                    file.range.first,
                    m.group(3).range.last + 1,
                    LinkPath(file.value),
                    m.groupValues[3],
                    "",
                    QualifiedName(m.groupValues[1]).owner,
                )
            }
        val python = PYTHON
            .findAll(text)
            .map { m ->
                val file = m.group(1)
                ref(
                    file.range.first,
                    file.range.last + 1,
                    LinkPath(file.value),
                    m.groupValues[2],
                    "",
                    PackageName.ROOT,
                )
            }
        val known = (frames + python).toList()
        val starts = known
            .map { it.range.startOffset }
            .toSet()
        val paths = PATH
            .findAll(text)
            .filter { it.range.first !in starts }
            .map { m ->
                ref(
                    m.range.first,
                    m.range.last + 1,
                    LinkPath(m.groupValues[1]),
                    m.groupValues[2] + m.groupValues[4],
                    m.groupValues[3] + m.groupValues[5],
                    PackageName.ROOT,
                )
            }
        return Links(refs = (known + paths).sortedBy { it.range.startOffset })
    }

    override fun resolve(
        file: PsiFile,
        ref: Ref,
    ): List<PsiElement> {
        val (path, line, column, pkg) = ref.keys.first().value.split(SEPARATOR).takeIf { it.size == 4 }
            ?: return emptyList()
        val manager = PsiManager.getInstance(file.project)
        return files(file, LinkPath(path), PackageName(pkg))
            .mapNotNull(manager::findFile)
            .map { LogTarget(
                it,
                line.toIntOrNull() ?: 1,
                column.toIntOrNull() ?: 1,
            ) }
    }

    /** A log names no file of its own: nothing to list beside it. */
    override fun scope(file: PsiFile): List<PsiFile> {
        return listOf(file)
    }

    /**
     * The files [path] names: as written, from a folder above the log, else the files of the project of that name whose
     * path ends most like it: a log can come from another machine. A stack frame of the JVM gives the package.
     */
    private fun files(
        file: PsiFile,
        path: LinkPath,
        pkg: PackageName,
    ): List<VirtualFile> {
        val written = path.value
        val relative = written.removePrefix("./")
        if (written.startsWith("/"))
            LocalFileSystem.getInstance().findFileByPath(written)?.let { return listOf(it) }
        if (pkg.isRoot && !written.startsWith("/")) {
            FoldersAbove
                .inProject(
                    file.project,
                    file.originalFile.virtualFile,
                )
                .find(LinkPath(relative))
                ?.let { return listOf(it) }
        }
        if (DumbService.isDumb(file.project)) return emptyList()
        val wanted = (pkg.value.split('.') + relative.split('/'))
            .filter { it.isNotEmpty() }
            .reversed()
        val scope = GlobalSearchScope.projectScope(file.project)
        val named = FilenameIndex
            .getVirtualFilesByName(wanted.first(), scope)
            .sortedBy { it.path }
        val scored = named.groupBy { candidate ->
            candidate
                .path
                .split('/')
                .reversed()
                .zip(wanted)
                .takeWhile { (part, expected) -> part == expected }
                .size
        }
        return scored
            .maxByOrNull { it.key }
            ?.value
            .orEmpty()
    }

    private fun ref(
        from: Int,
        to: Int,
        path: LinkPath,
        line: String,
        column: String,
        pkg: PackageName,
    ): Ref {
        val key = listOf(
            path.value.removePrefix("file://"),
            line,
            column,
            pkg,
        ).joinToString(SEPARATOR)
        return Ref(
            TextRange(from, to),
            listOf(LinkKey(key)),
        )
    }
}

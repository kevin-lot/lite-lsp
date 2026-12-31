package me.kevinlot.lite.formats.spec

import com.intellij.openapi.fileEditor.impl.LoadTextUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.search.UsageSearchContext
import java.util.concurrent.ConcurrentHashMap
import me.kevinlot.lite.core.ModificationStamp
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.core.TextSpan
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.Decl
import me.kevinlot.lite.formats.Fmt
import me.kevinlot.lite.formats.Format
import me.kevinlot.lite.formats.FormatId
import me.kevinlot.lite.formats.LinkKey
import me.kevinlot.lite.formats.Linker
import me.kevinlot.lite.formats.Links
import me.kevinlot.lite.formats.Offsets
import me.kevinlot.lite.formats.R
import me.kevinlot.lite.formats.Ref
import me.kevinlot.lite.formats.Rule
import me.kevinlot.lite.formats.range

/**
 * Rego: a name → its rule variable, else its import, else the package rule; `data.a.b.rule` → the rule in package
 * `a.b`. Statements are told apart by their first column, as `opa fmt` writes them.
 */
object Rego : Format(
    FormatId("Rego"),
    "Rego",
    "rego",
) {
    private const val NAME = """[A-Za-z_]\w*"""

    override val lineComment = "#"

    override val nameCategories = setOf(Cat.DECL, Cat.FUNCTION, Cat.WORD)

    private val KEYWORDS = listOf(
        "and",
        "as",
        "contains",
        "default",
        "else",
        "every",
        "if",
        "import",
        "in",
        "not",
        "or",
        "package",
        "some",
        "with",
    )
    private val RESERVED = KEYWORDS.toSet() + setOf("_", "false", "input", "null", "true")

    // possessive: a chain of 5 000 names overflowed the stack
    private val CHAIN = Regex("""(?<![\w.])$NAME(?:\.$NAME)*+""")
    private val DEAD_TEXT = Regex("""${R.DQ}|`[^`]*`?|#[^\n]*""")
    private val FIRST_COLUMN = Regex("""(?m)^(?:default[ \t]+)?($NAME)""")
    private val HEAD_NAMES = listOf(
        Regex("""^\(([^)]*)\)"""),
        Regex("""^\[([^\]]*)]"""),
        Regex("""^[^\n{]*?\bcontains[ \t]+($NAME)"""),
    )

    // possessive: a repeated group takes one stack frame per turn, and a long line overflowed the stack
    private val IMPORT = Regex("""(?m)^import[ \t]+data\.($NAME(?:\.$NAME)*+)(?:[ \t]+as[ \t]+($NAME))?""")
    private val PACKAGE = Regex("""(?m)^package[ \t]+($NAME(?:\.$NAME)*+)""")
    private val SEGMENT = Regex(NAME)

    /** `x = …` unifies: it declares `x` unless a rule of the file bears that name. */
    private val UNIFICATION = Regex("""(?m)^[ \t]*($NAME)[ \t]*=(?!=)""")
    private val WRITES = listOf(
        Regex("""(?<![\w.])($NAME)[ \t]*:="""),
        Regex("""\[([\w\s,]+)][ \t]*:="""),
        // possessive: a repeated group takes one stack frame per turn, and a long line overflowed the stack
        Regex("""\bsome[ \t]+($NAME(?:[ \t]*,[ \t]*$NAME)*+)"""),
        Regex("""\bevery[ \t]+($NAME(?:[ \t]*,[ \t]*$NAME)*+)[ \t]+in\b"""),
    )

    override val rules = listOf(
        Rule(R.HASH, Cat.COMMENT),
        Rule(R.DQ, Cat.STRING),
        Rule("""`[^`]*`?""", Cat.STRING),
        Rule(
            """(?<![\w.])(?:${KEYWORDS.joinToString("|")})(?!\w)""",
            Cat.KEYWORD,
        ),
        Rule(
            """(?<![\w.])(?:false|null|true)(?!\w)""",
            Cat.CONSTANT,
        ),
        Rule(
            """(?<![\w.])(?:data|input)(?!\w)""",
            Cat.META,
        ),
        Rule("""(?<![^\n])$NAME""", Cat.DECL),
        Rule("""$NAME(?=\()""", Cat.FUNCTION),
        Rule(R.NUMBER, Cat.NUMBER),
        Rule(NAME, Cat.WORD),
    )

    override val linker = object : Linker() {
        override fun links(
            text: CharSequence,
            fileName: String,
        ): Links {
            val dead = Offsets(DEAD_TEXT.findAll(text).map { it.range })
            val pkg = packageOf(text)
            val packages = PACKAGE
                .find(text)
                ?.groups
                ?.get(1)
                ?.let { segments(it, "pkg:") }
                .orEmpty()
            val imports = IMPORT
                .findAll(text)
                .filter { it.range.first !in dead }
                .toList()
            val aliases = imports.associate { alias(it).text to it.groupValues[1] }

            val firstColumn = FIRST_COLUMN
                .findAll(text)
                .filter { it.range.first !in dead }
                .mapNotNull { it.groups[1] }
                .toList()
            val statements = firstColumn.mapIndexedNotNull { index, name ->
                Statement(
                    name,
                    firstColumn.getOrNull(index + 1)?.range?.first ?: text.length,
                )
                    .takeIf { name.value !in KEYWORDS }
            }
            val definitions = statements.map { Decl(
                range(0, it.name.range),
                LinkKey("rule:$pkg.${it.name.value}"),
            ) }
            val firstDefinitions = definitions
                .distinctBy { it.key }
                .toSet()

            val ruleNames = statements
                .map { it.name.value }
                .toSet()
            val locals = statements.associateWith { locals(it, text, dead, ruleNames) }
            val writes = locals
                .flatMap { (statement, names) -> names.map { (range, name) -> Decl(
                    range,
                    LinkKey("local:$name@${statement.start}"),
                ) } }
                .sortedBy { it.range.startOffset }
            val firstWrites = writes
                .distinctBy { it.key }
                .toSet()
            val taken = (writes + definitions)
                .map { it.range.startOffset }
                .toSet()

            val uses = statements.flatMap { statement ->
                val declared = locals
                    .getValue(statement)
                    .map { it.text }
                    .toSet()
                CHAIN
                    .findAll(text.subSequence(statement.start, statement.end))
                    .filter { statement.start + it.range.first !in dead }
                    .flatMap { chain -> uses(
                        chain,
                        statement,
                        pkg,
                        aliases,
                        declared,
                        taken,
                    ) }
            }
            return Links(
                decls = (
                    packages.takeLast(1)
                    + imports.map { Decl(
                        alias(it).range,
                        LinkKey("import:${alias(it).text}"),
                    ) }
                    + firstDefinitions
                    + firstWrites
                ),
                refs = (
                    packages.dropLast(1).map { (range, key) -> Ref(range, listOf(key)) }
                    + imports.flatMap { import ->
                        import
                            .groups[1]
                            ?.let { segments(it, "data:") }
                            .orEmpty()
                            .map { (range, key) -> Ref(range, listOf(key)) }
                    }
                    + (definitions.filterNot { it in firstDefinitions } + writes.filterNot { it in firstWrites }).map { (range, key)
                        ->
                        Ref(range, listOf(key))
                    }
                    + uses
                ),
            )
        }

        /** A variable or an import lives in the file; a rule in any file of its package. */
        override fun resolve(
            file: PsiFile,
            ref: Ref,
        ): List<PsiElement>? {
            return ref
                .keys
                .firstNotNullOfOrNull { key ->
                    val found = when (key.kind) {
                        "data" -> dataPath(file, key.name)
                        "pkg" -> packageLines(file, PackageName(key.name))
                        "rule" -> rule(file, key)
                        else -> Fmt.declarations(listOf(file), Rego, key)
                    }
                    found.takeIf { it.isNotEmpty() }
                }
                .orEmpty()
        }

        override fun scope(file: PsiFile): List<PsiFile> {
            return listOf(file)
        }
    }

    fun packageOf(text: CharSequence): PackageName {
        return PackageName(PACKAGE.find(text)?.groupValues?.get(1).orEmpty())
    }

    /** The name an import binds: its `as` name, else the last segment of its path. */
    private fun alias(import: MatchResult): TextSpan {
        import
            .groups[2]
            ?.let { return TextSpan(range(0, it.range), it.value) }
        val path = import.groups[1] ?: return TextSpan(TextRange.EMPTY_RANGE, "")
        val last = path
            .value
            .substringAfterLast('.')
        return TextSpan(
            TextRange(
                path.range.last + 1 - last.length,
                path.range.last + 1,
            ),
            last,
        )
    }

    /** `a.b.rule`: the rule of package `a.b`, else the `package a.b.rule` lines. */
    private fun dataPath(
        file: PsiFile,
        path: String,
    ): List<PsiElement> {
        val pkg = path.substringBeforeLast('.', "")
        return rule(
            file,
            LinkKey("rule:$pkg.${path.substringAfterLast('.')}"),
        )
            .ifEmpty { packageLines(file, PackageName(path)) }
    }

    /** The variables of a statement: its arguments and keys, then every `x :=`, `some x` and `every x`. */
    private fun locals(
        statement: Statement,
        text: CharSequence,
        dead: Offsets,
        ruleNames: Set<String>,
    ): List<TextSpan> {
        val body = text.subSequence(statement.bodyStart, statement.end)
        val head = HEAD_NAMES.mapNotNull { it.find(body)?.groups?.get(1) }
        val written = WRITES.flatMap { pattern -> pattern.findAll(body).mapNotNull { it.groups[1] }.toList() }
        val unified = UNIFICATION
            .findAll(body)
            .mapNotNull { it.groups[1] }
            .filter { it.value !in ruleNames }
            .toList()
        return (head + written + unified)
            .flatMap { group ->
                SEGMENT
                    .findAll(group.value)
                    .filter { it.value !in RESERVED && !it.value.first().isDigit() }
                    .map { name ->
                        val start = statement.bodyStart + group.range.first + name.range.first
                        TextSpan(
                            TextRange(start, start + name.value.length),
                            name.value,
                        )
                    }
            }
            .filter { (range, _) -> range.startOffset !in dead }
            .distinctBy { it.range.startOffset }
    }

    private fun packageLines(
        file: PsiFile,
        pkg: PackageName,
    ): List<PsiElement> {
        return Fmt.declarations(
            RegoPackages.files(
                file.project,
                pkg,
                pkg.asQualifiedName().name,
            ),
            Rego,
            LinkKey("pkg:$pkg"),
        )
    }

    private fun rule(
        file: PsiFile,
        key: LinkKey,
    ): List<PsiElement> {
        val qualified = QualifiedName(key.name)
        val pkg = qualified.owner
        val own = Fmt.declarations(
            listOf(file).filter { packageOf(it.text) == pkg },
            Rego,
            key,
        )
        return own.ifEmpty { Fmt.declarations(
            RegoPackages.files(file.project, pkg, qualified.name),
            Rego,
            key,
        ) }
    }

    /** Each segment of a dotted path, with the key of the path up to it. */
    private fun segments(
        path: MatchGroup,
        prefix: String,
        base: Int = 0,
        parent: String = "",
    ): List<Decl> {
        val names = SEGMENT
            .findAll(path.value)
            .toList()
        return names
            .indices
            .map { index ->
                val start = base + path.range.first + names[index].range.first
                val key = (listOf(parent).filter { it.isNotEmpty() } + names.take(index + 1).map { it.value }).joinToString(".")
                Decl(
                    TextRange(start, start + names[index].value.length),
                    LinkKey(prefix + key),
                )
            }
    }

    private fun uses(
        chain: MatchResult,
        statement: Statement,
        pkg: PackageName,
        aliases: Map<String, String>,
        declared: Set<String>,
        taken: Set<Int>,
    ): List<Ref> {
        val offset = statement.start + chain.range.first
        val head = chain
            .value
            .substringBefore('.')
        val headRange = TextRange(offset, offset + head.length)
        val rest = chain
            .groups[0]
            ?.takeIf { '.' in chain.value }
            ?.let { MatchPath(
                it.value.substringAfter('.'),
                offset + head.length + 1,
            ) }
        val imported = aliases[head]
        return when {
            head == "data" -> rest?.segments("").orEmpty()
            head in RESERVED -> emptyList()
            head in declared -> listOf(Ref(
                headRange,
                listOf(LinkKey(
                    "local:$head@${statement.start}",
                )),
            )).filter { offset !in taken }
            imported != null -> listOf(Ref(
                headRange,
                listOf(LinkKey("import:$head")),
            )) + rest?.segments(imported).orEmpty()
            offset in taken -> emptyList()
            else -> listOf(Ref(
                headRange,
                listOf(LinkKey("rule:$pkg.$head")),
            ))
        }
    }

    /** The part of a chain after its head, at [base] in the file. */
    private class MatchPath(
        private val path: String,
        private val base: Int,
    ) {
        fun segments(parent: String): List<Ref> {
            val names = SEGMENT
                .findAll(path)
                .toList()
            return names
                .indices
                .map { index ->
                    val start = base + names[index].range.first
                    val key = (listOf(parent).filter { it.isNotEmpty() } + names.take(index + 1).map { it.value }).joinToString(".")
                    Ref(
                        TextRange(start, start + names[index].value.length),
                        listOf(LinkKey("data:$key")),
                    )
                }
        }
    }

    /** A rule or function definition: from its first column to the next statement. */
    private class Statement(
        val name: MatchGroup,
        val end: Int,
    ) {
        val bodyStart: Int
            get() {
                return name.range.last + 1
            }

        val start: Int
            get() {
                return name.range.first
            }
    }
}

/** The Rego files of a package, found through the word index and each file's `package` line. */
object RegoPackages {
    private const val MAX_FILES = 5000

    private val CACHE = Key.create<ConcurrentHashMap<VirtualFile, Read>>("lite.rego.packages")

    /** The files of [pkg] holding [word], in path order. */
    fun files(
        project: Project,
        pkg: PackageName,
        word: String,
    ): List<PsiFile> {
        val candidates = linkedSetOf<VirtualFile>()
        PsiSearchHelper
            .getInstance(project)
            .processCandidateFilesForText(
                GlobalSearchScope.projectScope(project),
                UsageSearchContext.ANY,
                true,
                word,
            ) {
                if (it.extension == Rego.extension) candidates.add(it)
                candidates.size < MAX_FILES
            }
        val manager = PsiManager.getInstance(project)
        return candidates
            .filter { packageOf(project, it) == pkg }
            .sortedBy { it.path }
            .mapNotNull { manager.findFile(it) }
    }

    private fun packageOf(
        project: Project,
        file: VirtualFile,
    ): PackageName {
        val known = project.getUserData(CACHE)
            ?: ConcurrentHashMap<VirtualFile, Read>().also { project.putUserData(CACHE, it) }
        known[file]
            ?.takeIf { it.stamp == ModificationStamp.of(file) }
            ?.let { return it.pkg }
        val pkg = Rego.packageOf(LoadTextUtil.loadText(file))
        known[file] = Read(ModificationStamp.of(file), pkg)
        return pkg
    }

    /** The package of a file when its modification stamp was [stamp]. */
    private data class Read(
        val stamp: ModificationStamp,
        val pkg: PackageName,
    )
}

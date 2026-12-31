package me.kevinlot.lite.formats.infra

import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import me.kevinlot.lite.core.BlockComment
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.Decl
import me.kevinlot.lite.formats.Fmt
import me.kevinlot.lite.formats.FmtLexer
import me.kevinlot.lite.formats.Format
import me.kevinlot.lite.formats.FormatId
import me.kevinlot.lite.formats.LinkKey
import me.kevinlot.lite.formats.Linker
import me.kevinlot.lite.formats.Links
import me.kevinlot.lite.formats.PathLink
import me.kevinlot.lite.formats.R
import me.kevinlot.lite.formats.Ref
import me.kevinlot.lite.formats.Rule
import me.kevinlot.lite.formats.findItem
import me.kevinlot.lite.formats.range
import me.kevinlot.lite.formats.ranges

/**
 * HCL (Terraform, Terragrunt): `var.x`, `local.x`, `module.x`, resources and data → their blocks, also across modules.
 * doc/languages.md lists all the links. HclModules.kt has the Terragrunt path functions.
 */
object Hcl : Format(
    FormatId("Hcl"),
    "HCL",
    "tf",
) {
    private const val FIND_IN_PARENT = "find_in_parent_folders:"
    private const val HCL_NAME = """[A-Za-z_][\w-]*"""

    override val lineComment = "#"
    override val blockComment = BlockComment("/*", "*/")
    override val nameCategories = setOf(
        Cat.VARIABLE,
        Cat.STRING,
        Cat.KEY,
        Cat.WORD,
    )
    private val RESERVED = setOf(
        "var",
        "local",
        "module",
        "data",
        "dependency",
        "each",
        "count",
        "path",
        "terraform",
        "self",
        "include",
    )
    private val META_ARGUMENTS = setOf(
        "count",
        "depends_on",
        "for_each",
        "providers",
        "source",
        "version",
    )

    private val FILE_CALL = Regex("""\b(?:file|templatefile|fileexists)\(\s*"(?:\$\{path\.module}/)?([^"$]+)"""")
    private val FIND_IN_PARENT_CALL = Regex("""\bfind_in_parent_folders\(\s*"([^"\n$]+)"""")
    private val LABELLED_BLOCKS = listOf(
        "var" to "variable",
        "module" to "module",
        "output" to "output",
        "dep" to "dependency",
        "include" to "include",
    ).map {
        (kind, block) ->
        kind to Regex("""(?m)^[ \t]*$block\s+"([^"]+)"""")
    }
    private val LOCAL_KEY = Regex("""\s*([A-Za-z_][\w-]*)\s*=(?![=>])""")
    private val LOCALS = Regex("""(?m)^[ \t]*locals\s*\{""")
    private val NAMED_USE = Regex("""\b(var|local|module|dependency|include)\.([A-Za-z_][\w-]*)""")

    // possessive: a repeated group takes one stack frame per turn, and a long line overflowed the stack
    private val OBJECT_PATH = Regex("""\b(var|local)\.($HCL_NAME)((?:\.$HCL_NAME)++)""")
    private val PARSED = Key.create<CachedValue<HclFile>>("lite.hcl.parsed")
    private val PATH_ATTRIBUTE = Regex("""\b(?:source|config_path|path)\s*=\s*"([^"\n]+)"""")
    private val PROVIDER_ALIAS = Regex("""\balias[ \t]*=[ \t]*"([^"\n]+)"""")
    private val PROVIDER_USE = Regex("""\bprovider[ \t]*=[ \t]*($HCL_NAME)\.($HCL_NAME)""")
    private val PROVIDER_VALUE = Regex("""=[ \t]*($HCL_NAME)\.($HCL_NAME)""")
    private val PROVIDERS = Regex("""\bproviders[ \t]*=[ \t]*\{[^}]*}""")

    // what another module or file defines: resolved by `resolve` below
    private val REMOTE_USES = listOf(
        """\bmodule\.($HCL_NAME)(?:\[[^\]\n]*])?\.($HCL_NAME)""" to "modout",
        """\bdependency\.($HCL_NAME)\.outputs\.($HCL_NAME)""" to "depout",
        """\binclude\.($HCL_NAME)\.locals\.($HCL_NAME)""" to "inclocal",
    )
        .map { (pattern, kind) -> Regex(pattern) to kind }
    private val RESOURCE_USE = Regex("""(?<![\w.])([a-z][a-z0-9]*_[\w-]+)\.([A-Za-z_][\w-]*)""")
    private val TFVARS_KEY = Regex("""(?m)^[ \t]*([A-Za-z_][\w-]*)\s*=""")
    private val TYPED_BLOCKS = listOf(
        "res" to "resource",
        "data" to "data",
        "ephemeral" to "ephemeral",
    ).map { (kind, block) -> kind to Regex("""(?m)^[ \t]*$block\s+"([^"]+)"\s+"([^"]+)"""") }
    private val TYPED_USE = Regex("""\b(data|ephemeral)\.($HCL_NAME)\.($HCL_NAME)""")

    // where the attributes of `var.x.attribute` are written, and the kind they are declared as
    private val VARIABLE_OBJECTS = mapOf("default" to "var", "type" to "vartype")

    /** Strings are lexed by [HclLexer]. */
    override val rules = listOf(
        Rule("""(?:#|//)[^\n]*""", Cat.COMMENT),
        Rule(R.BLOCK, Cat.COMMENT),
        Rule(
            """<<-?(\w+)[\s\S]*?\n\s*\1(?=\s*$)""",
            Cat.STRING,
            flags = java.util.regex.Pattern.MULTILINE,
        ),
        Rule(
            """(?:resource|data|variable|output|module|provider|locals|terraform|backend|required_providers|dynamic|moved|"""
            + """import|check|removed"""
            + """|include|dependency|dependencies|generate|remote_state|inputs)\b""",
            Cat.KEYWORD,
            lineStart = true,
        ),
        // whatever opens a block: `lifecycle {`, `provisioner "local-exec" {` possessive: a repeated group takes one
        // stack frame per turn, and a long line overflowed the stack
        Rule(
            """[A-Za-z_][\w-]*+(?=(?:[ \t]+"[^"\n]*")*+[ \t]*\{)""",
            Cat.KEYWORD,
            lineStart = true,
        ),
        Rule(
            """\b(?:true|false|null)\b""",
            Cat.CONSTANT,
        ),
        Rule(
            """\b(?:for|in|if|endfor|endif)\b""",
            Cat.KEYWORD,
        ),
        Rule(
            """[A-Za-z_][\w-]*(?=\s*=(?![=>]))""",
            Cat.KEY,
        ),
        Rule("""[a-z_][\w]*(?=\()""", Cat.FUNCTION),
        // possessive: a traversal of 5 000 parts overflowed the stack an index of 256 characters or less: else each
        // name of `a[a[a[…` reads the line
        Rule(
            """[A-Za-z_][\w-]*(?:\.(?:[A-Za-z_*][\w-]*|\d+)|\[[^\]\n]{0,256}+])++""",
            Cat.VARIABLE,
        ),
        Rule(R.NUMBER, Cat.NUMBER),
    )
    override val linker = object : Linker() {
        override fun links(
            text: CharSequence,
            fileName: String,
        ): Links {
            val decls = mutableListOf<Decl>()
            val refs = mutableListOf<Ref>()
            LABELLED_BLOCKS.forEach { (kind, block) -> block.ranges(text).forEach { (r, n) -> decls += Decl(
                r,
                LinkKey("$kind:$n"),
            ) } }
            TYPED_BLOCKS.forEach { (kind, block) ->
                block
                    .findAll(text)
                    .forEach { m ->
                        val g = m.groups[2] ?: return@forEach
                        decls += Decl(
                            range(0, g.range),
                            LinkKey("$kind:${m.groupValues[1]}.${g.value}"),
                        )
                    }
            }
            // keys of `locals { … }` blocks (depth 1 only)
            LOCALS
                .findAll(text)
                .forEach { m ->
                    var depth = 1
                    var i = m.range.last + 1
                    val start = i
                    while (i < text.length && depth > 0) {
                        when (text[i]) {
                            '{' -> depth++
                            '}' -> depth--
                        }
                        i++
                    }
                    val body = text.subSequence(start, i)
                    var d = 0
                    var lineStart = 0
                    for (j in body.indices) {
                        if (j == lineStart && d == 0) {
                            LOCAL_KEY
                                .matchAt(body, j)
                                ?.groups
                                ?.get(1)
                                ?.let { g -> decls += Decl(
                                    range(start, g.range),
                                    LinkKey("local:${g.value}"),
                                ) }
                        }
                        when (body[j]) {
                            '\n' -> lineStart = j + 1
                            '{',
                            '[',
                            '(' -> d++
                            '}',
                            ']',
                            ')' -> d--
                        }
                    }
                }
            val parsed = HclFile(text)
            decls += decls
                .filter { it.key.kind == "local" }
                .flatMap { local ->
                    val name = local
                        .key
                        .name
                    val attribute = HclAttribute(
                        name = name,
                        offset = local.range.startOffset,
                    )
                    nestedKeys(parsed, attribute, local.key)
                }
            parsed
                .blocks
                .filter { it.type == "variable" }
                .forEach { block ->
                    val variable = block
                        .labels
                        .lastOrNull()
                        ?.text
                        ?: return@forEach
                    parsed
                        .keys(block.body.first)
                        .forEach { attribute ->
                            VARIABLE_OBJECTS[attribute.name]?.let { kind -> decls += nestedKeys(
                                parsed,
                                attribute,
                                LinkKey("$kind:$variable"),
                            ) }
                        }
                }
            PROVIDER_ALIAS
                .ranges(text)
                .forEach { (r, alias) ->
                    val provider = parsed
                        .blockAt(r.startOffset)
                        ?.takeIf { it.type == "provider" }
                        ?.labels
                        ?.firstOrNull()
                        ?.text
                        ?: return@forEach
                    decls += Decl(r, LinkKey("provider:$provider.$alias"))
                }
            parsed
                .iterators()
                .forEach {
                    val key = iteratorKey(it)
                    decls += Decl(
                        TextRange.from(it.offset, it.name.length),
                        key,
                    )
                }
            parsed
                .iteratorUses()
                .forEach { (at, iterator) ->
                    val key = iteratorKey(iterator)
                    refs += Ref(
                        TextRange.from(at, iterator.name.length),
                        listOf(key),
                    )
                }
            NAMED_USE
                .findAll(text)
                .forEach { m ->
                    val g = m.groups[2] ?: return@forEach
                    val kind = if (m.groupValues[1] == "dependency") "dep" else m.groupValues[1]
                    refs += Ref(
                        range(0, g.range),
                        listOf(LinkKey("$kind:${g.value}")),
                    )
                }
            OBJECT_PATH
                .findAll(text)
                .forEach { m ->
                    val tail = m.groups[3] ?: return@forEach
                    val kinds = if (m.groupValues[1] == "var") listOf("vartype", "var") else listOf("local")
                    val names = tail
                        .value
                        .drop(1)
                        .split('.')
                    names
                        .indices
                        .forEach { index ->
                            val start = tail.range.first + 1 + names.take(index).sumOf { it.length + 1 }
                            val path = (listOf(m.groupValues[2]) + names.take(index + 1)).joinToString(".")
                            refs += Ref(
                                TextRange.from(start, names[index].length),
                                kinds.map { LinkKey("$it:$path") },
                            )
                        }
                }
            val passedProviders = PROVIDERS
                .findAll(text)
                .flatMap { map ->
                    PROVIDER_VALUE
                        .findAll(text, map.range.first)
                        .takeWhile { it.range.last <= map.range.last }
                }
            (PROVIDER_USE.findAll(text) + passedProviders).forEach { m ->
                val g = m.groups[2] ?: return@forEach
                refs += Ref(
                    range(0, g.range),
                    listOf(LinkKey(
                        "provider:${m.groupValues[1]}.${g.value}",
                    )),
                )
            }
            REMOTE_USES.forEach { (pattern, kind) ->
                pattern
                    .findAll(text)
                    .forEach { m -> m.groups[2]?.let { refs += Ref(
                        range(0, it.range),
                        listOf(LinkKey(
                            "$kind:${m.groupValues[1]}.${it.value}",
                        )),
                    ) } }
            }
            parsed
                .blocks
                .filter { it.type == "module" }
                .forEach { block ->
                    val module = block
                        .labels
                        .lastOrNull()
                        ?.text
                        ?: return@forEach
                    parsed
                        .attributes(block.body.first + 1..block.body.last)
                        .filterNot { it.name in META_ARGUMENTS }
                        .forEach { refs += Ref(
                            TextRange(it.offset, it.offset + it.name.length),
                            listOf(LinkKey("modarg:$module.${it.name}")),
                        ) }
                }
            if (fileName.endsWith(".hcl")) {
                parsed
                    .attributes(0 until text.length)
                    .filter { it.name == "inputs" }
                    .flatMap(parsed::entries)
                    .forEach { refs += Ref(
                        TextRange(it.offset, it.offset + it.name.length),
                        listOf(LinkKey("input:${it.name}")),
                    ) }
            }
            TYPED_USE
                .findAll(text)
                .forEach { m ->
                    val g = m.groups[3] ?: return@forEach
                    refs += Ref(
                        range(0, g.range),
                        listOf(LinkKey(
                            "${m.groupValues[1]}:${m.groupValues[2]}.${g.value}",
                        )),
                    )
                }
            RESOURCE_USE
                .findAll(text)
                .forEach { m ->
                    if (m.groupValues[1] in RESERVED) return@forEach
                    val g = m.groups[2] ?: return@forEach
                    refs += Ref(
                        range(0, g.range),
                        listOf(LinkKey(
                            "res:${m.groupValues[1]}.${g.value}",
                        )),
                    )
                }
            if (fileName.endsWith(".tfvars")) TFVARS_KEY.ranges(text).forEach { (r, n) -> refs += Ref(
                r,
                listOf(LinkKey("var:$n")),
            ) }
            val paths = (
                PATH_ATTRIBUTE
                    .ranges(text)
                    .map { (r, p) -> PathLink(r, LinkPath(p)) }
                    .filterNot { isRemoteHclSource(it.path) }
                + FIND_IN_PARENT_CALL.ranges(text).map { (r, p) -> PathLink(r, LinkPath(FIND_IN_PARENT + p)) }
                + FILE_CALL.ranges(text).map { (r, p) -> PathLink(r, LinkPath(p)) }
            )
            return Links(decls, refs, paths.toList())
        }

        /** References into another module or file; null leaves the others to the folder-wide lookup. */
        override fun resolve(
            file: PsiFile,
            ref: Ref,
        ): List<PsiElement>? {
            val key = ref
                .keys
                .firstOrNull()
                ?: return null
            val name = key
                .name
                .substringAfter('.')
            val owner = key
                .name
                .substringBefore('.')
            val from = file.originalFile.virtualFile ?: return null
            val (files, target) = when (key.kind) {
                "depout" -> {
                    val source = dependencyUnits(file, owner).firstNotNullOfOrNull(::terragruntSourceDir)
                    folderFiles(file, source) to LinkKey("output:$name")
                }
                "inclocal" -> includedFiles(from).mapNotNull { PsiManager.getInstance(file.project).findFile(it) } to LinkKey("local:$name")
                "input" -> {
                    val source = terragruntSourceDir(from)
                    folderFiles(file, source) to LinkKey("var:$name")
                }
                "iter" -> listOf(file) to key
                "modarg" -> moduleFiles(file, owner) to LinkKey("var:$name")
                "modout" -> moduleFiles(file, owner) to LinkKey("output:$name")
                else -> return null
            }
            return Fmt.declarations(files, Hcl, target)
        }

        /** Terragrunt's directory functions and `//` are understood; a remote source (git, registry) leads nowhere. */
        override fun resolvePath(
            file: PsiFile,
            path: LinkPath,
        ): PsiFileSystemItem? {
            val from = file.originalFile.virtualFile ?: return null
            val found = if (path.value.startsWith(FIND_IN_PARENT)) {
                val call = "find_in_parent_folders(\"${path.value.removePrefix(FIND_IN_PARENT)}\")"
                resolveHclPath(call, from)
            } else {
                resolveHclLiteralPath(from, path)
            }
            val target = found ?: return null
            return PsiManager
                .getInstance(file.project)
                .findItem(target)
        }

        /**
         * A Terraform module is a folder: its `.tf`/`.tfvars` files share their names. Terragrunt files stand alone.
         */
        override fun scope(file: PsiFile): List<PsiFile> {
            if (file.name.endsWith(".hcl")) return listOf(file)
            val dir = file.originalFile.containingDirectory ?: return listOf(file)
            return (
                listOf(file)
                + dir.files.filter { it != file && (it.name.endsWith(".tf") || it.name.endsWith(".tfvars")) }
            )
        }

        private fun dependencyUnits(
            file: PsiFile,
            dependency: String,
        ): List<VirtualFile> {
            val parsed = parsed(file)
            val from = file.originalFile.virtualFile ?: return emptyList()
            return parsed
                .blocks
                .filter { it.type == "dependency" && it.labels.lastOrNull()?.text == dependency }
                .mapNotNull { dependencyFile(block = it, file = from, parsed = parsed) }
        }

        private fun folderFiles(
            context: PsiFile,
            dir: VirtualFile?,
        ): List<PsiFile> {
            val manager = PsiManager.getInstance(context.project)
            return dir
                ?.children
                .orEmpty()
                .filter { it.extension == "tf" || it.extension == "tfvars" }
                .sortedBy { it.name }
                .mapNotNull { manager.findFile(it) }
        }

        private fun moduleFiles(
            file: PsiFile,
            module: String,
        ): List<PsiFile> {
            return Fmt
                .scope(file)
                .flatMap { member ->
                    val parsed = parsed(member)
                    val from = member.originalFile.virtualFile ?: return@flatMap emptyList()
                    parsed
                        .blocks
                        .filter { it.type == "module" && it.labels.lastOrNull()?.text == module }
                        .flatMap {
                            val dir = moduleDir(block = it, file = from, parsed = parsed)
                            folderFiles(file, dir)
                        }
                }
        }
    }

    override fun lexer(): FmtLexer {
        return HclLexer(this)
    }

    // An iterator is known by where it is declared: the name alone would join the `s` of two loops.
    private fun iteratorKey(iterator: HclIterator): LinkKey {
        return LinkKey("iter:${iterator.offset}.${iterator.name}")
    }

    /**
     * The keys of the object [owner] holds, at every depth: `cfg = { db = { port = 1 } }` declares `cfg.db` and
     * `cfg.db.port`.
     */
    private fun nestedKeys(
        parsed: HclFile,
        owner: HclAttribute,
        path: LinkKey,
    ): List<Decl> {
        return parsed
            .entries(owner)
            .flatMap {
                val key = LinkKey("$path.${it.name}")
                listOf(Decl(
                    TextRange.from(it.offset, it.name.length),
                    key,
                )) + nestedKeys(parsed, it, key)
            }
    }

    /** The structure of [file], parsed once per PSI change: resolving a module name reads every file of the folder. */
    private fun parsed(file: PsiFile): HclFile {
        return CachedValuesManager.getCachedValue(
            file,
            PARSED,
        ) { CachedValueProvider.Result.create(
            HclFile(file.text),
            PsiModificationTracker.MODIFICATION_COUNT,
        ) }
    }
}

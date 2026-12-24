package me.kevinlot.lite.proto

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.icons.AllIcons
import com.intellij.lang.ASTNode
import com.intellij.lang.Language
import com.intellij.lexer.FlexAdapter
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.PsiReference
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import javax.swing.Icon
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.incorrectOperation
import me.kevinlot.lite.proto.lexer._ProtoLexer
import me.kevinlot.lite.proto.parser.PbParser
import me.kevinlot.lite.proto.parser.PbTypes as E
import me.kevinlot.lite.proto.upstream.ProtoTokenTypes as T

private val BLANK = Regex("\\s")

private val IDENTIFIERS = TokenSet.create(T.IDENTIFIER_LITERAL)

enum class Kind {
    PACKAGE,
    TYPE,
    SERVICE,
    FIELD,
    ENUM_VALUE,
    METHOD,
    ONEOF,
}

data class Sym(
    val fullName: QualifiedName,
    val element: PsiElement,
    val kind: Kind,
)

/** message, enum, service, group, oneof, field, enum value, rpc: named by their identifier. */
class PbDefinition(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
), PsiNameIdentifierOwner {
    /** Full name: `package.Outer.Inner` (enum values are siblings of their enum, as in protoc). */
    val fullName: QualifiedName?
        get() = PbResolver.fullNameOf(this)

    override fun getName(): String? = nameIdentifier?.text

    override fun getNameIdentifier(): PsiElement? = node.findChildByType(T.IDENTIFIER_LITERAL)?.psi

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    override fun setName(name: String): PsiElement {
        (nameIdentifier?.node as? LeafElement)?.replaceWithText(name) ?: incorrectOperation("No name")
        return this
    }
}

class PbFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    PbLanguage,
    PbFileType,
    "Protocol Buffers file",
)

/** `import "a/b.proto"`: the file. */
class PbImportName(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    val path: LinkPath
        get() = LinkPath(text.trim().trim('"', '\''))

    override fun getReference(): PsiReference = PbImportReference(this)
}

class PbImportReference(
    element: PbImportName,
) : PsiPolyVariantReferenceBase<PbImportName>(
    element,
    TextRange(1, maxOf(1, element.textLength - 1)),
    true,
) {
    override fun handleElementRename(newElementName: String): PsiElement = element

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val file = PbResolver.importedFile(element.containingFile, element.path)
        return PsiElementResolveResult.createResults(listOfNotNull(file))
    }
}

class PbParserDefinition : LiteParserDefinition(
    comments = COMMENTS,
    element = ::createElement,
    file = ::PbFile,
    fileNode = FILE,
    lexer = { FlexAdapter(_ProtoLexer(null)) },
    parser = ::PbParser,
    strings = STRINGS,
) {
    companion object {
        val FILE = IFileElementType("LITE_PROTO_FILE", PbLanguage)
        val COMMENTS: TokenSet = TokenSet.create(T.LINE_COMMENT, T.BLOCK_COMMENT)
        val STRINGS: TokenSet = TokenSet.create(T.STRING_LITERAL)
        val DEFINITIONS = TokenSet.create(
            E.MESSAGE_DEFINITION,
            E.ENUM_DEFINITION,
            E.SERVICE_DEFINITION,
            E.GROUP_DEFINITION,
            E.ONEOF_DEFINITION,
            E.SIMPLE_FIELD,
            E.MAP_FIELD,
            E.ENUM_VALUE,
            E.SERVICE_METHOD,
            E.SERVICE_STREAM,
        )

        private fun createElement(node: ASTNode): PsiElement {
            return when (node.elementType) {
                in DEFINITIONS -> PbDefinition(node)
                E.SYMBOL_PATH -> PbSymbolPath(node)
                E.IMPORT_NAME -> PbImportName(node)
                else -> ASTWrapperPsiElement(node)
            }
        }
    }
}

/**
 * `a.b.C`: SymbolPath(SymbolPath(SymbolPath(a).b).C); each level refers to the symbol its path names (a package, a message…), the outermost
 * one to what its context expects (a type, an extension field).
 */
class PbSymbolPath(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    val nameElement: PsiElement?
        get() = node.getChildren(IDENTIFIERS).lastOrNull()?.psi

    val segments: List<String>
        get() = text.replace(BLANK, "").split('.').filter { it.isNotEmpty() }

    override fun getReference(): PsiReference? = nameElement?.let { PbSymbolReference(this) }
}

class PbSymbolReference(
    element: PbSymbolPath,
) : PsiPolyVariantReferenceBase<PbSymbolPath>(
    element,
    element.nameElement?.let { TextRange.from(it.startOffsetInParent, it.textLength) } ?: TextRange.EMPTY_RANGE,
) {
    override fun handleElementRename(newElementName: String): PsiElement {
        (element.nameElement?.node as? LeafElement)?.replaceWithText(newElementName)
        return element
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val targets = PbResolver.resolve(element)
        return PsiElementResolveResult.createResults(targets)
    }
}

object PbFileType : LiteFileType(
    PbLanguage,
    description = "Protocol Buffers file",
    displayName = "Protocol Buffers",
    extension = "proto",
    name = "Protocol Buffers (Lite)",
) {
    override fun getIcon(): Icon = AllIcons.FileTypes.Idl
}

object PbLanguage : Language(
    "LiteProto",
) {
    override fun getDisplayName() = "Protocol Buffers"

    private fun readResolve(): Any = PbLanguage
}

/**
 * protoc's rules: names are package-qualified, and `.a.b.C` is absolute. A relative name searches from the innermost scope out. The visible
 * symbols are those of the file and of the files it imports, transitively.
 */
object PbResolver {
    private val GUARD = RecursionGuard(16)
    private val OWN = Key.create<CachedValue<List<Sym>>>("lite.proto.own")
    private val TABLE = Key.create<CachedValue<Map<QualifiedName, List<Sym>>>>("lite.proto.table")
    private val FULL_NAMES = Key.create<CachedValue<Map<PsiElement, QualifiedName>>>("lite.proto.fullNames")
    private val TYPES = setOf(Kind.TYPE)
    private val AGGREGATES = setOf(Kind.PACKAGE, Kind.TYPE, Kind.SERVICE)
    private val ALL_KINDS = Kind
        .entries
        .toSet()
    private val FIELDS = setOf(Kind.FIELD)
    private val ENUM_VALUES = TokenSet.create(E.ENUM_VALUE)
    private val METHODS = TokenSet.create(E.SERVICE_METHOD, E.SERVICE_STREAM)
    val SCALARS = setOf(
        "double",
        "float",
        "int32",
        "int64",
        "uint32",
        "uint64",
        "sint32",
        "sint64",
        "fixed32",
        "fixed64",
        "sfixed32",
        "sfixed64",
        "bool",
        "string",
        "bytes",
    )

    fun fullNameOf(def: PbDefinition): QualifiedName? = fullNames(def.containingFile)[def]

    /** Imports are relative to a proto root: the file's folder or one of its parents, up to the content root. */
    fun importedFile(
        from: PsiFile,
        path: LinkPath,
    ): PsiFile? {
        val vf = from.originalFile.virtualFile ?: return null
        val psiManager = PsiManager.getInstance(from.project)
        val root = ProjectFileIndex
            .getInstance(from.project)
            .getContentRootForFile(vf)
        var dir = vf.parent
        while (dir != null) {
            dir
                .findFileByRelativePath(path.value)
                ?.let { return psiManager.findFile(it) }
            if (dir == root) break
            dir = dir.parent
        }
        // well-known types bundled with the plugin (google/protobuf/timestamp.proto…)
        return PbResolver::class
            .java
            .getResource("/include/$path")
            ?.let(VfsUtil::findFileByURL)
            ?.let(psiManager::findFile)
    }

    /** Symbols declared by [file] itself. */
    fun ownSymbols(file: PsiFile): List<Sym> {
        return CachedValuesManager.getCachedValue(
            file,
            OWN,
        ) {
            val out = mutableListOf<Sym>()
            val packageName = packageNameOf(file)
            // `a.b.c` gives the packages `a`, `a.b` and `a.b.c`, one for each PackageName level.
            // Each package points to the last segment of its level.
            generateSequence(packageName) { it.firstChildNode }
                .takeWhile { it.elementType == E.PACKAGE_NAME }
                .forEach {
                    val name = it
                        .text
                        .replace(BLANK, "")
                    val lastSegment = PsiTreeUtil.getDeepestLast(it.psi)
                    out += Sym(QualifiedName(name), lastSegment, Kind.PACKAGE)
                }
            val pkg = packageOf(file)
            collectSymbols(file.node, pkg, out)
            CachedValueProvider.Result.create(out.toList(), PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    fun resolve(path: PbSymbolPath): List<PsiElement> {
        return GUARD.run(
            emptyList(),
        ) {
            val segments = path.segments
            if (segments.isEmpty()) return@run emptyList()
            val file = path.containingFile
            val table = table(file)
            // what the outermost path of this name must be
            var top: PsiElement = path
            while (top.parent is PbSymbolPath) top = top.parent
            val holder = top.parent?.node?.elementType
            val kinds = when {
                top != path -> AGGREGATES
                holder == E.TYPE_NAME || holder == E.MESSAGE_TYPE_NAME -> TYPES
                holder == E.EXTENSION_NAME -> FIELDS
                else -> ALL_KINDS
            }
            val absolute = generateSequence(top.prevSibling) { it.prevSibling }.firstOrNull { it.text.isNotBlank() }?.text == "."
            val target = segments.joinToString(".")
            val candidate = if (absolute) {
                QualifiedName(target)
            } else {
                // The innermost scope that knows the first component decides. As protoc, skip a scope whose symbol has the wrong
                // kind: a field before a dot, or a field where a type is expected.
                val first = if (segments.size > 1) AGGREGATES else kinds
                val head = segments.first()
                val scope = scopeOf(path)
                enclosingScopes(scope)
                    .firstOrNull { s ->
                        val headName = s.child(head)
                        table[headName]?.any { it.kind in first } == true
                    }
                    ?.let { it.child(target) }
            }
            candidate
                ?.let { table[it] }
                .orEmpty()
                .filter { it.kind in kinds }
                .map { it.element }
                .distinct()
        }
    }

    fun table(file: PsiFile): Map<QualifiedName, List<Sym>> {
        return CachedValuesManager.getCachedValue(
            file,
            TABLE,
        ) {
            val symbolsByName = visibleFiles(file)
                .flatMap { ownSymbols(it) }
                .groupBy { it.fullName }
            CachedValueProvider.Result.create(symbolsByName, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    /** The file and every file it imports, transitively. */
    fun visibleFiles(file: PsiFile): List<PsiFile> {
        val seen = LinkedHashSet<PsiFile>()

        fun visit(
            f: PsiFile,
            depth: Int,
        ) {
            if (!seen.add(f) || depth > 12) return
            PsiTreeUtil
                .findChildrenOfType(f, PbImportName::class.java)
                .forEach { i -> importedFile(f, i.path)?.let { visit(it, depth + 1) } }
        }
        visit(file, 0)
        return seen.toList()
    }

    private fun collectSymbols(
        node: ASTNode,
        scope: PackageName,
        out: MutableList<Sym>,
    ) {
        for (c in node.getChildren(null)) {
            val def = c.psi as? PbDefinition
            val name = def?.name
            when (c.elementType) {
                E.MESSAGE_DEFINITION,
                E.GROUP_DEFINITION -> {
                    if (name == null) continue
                    val full = scope.child(name)
                    out += Sym(full, def, Kind.TYPE)
                    if (c.elementType == E.GROUP_DEFINITION) {
                        val fieldName = name.lowercase()
                        val field = scope.child(fieldName)
                        out += Sym(field, def, Kind.FIELD)
                    }
                    c
                        .findChildByType(E.MESSAGE_BODY)
                        ?.let { collectSymbols(it, full.asPackage(), out) }
                }
                E.ENUM_DEFINITION -> {
                    if (name == null) continue
                    val full = scope.child(name)
                    out += Sym(full, def, Kind.TYPE)
                    c
                        .findChildByType(E.ENUM_BODY)
                        ?.getChildren(ENUM_VALUES)
                        ?.forEach { v ->
                            val valueName = (v.psi as PbDefinition).name ?: return@forEach
                            val value = scope.child(valueName)
                            out += Sym(value, v.psi, Kind.ENUM_VALUE)
                        }
                }
                E.SERVICE_DEFINITION -> {
                    if (name == null) continue
                    val full = scope.child(name)
                    out += Sym(full, def, Kind.SERVICE)
                    c
                        .findChildByType(E.SERVICE_BODY)
                        ?.getChildren(METHODS)
                        ?.forEach { m ->
                            val methodName = (m.psi as PbDefinition).name ?: return@forEach
                            val method = full
                                .asPackage()
                                .child(methodName)
                            out += Sym(method, m.psi, Kind.METHOD)
                        }
                }
                E.SIMPLE_FIELD,
                E.MAP_FIELD -> {
                    if (name == null) continue
                    val full = scope.child(name)
                    out += Sym(full, def, Kind.FIELD)
                }
                E.ONEOF_DEFINITION -> {
                    if (name != null) {
                        val full = scope.child(name)
                        out += Sym(full, def, Kind.ONEOF)
                    }
                    c
                        .findChildByType(E.ONEOF_BODY)
                        ?.let { collectSymbols(it, scope, out) }
                }
                // fields of `extend Foo { … }` are declared in the enclosing scope
                E.EXTEND_DEFINITION -> c.findChildByType(E.EXTEND_BODY)?.let { collectSymbols(it, scope, out) }
                E.MESSAGE_BODY,
                E.ONEOF_BODY -> collectSymbols(c, scope, out)
            }
        }
    }

    /** `a.b.c`, `a.b`, `a`, then the root scope. */
    private fun enclosingScopes(scope: PackageName): Sequence<PackageName> {
        return generateSequence(scope) { inner -> inner.takeIf { !it.isRoot }?.asQualifiedName()?.owner }
    }

    /** The first full name of each symbol of [file] (a group is a type, then a field). */
    private fun fullNames(file: PsiFile): Map<PsiElement, QualifiedName> {
        return CachedValuesManager.getCachedValue(
            file,
            FULL_NAMES,
        ) {
            val names = ownSymbols(file)
                .distinctBy { it.element }
                .associate { it.element to it.fullName }
            CachedValueProvider.Result.create(names, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    private fun packageNameOf(file: PsiFile): ASTNode? = file.node.findChildByType(E.PACKAGE_STATEMENT)?.findChildByType(E.PACKAGE_NAME)

    private fun packageOf(file: PsiFile) = PackageName(packageNameOf(file)?.text?.replace(BLANK, "").orEmpty())

    /** `pkg.Outer.Inner` for an element inside `message Inner` inside `message Outer`. */
    private fun scopeOf(e: PsiElement): PackageName {
        val enclosing = generateSequence(e.parent) { it.parent }
            .takeWhile { it !is PsiFile }
            .firstOrNull { it.node.elementType == E.MESSAGE_DEFINITION || it.node.elementType == E.GROUP_DEFINITION } as? PbDefinition
        return enclosing
            ?.fullName
            ?.asPackage()
            ?: packageOf(e.containingFile)
    }
}

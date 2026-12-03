package me.kevinlot.lite.shell

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.IncorrectOperationException
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.shell.upstream.ShTypes as T

/**
 * The Shell tree: the nodes are generic ([ShElement]); declarations ([ShFunction], [ShVarDecl]) and references
 * ([ShVarRef], [ShLiteral], [ShParamExpansion], [ShInclude], [ShHeredoc]) get a class, chosen from the element type by
 * [create]. Whether a node declares a variable can depend on its command (`local x`, `read x`): see [ShVarDecl].
 */
object ShPsi {
    fun create(node: ASTNode): PsiElement = when (node.elementType) {
        T.FUNCTION_DEFINITION -> ShFunction(node)
        T.ASSIGNMENT_COMMAND, T.ASSIGNMENT_EXPRESSION, T.FOR_CLAUSE, T.SELECT_COMMAND -> ShVarDecl(node)
        T.LITERAL -> ShLiteral(node)
        T.SHELL_PARAMETER_EXPANSION -> ShParamExpansion(node)
        T.VARIABLE, T.LITERAL_EXPRESSION -> ShVarRef(node)
        T.INCLUDE_COMMAND -> ShInclude(node)
        T.HEREDOC -> ShHeredoc(node)
        else -> ShElement(node)
    }

    /** A variable name: `[A-Za-z_][A-Za-z0-9_]*`. */
    val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

    fun startsName(text: String) = text.firstOrNull()?.let { it.isLetter() || it == '_' } == true

    fun baseName(text: String) = text.takeWhile { it.isLetterOrDigit() || it == '_' }

    /** Replaces the [range] of leaf [token] with [name]: a rename inside one token (`$x`, `arr[@]`, a heredoc line). */
    fun rename(
        token: PsiElement,
        range: TextRange,
        name: String,
    ) {
        val leaf = token.node as? LeafElement ?: throw IncorrectOperationException("not a token")
        leaf.replaceWithText(range.replace(token.text, name))
    }
}

open class ShElement(
    node: ASTNode,
) : ASTWrapperPsiElement(node)

private fun PsiElement.child(type: IElementType): PsiElement? = node.findChildByType(type)?.psi

/** The only token of a node such as `LITERAL(word)`, when it is a [type]. */
private fun PsiElement.soleToken(type: IElementType): PsiElement? = firstChild?.takeIf { it === lastChild && it.isA(type) }

/** `name() { … }` / `function name { … }`. */
class ShFunction(
    node: ASTNode,
) : ShElement(node),
    PsiNameIdentifierOwner {
    override fun getNameIdentifier(): PsiElement? = child(T.WORD)

    override fun getName(): String? = nameIdentifier?.text

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    override fun setName(name: String): PsiElement {
        val id = nameIdentifier ?: throw IncorrectOperationException("No name")
        ShPsi.rename(id, TextRange(0, id.textLength), name)
        return this
    }
}

/**
 * A variable set here: `NAME=…` (also after `local`, `export`…), `(( NAME = … ))`, `for NAME in`, `select NAME`, and,
 * for the subclasses, `local NAME`, `read NAME` ([ShLiteral]) and `${NAME:=…}` ([ShParamExpansion]). A node of these
 * types that sets nothing (`(( a[i] = 1 ))`) has no [nameToken] and is not a declaration.
 */
open class ShVarDecl(
    node: ASTNode,
) : ShElement(node),
    PsiNameIdentifierOwner {
    /** The token holding the name; the name may be only its start (`arr[@]`). */
    open val nameToken: PsiElement?
        get() = when (node.elementType) {
            T.ASSIGNMENT_COMMAND -> firstChild?.takeIf { it.isA(T.LITERAL) && ShCommands.assigns(this) }?.soleToken(T.WORD)
            T.ASSIGNMENT_EXPRESSION -> firstChild?.takeIf { it.isA(T.LITERAL_EXPRESSION) }?.soleToken(T.WORD)
            T.FOR_CLAUSE, T.SELECT_COMMAND -> child(T.WORD)
            else -> null
        }
            ?.takeIf { ShPsi.startsName(it.text) }

    val isDeclaration: Boolean get() = nameToken != null

    private val nameRange: TextRange? get() = nameToken?.let { TextRange(0, ShPsi.baseName(it.text).length) }

    override fun getNameIdentifier(): PsiElement? = nameToken

    override fun getName(): String? = nameToken?.text?.let(ShPsi::baseName)

    override fun getTextOffset(): Int = nameToken?.textOffset ?: super.getTextOffset()

    override fun setName(name: String): PsiElement {
        val t = nameToken ?: throw IncorrectOperationException("No name")
        ShPsi.rename(t, nameRange!!, name)
        return this
    }

    /** `local`/`declare`/`typeset` inside a function (without `-g`): only visible there. */
    val isLocal: Boolean get() = localFunction != null

    /** The function this variable is local to. */
    internal val localFunction: ShFunction?
        get() {
            val command = ShCommands.enclosingCommand(this) ?: return null
            if (ShCommands.name(command) !in LOCAL_BUILTINS) return null
            if (command.children.any { it.isA(T.LITERAL) && it.text == "-g" }) return null
            return PsiTreeUtil.getParentOfType(this, ShFunction::class.java)
        }

    override fun getUseScope(): SearchScope = localFunction?.let { LocalSearchScope(it) } ?: super.getUseScope()

    /** A later assignment (`COUNT=2`) refers to the declaring one (`COUNT=1`, `local COUNT`). */
    override fun getReference(): PsiReference? {
        val t = nameToken ?: return null
        val n = name ?: return null
        if (ShResolver.variable(n, this).let { it == null || it == this }) return null
        return ShReassignReference(this, nameRange!!.shiftRight(t.textRange.startOffset - textRange.startOffset))
    }

    private companion object {
        val LOCAL_BUILTINS = setOf("local", "declare", "typeset", "integer", "float")
    }
}

/**
 * A word: the name of a command (a reference to a function), a variable set by its command (`local x`, `read -r x`,
 * `printf -v x`), or a plain argument.
 */
class ShLiteral(
    node: ASTNode,
) : ShVarDecl(node) {
    override val nameToken: PsiElement?
        get() = soleToken(T.WORD)?.takeIf { ShPsi.NAME.matches(it.text) && ShCommands.declares(this) }

    /** The word naming a command: `greet` in `greet a b` and `LANG=C greet`. */
    val commandToken: PsiElement?
        get() {
            val named = parent.isA(T.GENERIC_COMMAND_DIRECTIVE) || (parent.isA(T.SIMPLE_COMMAND) && ShCommands.nameElement(parent) === this)
            // `-S` in `[[ ! -S f ]]` is read as a command: an option is never a function
            return if (named) soleToken(T.WORD)?.takeUnless { it.text.startsWith("-") } else null
        }

    override fun getReference(): PsiReference? {
        if (commandToken != null) return ShFunctionReference(this)
        return super.getReference()
    }
}

/** `${NAME…}`: a reference to NAME, or its declaration for `${NAME:=…}` / `${NAME=…}`. */
class ShParamExpansion(
    node: ASTNode,
) : ShVarDecl(node) {
    /** The word after `{` (and after `#` or `!`): `NAME` in `${NAME:-x}`, `arr[@]` in `${#arr[@]}`. */
    val word: PsiElement?
        get() {
            var c = firstChild?.nextSibling
            if (c.isA(T.PARAM_SEPARATOR) && c!!.text in PREFIXES) c = c.nextSibling
            return c?.takeIf { it.isA(T.WORD) && ShPsi.startsName(it.text) }
        }

    override val nameToken: PsiElement?
        get() {
            val w = word ?: return null
            val separator = w.nextSibling?.takeIf { it.isA(T.PARAM_SEPARATOR) } ?: return null
            return w.takeIf { separator.text in ASSIGNING && firstChild?.nextSibling === w }
        }

    override fun getReference(): PsiReference? {
        if (isDeclaration) return super.getReference()
        val w = word ?: return null
        return ShVarReference(this, w, TextRange(0, ShPsi.baseName(w.text).length))
    }

    private companion object {
        val PREFIXES = setOf("#", "!")
        val ASSIGNING = setOf(":=", "=")
    }
}

/** `$NAME`, and `NAME` in `$(( … ))`. */
class ShVarRef(
    node: ASTNode,
) : ShElement(node) {
    private val token: PsiElement? get() = soleToken(T.VAR) ?: soleToken(T.WORD)

    override fun getReference(): PsiReference? {
        val t = token ?: return null
        // the variable set by `(( x = … ))` is that declaration's own name
        if (parent.isA(T.ASSIGNMENT_EXPRESSION) && parent.firstChild === this) return null
        val start = if (t.isA(T.VAR)) 1 else 0
        if (!ShPsi.NAME.matches(t.text.substring(start))) return null // $1, $@, $?, a.b
        return ShVarReference(this, t, TextRange(start, t.textLength))
    }
}

/** `source lib.sh`, `. "$(dirname "$0")/lib.sh"`. */
class ShInclude(
    node: ASTNode,
) : ShElement(node) {
    /** The path argument. */
    val path: PsiElement?
        get() = child(T.INCLUDE_DIRECTIVE)?.nextSibling?.let {
            generateSequence(it) { s -> s.nextSibling }.firstOrNull { s ->
                s !is PsiWhiteSpace
            }
        }

    override fun getReference(): PsiReference? = path?.let { ShSourceReference(this, it.textRangeInParent) }

    /** The literal tail of the path: what follows the last expansion (`$DIR/lib.sh` → `lib.sh` next to the script). */
    val relativePath: String?
        get() {
            val p = path ?: return null
            val sb = StringBuilder()
            var dynamic = false

            fun visit(e: PsiElement) {
                when (e.node.elementType) {
                    T.WORD, T.STRING_CONTENT, T.INT -> sb.append(e.text)
                    T.RAW_STRING -> sb.append(e.text.trim('\''))
                    T.VARIABLE, T.SHELL_PARAMETER_EXPANSION, T.SUBSHELL_COMMAND, T.COMMAND_SUBSTITUTION_COMMAND -> {
                        dynamic = true
                        sb.clear()
                    }
                    else -> generateSequence(e.firstChild) { it.nextSibling }.forEach(::visit)
                }
            }
            visit(p)
            val text = sb.toString()
            if (text.isEmpty()) return null
            return if (dynamic) text.removePrefix("/") else text
        }
}

/** `<<EOF … EOF`: the `$NAME` and `${NAME}` of its body, unless the marker is quoted (`<<'EOF'`, `<<\EOF`). */
class ShHeredoc(
    node: ASTNode,
) : ShElement(node) {
    override fun getReferences(): Array<PsiReference> {
        return variables()
            .map { (line, m) -> ShVarReference(this, line, (m.groups[1] ?: m.groups[2])!!.range.let { TextRange(it.first, it.last + 1) }) }
            .toTypedArray()
    }

    override fun getReference(): PsiReference? = references.firstOrNull()

    /** Where the body expands a variable (`$NAME`, `${NAME}`, from the `$` to the brace that closes it), for its colors. */
    fun expansions(): List<TextRange> {
        return variables().map { (line, m) ->
            TextRange(m.range.first, m.range.last + 1).shiftRight(line.textRange.startOffset)
        }
    }

    /** Each `$NAME` / `${NAME}` of the body with the line holding it; none when the marker is quoted. */
    private fun variables(): List<Pair<PsiElement, MatchResult>> {
        val marker = child(T.HEREDOC_MARKER_START)?.text ?: return emptyList()
        if (marker.any { it in QUOTES }) return emptyList()
        return generateSequence(firstChild) { it.nextSibling }
            .filter { it.isA(T.HEREDOC_CONTENT) }
            .flatMap { line -> VAR.findAll(line.text).map { line to it } }
            .toList()
    }

    private companion object {
        val VAR = Regex("""(?<!\\)\$(?:\{([A-Za-z_][A-Za-z0-9_]*)\}?|([A-Za-z_][A-Za-z0-9_]*))""")

        /** A marker quoted in any way (`'EOF'`, `"EOF"`, `\EOF`) keeps the body literal. */
        const val QUOTES = "'\"\\"
    }
}

/** What a command does to its arguments: which ones are variable names it sets. */
object ShCommands {
    private val DECLARE_BUILTINS = setOf("local", "declare", "typeset", "export", "readonly", "integer", "float")

    /** Options taking a value, which is then not a variable name: `read -p prompt NAME`. */
    private val VALUE_OPTIONS = mapOf("read" to "pdntu", "mapfile" to "dnOsuCc", "readarray" to "dnOsuCc")
    private val NAME_BUILTINS = DECLARE_BUILTINS + VALUE_OPTIONS.keys

    /** The simple command [e] is an argument of (directly, or as `NAME=…` of `local NAME=…`). */
    fun enclosingCommand(e: PsiElement): PsiElement? {
        var p = e.parent
        if (p.isA(T.SIMPLE_COMMAND_ELEMENT)) p = p.parent
        return p?.takeIf { it.isA(T.SIMPLE_COMMAND) }
    }

    /** The word naming [command], after its assignments: `local` in `local x=1`, `read` in `IFS=, read a`. */
    fun nameElement(command: PsiElement): PsiElement? {
        val first = command.firstChild ?: return null
        if (first.isA(T.GENERIC_COMMAND_DIRECTIVE)) return first.firstChild
        return generateSequence(first) { it.nextSibling }.firstOrNull { it.isA(T.LITERAL) }
    }

    fun name(command: PsiElement): String? = nameElement(command)?.text

    /** Whether `NAME=…` sets NAME: alone or before a command (`IFS=, read`), or after `local`, `export`…, not `echo`. */
    fun assigns(assignment: PsiElement): Boolean {
        val command = enclosingCommand(assignment) ?: return true
        val name = nameElement(command) ?: return true
        if (assignment.textRange.startOffset < name.textRange.startOffset) return true
        return name.text in DECLARE_BUILTINS
    }

    /** Whether the bare word [literal] is a variable its command sets. */
    fun declares(literal: PsiElement): Boolean {
        val command = enclosingCommand(literal)?.takeIf { literal.parent === it } ?: return false
        val nameElement = nameElement(command)?.takeIf { it !== literal } ?: return false
        val name = nameElement.text
        if (name != "getopts" && name != "printf" && name !in NAME_BUILTINS) return false
        if (adjacent(literal.nextSibling)) return false // `x$y`: one word, not a name
        val commandWord = if (nameElement.parent === command) nameElement else nameElement.parent
        val before = generateSequence(literal.prevSibling) { it.prevSibling }
            .takeWhile { it !== commandWord }
            .filter { it !is PsiWhiteSpace }
            .toList()
        val first = before.isEmpty()
        val option = before.firstOrNull()?.takeIf { it.isA(T.LITERAL) && it.text.startsWith("-") }?.text
        return when (name) {
            "getopts" -> !first
            "printf" -> option == "-v"
            else -> option == null || option.last() !in VALUE_OPTIONS[name].orEmpty()
        }
    }

    /** [next] continues the previous word (no blank between them). */
    private fun adjacent(next: PsiElement?): Boolean {
        if (next == null || next is PsiWhiteSpace) return false
        return next.text.firstOrNull()?.let { it !in "<>&|;" } ?: false
    }
}

// ---------------------------------------------------------------- references

/** A reference to a variable, on [range] of [element]; [token] holds its name (a `$x`, a word, a heredoc line). */
class ShVarReference(
    element: PsiElement,
    private val token: PsiElement,
    range: TextRange,
) : PsiPolyVariantReferenceBase<PsiElement>(element, range.shiftRight(offsetIn(element, token))) {
    private val inToken: TextRange = range

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return PsiElementResolveResult.createResults(listOfNotNull(ShResolver.variable(value, element)))
    }

    override fun handleElementRename(newElementName: String): PsiElement {
        ShPsi.rename(token, inToken, newElementName)
        return element
    }

    private companion object {
        fun offsetIn(
            element: PsiElement,
            token: PsiElement,
        ): Int = token.textRange.startOffset - element.textRange.startOffset
    }
}

class ShFunctionReference(
    element: ShLiteral,
) : PsiPolyVariantReferenceBase<ShLiteral>(element, TextRange(0, element.textLength)) {
    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return PsiElementResolveResult.createResults(listOfNotNull(ShResolver.function(element.text, element.containingFile)))
    }

    override fun handleElementRename(newElementName: String): PsiElement {
        element.commandToken?.let { ShPsi.rename(it, TextRange(0, it.textLength), newElementName) }
        return element
    }
}

class ShReassignReference(
    element: ShVarDecl,
    range: TextRange,
) : PsiPolyVariantReferenceBase<ShVarDecl>(element, range) {
    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return PsiElementResolveResult.createResults(
            listOfNotNull(element.name?.let { ShResolver.variable(it, element) }?.takeIf { it != element }),
        )
    }

    override fun handleElementRename(newElementName: String): PsiElement = element.setName(newElementName)
}

class ShSourceReference(
    element: ShInclude,
    range: TextRange,
) : PsiPolyVariantReferenceBase<ShInclude>(element, range, true) {
    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return PsiElementResolveResult.createResults(listOfNotNull(ShResolver.sourced(element)))
    }

    override fun handleElementRename(newElementName: String): PsiElement = element
}

// ---------------------------------------------------------------- resolution

/**
 * Functions: this script, then the scripts it sources (transitively). Variables: a `local` of the enclosing
 * function, else the first assignment of the script, else of a sourced script. Nothing else is searched:
 * environment variables and external commands stay unresolved.
 */
object ShResolver {
    private val FUNCTIONS = Key.create<CachedValue<Map<String, ShFunction>>>("lite.sh.functions")
    private val GLOBALS = Key.create<CachedValue<Map<String, ShVarDecl>>>("lite.sh.globals")
    private val LOCALS = Key.create<CachedValue<Map<String, ShVarDecl>>>("lite.sh.locals")
    private val SOURCED = Key.create<CachedValue<List<PsiFile>>>("lite.sh.sourced")

    private fun <T> cached(
        holder: PsiElement,
        key: Key<CachedValue<T>>,
        compute: () -> T,
    ): T {
        return CachedValuesManager.getCachedValue(
            holder,
            key,
        ) {
            CachedValueProvider.Result.create(compute(), PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    fun function(
        name: String,
        file: PsiFile,
    ): ShFunction? = withSourced(file).firstNotNullOfOrNull { functions(it)[name] }

    fun variable(
        name: String,
        place: PsiElement,
    ): ShVarDecl? {
        val enclosing = generateSequence(enclosingFunction(place)) { enclosingFunction(it) }
        enclosing.firstNotNullOfOrNull { locals(it)[name] }?.let { return it }
        val file = place.containingFile ?: return null
        return globals(file)[name] ?: sourcedFiles(file).firstNotNullOfOrNull { globals(it)[name] }
    }

    private fun enclosingFunction(e: PsiElement): ShFunction? = PsiTreeUtil.getParentOfType(e, ShFunction::class.java)

    /** [file], then the scripts it sources, depth first; a script sourced twice (or in a cycle) comes once. */
    private fun withSourced(file: PsiFile): Sequence<PsiFile> {
        return sequence {
            val seen = HashSet<PsiFile>()
            val pending = ArrayDeque(listOf(file))
            while (pending.isNotEmpty()) {
                val script = pending.removeLast()
                if (!seen.add(script)) continue
                yield(script)
                pending.addAll(sourcedFiles(script).asReversed())
            }
        }
    }

    private fun declarations(root: PsiElement): List<ShVarDecl> {
        return PsiTreeUtil.findChildrenOfType(root, ShVarDecl::class.java).filter { it.isDeclaration }
    }

    /** Variables local to [function] by name (the first declaration wins). */
    private fun locals(function: ShFunction): Map<String, ShVarDecl> {
        return cached(
            function,
            LOCALS,
        ) {
            declarations(function).filter { it.localFunction == function }.distinctBy { it.name }.associateBy { it.name.orEmpty() }
        }
    }

    /** Functions of a script by name (the first definition wins). */
    private fun functions(file: PsiFile): Map<String, ShFunction> {
        return cached(
            file,
            FUNCTIONS,
        ) {
            val out = LinkedHashMap<String, ShFunction>()
            PsiTreeUtil.findChildrenOfType(file, ShFunction::class.java).forEach { f -> f.name?.let { out.putIfAbsent(it, f) } }
            out
        }
    }

    private fun globals(file: PsiFile): Map<String, ShVarDecl> {
        return cached(
            file,
            GLOBALS,
        ) {
            val out = LinkedHashMap<String, ShVarDecl>()
            declarations(file).forEach { d -> if (!d.isLocal) d.name?.let { out.putIfAbsent(it, d) } }
            out
        }
    }

    private fun sourcedFiles(file: PsiFile): List<PsiFile> {
        return cached(
            file,
            SOURCED,
        ) {
            PsiTreeUtil.findChildrenOfType(file, ShInclude::class.java).mapNotNull { sourced(it) }.distinct().filter { it != file }
        }
    }

    /** The script a `source` designates: relative to the script's folder, or absolute, or under `~`. */
    fun sourced(include: ShInclude): PsiFile? {
        val rel = include.relativePath ?: return null
        val vf = include.containingFile.originalFile.virtualFile ?: return null
        val target = when {
            rel.startsWith("~/") -> vf.fileSystem.findFileByPath(System.getProperty("user.home") + rel.substring(1))
            rel.startsWith("/") -> vf.fileSystem.findFileByPath(rel)
            else -> vf.parent?.findFileByRelativePath(rel)
        }
            ?.takeUnless { it.isDirectory }
        ?:
        return null
        return PsiManager.getInstance(include.project).findFile(target)
    }
}

/** Token sets of the imported lexer, as Lite reads them. */
object ShTokenSets {
    val KEYWORDS: TokenSet = TokenSet.orSet(
        me.kevinlot.lite.shell.upstream.ShTokenTypes.HUMAN_READABLE_KEYWORDS,
        TokenSet.create(T.LET, T.EVAL),
    )
    val STRINGS: TokenSet = TokenSet.create(T.STRING_CONTENT, T.RAW_STRING, T.HEREDOC_CONTENT)
    val NAMES: TokenSet = TokenSet.create(T.WORD, T.VAR)
}

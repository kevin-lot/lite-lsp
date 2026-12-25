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
import com.intellij.psi.PsiNamedElement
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
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.incorrectOperation
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.shell.upstream.ShTokenTypes
import me.kevinlot.lite.shell.upstream.ShTypes as T

open class ShElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
)

/**
 * A variable set here: `NAME=…`, `(( NAME = … ))`, `for NAME`, `select NAME`; subclasses add `local`, `read`, `${NAME:=…}`. A node that
 * sets nothing (`(( a[i] = 1 ))`) has no [nameToken] and is not a declaration.
 */
open class ShVarDecl(
    node: ASTNode,
) : ShElement(
    node,
), PsiNameIdentifierOwner {
    private companion object {
        val LOCAL_BUILTINS = setOf("local", "declare", "typeset", "integer", "float")
    }

    val isDeclaration: Boolean
        get() = nameToken != null

    /** `local`/`declare`/`typeset` inside a function (without `-g`): only visible there. */
    val isLocal: Boolean
        get() = localFunction != null

    /** The token holding the name; the name may be only its start (`arr[@]`). */
    open val nameToken: PsiElement?
        get() {
            return when (node.elementType) {
                T.ASSIGNMENT_COMMAND -> firstChild?.takeIf { it.isA(T.LITERAL) && ShCommands.assigns(this) }?.soleToken(T.WORD)
                T.ASSIGNMENT_EXPRESSION -> firstChild?.takeIf { it.isA(T.LITERAL_EXPRESSION) }?.soleToken(T.WORD)
                T.FOR_CLAUSE,
                T.SELECT_COMMAND -> child(T.WORD)
                else -> null
            }?.takeIf { ShPsi.startsName(it.text) }
        }

    /** The function this variable is local to. */
    internal val localFunction: ShFunction?
        get() {
            val command = ShCommands.enclosingCommand(this) ?: return null
            val commandName = ShCommands.name(command)
            if (commandName !in LOCAL_BUILTINS) return null
            if (command.children.any { it.isA(T.LITERAL) && it.text == "-g" }) return null
            return PsiTreeUtil.getParentOfType(this, ShFunction::class.java)
        }

    override fun getName(): String? = nameToken?.text?.let(ShPsi::baseName)

    override fun getNameIdentifier(): PsiElement? = nameToken

    /** A later assignment (`COUNT=2`) refers to the declaring one (`COUNT=1`, `local COUNT`). */
    override fun getReference(): PsiReference? {
        val t = nameToken ?: return null
        val n = name ?: return null
        if (ShResolver.variable(n, this).let { it == null || it == this }) return null
        val offset = t.textRange.startOffset - textRange.startOffset
        val range = nameRange(t).shiftRight(offset)
        return ShReassignReference(this, range)
    }

    override fun getTextOffset(): Int = nameToken?.textOffset ?: super.getTextOffset()

    override fun getUseScope(): SearchScope = localFunction?.let { LocalSearchScope(it) } ?: super.getUseScope()

    override fun setName(name: String): PsiElement {
        val t = nameToken ?: incorrectOperation("No name")
        val range = nameRange(t)
        ShPsi.rename(t, range, name)
        return this
    }

    /** The name in [token], without an index or a suffix (`arr` of `arr[@]`). */
    protected fun nameRange(token: PsiElement): TextRange {
        val nameLength = ShPsi
            .baseName(token.text)
            .length
        return TextRange(0, nameLength)
    }
}

/** `name() { … }` / `function name { … }`. */
class ShFunction(
    node: ASTNode,
) : ShElement(
    node,
), PsiNameIdentifierOwner {
    override fun getName(): String? = nameIdentifier?.text

    override fun getNameIdentifier(): PsiElement? = child(T.WORD)

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    override fun setName(name: String): PsiElement {
        val id = nameIdentifier ?: incorrectOperation("No name")
        ShPsi.rename(id, TextRange(0, id.textLength), name)
        return this
    }
}

class ShFunctionReference(
    element: ShLiteral,
) : PsiPolyVariantReferenceBase<ShLiteral>(
    element,
    TextRange(0, element.textLength),
) {
    override fun handleElementRename(newElementName: String): PsiElement {
        element
            .commandToken
            ?.let { ShPsi.rename(it, TextRange(0, it.textLength), newElementName) }
        return element
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val function = ShResolver.function(element.text, element.containingFile)
        return PsiElementResolveResult.createResults(listOfNotNull(function))
    }
}

/** `<<EOF … EOF`: the `$NAME` and `${NAME}` of its body, unless the marker is quoted (`<<'EOF'`, `<<\EOF`). */
class ShHeredoc(
    node: ASTNode,
) : ShElement(
    node,
) {
    private companion object {
        /** A marker quoted in any way (`'EOF'`, `"EOF"`, `\EOF`) keeps the body literal. */
        const val QUOTES = "'\"\\"

        val VAR = Regex("""(?<!\\)\$(?:\{([A-Za-z_][A-Za-z0-9_]*)\}?|([A-Za-z_][A-Za-z0-9_]*))""")
    }

    /** Where the body expands a variable (`$NAME`, `${NAME}`, from the `$` to the brace that closes it), for its colors. */
    fun expansions(): List<TextRange> {
        return variables().map { (line, m) -> TextRange(m.range.first, m.range.last + 1).shiftRight(line.textRange.startOffset) }
    }

    override fun getReference(): PsiReference? = references.firstOrNull()

    override fun getReferences(): Array<PsiReference> {
        return variables()
            .map { (line, m) ->
                val name = m.groups[1] ?: m.groups[2] ?: error("the name is in no group of ${m.value}")
                ShVarReference(this, line, TextRange(name.range.first, name.range.last + 1))
            }
            .toTypedArray()
    }

    /** Each `$NAME` / `${NAME}` of the body with the line holding it; none when the marker is quoted. */
    private fun variables(): List<Expansion> {
        val marker = child(T.HEREDOC_MARKER_START)?.text ?: return emptyList()
        if (marker.any { it in QUOTES }) return emptyList()
        return generateSequence(firstChild) { it.nextSibling }
            .filter { it.isA(T.HEREDOC_CONTENT) }
            .flatMap { line -> VAR.findAll(line.text).map { Expansion(line, it) } }
            .toList()
    }

    /** The [variable] that the [line] of the body expands. */
    private data class Expansion(
        val line: PsiElement,
        val variable: MatchResult,
    )
}

/** `source lib.sh`, `. "$(dirname "$0")/lib.sh"`. */
class ShInclude(
    node: ASTNode,
) : ShElement(
    node,
) {
    /** The path argument. */
    val path: PsiElement?
        get() {
            val directive = child(T.INCLUDE_DIRECTIVE)
            return PsiTreeUtil.skipWhitespacesForward(directive)
        }

    /** The literal tail of the path: what follows the last expansion (`$DIR/lib.sh` → `lib.sh` next to the script). */
    val relativePath: LinkPath?
        get() {
            val p = path ?: return null
            val sb = StringBuilder()
            var dynamic = false

            fun visit(e: PsiElement) {
                when (e.node.elementType) {
                    T.WORD,
                    T.STRING_CONTENT,
                    T.INT -> sb.append(e.text)
                    T.RAW_STRING -> {
                        val unquoted = e
                            .text
                            .trim('\'')
                        sb.append(unquoted)
                    }
                    T.VARIABLE,
                    T.SHELL_PARAMETER_EXPANSION,
                    T.SUBSHELL_COMMAND,
                    T.COMMAND_SUBSTITUTION_COMMAND -> {
                        dynamic = true
                        sb.clear()
                    }
                    else -> generateSequence(e.firstChild) { it.nextSibling }.forEach(::visit)
                }
            }
            visit(p)
            val text = sb.toString()
            if (text.isEmpty()) return null
            return LinkPath(if (dynamic) text.removePrefix("/") else text)
        }

    override fun getReference(): PsiReference? = path?.let { ShSourceReference(this, it.textRangeInParent) }
}

/**
 * A word: the name of a command (a reference to a function), a variable set by its command (`local x`, `read -r x`, `printf -v x`), or a
 * plain argument.
 */
class ShLiteral(
    node: ASTNode,
) : ShVarDecl(
    node,
) {
    /** The word naming a command: `greet` in `greet a b` and `LANG=C greet`. */
    val commandToken: PsiElement?
        get() {
            val named = parent.isA(T.GENERIC_COMMAND_DIRECTIVE) || (parent.isA(T.SIMPLE_COMMAND) && ShCommands.nameElement(parent) === this)
            // `-S` in `[[ ! -S f ]]` is read as a command: an option is never a function
            return if (named) soleToken(T.WORD)?.takeUnless { it.text.startsWith("-") } else null
        }

    override val nameToken: PsiElement?
        get() = soleToken(T.WORD)?.takeIf { ShPsi.NAME.matches(it.text) && ShCommands.declares(this) }

    override fun getReference(): PsiReference? {
        if (commandToken != null) return ShFunctionReference(this)
        return super.getReference()
    }
}

/** `${NAME…}`: a reference to NAME, or its declaration for `${NAME:=…}` / `${NAME=…}`. */
class ShParamExpansion(
    node: ASTNode,
) : ShVarDecl(
    node,
) {
    private companion object {
        val PREFIXES = setOf("#", "!")
        val ASSIGNING = setOf(":=", "=")
    }

    override val nameToken: PsiElement?
        get() {
            val w = word ?: return null
            val separator = w
                .nextSibling
                ?.takeIf { it.isA(T.PARAM_SEPARATOR) }
                ?: return null
            return w.takeIf { separator.text in ASSIGNING && firstChild?.nextSibling === w }
        }

    /** The word after `{` (and after `#` or `!`): `NAME` in `${NAME:-x}`, `arr[@]` in `${#arr[@]}`. */
    val word: PsiElement?
        get() {
            var c = firstChild?.nextSibling
            if (c != null && c.isA(T.PARAM_SEPARATOR) && c.text in PREFIXES) c = c.nextSibling
            return c?.takeIf { it.isA(T.WORD) && ShPsi.startsName(it.text) }
        }

    override fun getReference(): PsiReference? {
        if (isDeclaration) return super.getReference()
        val w = word ?: return null
        val range = nameRange(w)
        return ShVarReference(this, w, range)
    }
}

class ShReassignReference(
    element: ShVarDecl,
    range: TextRange,
) : PsiPolyVariantReferenceBase<ShVarDecl>(
    element,
    range,
) {
    override fun handleElementRename(newElementName: String): PsiElement = element.setName(newElementName)

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val declaration = element
            .name
            ?.let { ShResolver.variable(it, element) }
            ?.takeIf { it != element }
        return PsiElementResolveResult.createResults(listOfNotNull(declaration))
    }
}

class ShSourceReference(
    element: ShInclude,
    range: TextRange,
) : PsiPolyVariantReferenceBase<ShInclude>(
    element,
    range,
    true,
) {
    override fun handleElementRename(newElementName: String): PsiElement = element

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val script = ShResolver.sourced(element)
        return PsiElementResolveResult.createResults(listOfNotNull(script))
    }
}

/** `$NAME`, and `NAME` in `$(( … ))`. */
class ShVarRef(
    node: ASTNode,
) : ShElement(
    node,
) {
    private val token: PsiElement?
        get() = soleToken(T.VAR) ?: soleToken(T.WORD)

    override fun getReference(): PsiReference? {
        val t = token ?: return null
        // the variable set by `(( x = … ))` is that declaration's own name
        if (parent.isA(T.ASSIGNMENT_EXPRESSION) && parent.firstChild === this) return null
        val start = if (t.isA(T.VAR)) 1 else 0
        val varName = t
            .text
            .substring(start)
        if (!ShPsi.NAME.matches(varName)) return null // $1, $@, $?, a.b
        return ShVarReference(this, t, TextRange(start, t.textLength))
    }
}

/** A reference to a variable, on [range] of [element]; [token] holds its name (a `$x`, a word, a heredoc line). */
class ShVarReference(
    element: PsiElement,
    private val token: PsiElement,
    range: TextRange,
) : PsiPolyVariantReferenceBase<PsiElement>(
    element,
    range.shiftRight(offsetIn(element, token)),
) {
    private companion object {
        fun offsetIn(
            element: PsiElement,
            token: PsiElement,
        ): Int = token.textRange.startOffset - element.textRange.startOffset
    }

    private val inToken: TextRange = range

    override fun handleElementRename(newElementName: String): PsiElement {
        ShPsi.rename(token, inToken, newElementName)
        return element
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val declaration = ShResolver.variable(value, element)
        return PsiElementResolveResult.createResults(listOfNotNull(declaration))
    }
}

/** What a command does to its arguments: which ones are variable names it sets. */
object ShCommands {
    private val DECLARE_BUILTINS = setOf("local", "declare", "typeset", "export", "readonly", "integer", "float")

    /** Options taking a value, which is then not a variable name: `read -p prompt NAME`. */
    private val VALUE_OPTIONS = mapOf("read" to "pdntu", "mapfile" to "dnOsuCc", "readarray" to "dnOsuCc")
    private val NAME_BUILTINS = DECLARE_BUILTINS + VALUE_OPTIONS.keys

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
        val option = before
            .firstOrNull()
            ?.takeIf { it.isA(T.LITERAL) && it.text.startsWith("-") }
            ?.text
        return when (name) {
            "getopts" -> before.isNotEmpty()
            "printf" -> option == "-v"
            else -> option == null || option.last() !in VALUE_OPTIONS[name].orEmpty()
        }
    }

    /** The simple command [e] is an argument of (directly, or as `NAME=…` of `local NAME=…`). */
    fun enclosingCommand(e: PsiElement): PsiElement? {
        var p = e.parent
        if (p.isA(T.SIMPLE_COMMAND_ELEMENT)) p = p.parent
        return p?.takeIf { it.isA(T.SIMPLE_COMMAND) }
    }

    fun name(command: PsiElement): String? = nameElement(command)?.text

    /** The word naming [command], after its assignments: `local` in `local x=1`, `read` in `IFS=, read a`. */
    fun nameElement(command: PsiElement): PsiElement? {
        val first = command.firstChild ?: return null
        if (first.isA(T.GENERIC_COMMAND_DIRECTIVE)) return first.firstChild
        return generateSequence(first) { it.nextSibling }.firstOrNull { it.isA(T.LITERAL) }
    }

    /** [next] continues the previous word (no blank between them). */
    private fun adjacent(next: PsiElement?): Boolean {
        if (next == null || next is PsiWhiteSpace) return false
        return next.text.firstOrNull()?.let { it !in "<>&|;" } == true
    }
}

/**
 * The Shell tree: generic nodes ([ShElement]); declarations and references get a class that [create] chooses by element type. A node can
 * declare a variable or not, by its command (`local x`, `read x`): see [ShVarDecl].
 */
object ShPsi {
    /** A variable name: `[A-Za-z_][A-Za-z0-9_]*`. */
    val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

    fun baseName(text: String) = text.takeWhile { it.isLetterOrDigit() || it == '_' }

    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            T.FUNCTION_DEFINITION -> ShFunction(node)
            T.ASSIGNMENT_COMMAND,
            T.ASSIGNMENT_EXPRESSION,
            T.FOR_CLAUSE,
            T.SELECT_COMMAND -> ShVarDecl(node)
            T.LITERAL -> ShLiteral(node)
            T.SHELL_PARAMETER_EXPANSION -> ShParamExpansion(node)
            T.VARIABLE,
            T.LITERAL_EXPRESSION -> ShVarRef(node)
            T.INCLUDE_COMMAND -> ShInclude(node)
            T.HEREDOC -> ShHeredoc(node)
            else -> ShElement(node)
        }
    }

    /** Replaces the [range] of leaf [token] with [name]: a rename inside one token (`$x`, `arr[@]`, a heredoc line). */
    fun rename(
        token: PsiElement,
        range: TextRange,
        name: String,
    ) {
        val leaf = token.node as? LeafElement ?: incorrectOperation("not a token")
        val newText = range.replace(token.text, name)
        leaf.replaceWithText(newText)
    }

    fun startsName(text: String) = text.firstOrNull()?.let { it.isLetter() || it == '_' } == true

    /** The named elements that rename and Find Usages start from. */
    internal fun isDeclaration(element: PsiElement) = element is ShFunction || (element is ShVarDecl && element.isDeclaration)
}

/**
 * Functions: this script, then the scripts it sources. Variables: the `local` of the function, else the first assignment. Environment
 * variables and external commands stay unresolved.
 */
object ShResolver {
    private val FUNCTIONS = Key.create<CachedValue<Map<String, ShFunction>>>("lite.sh.functions")
    private val GLOBALS = Key.create<CachedValue<Map<String, ShVarDecl>>>("lite.sh.globals")
    private val LOCALS = Key.create<CachedValue<Map<String, ShVarDecl>>>("lite.sh.locals")
    private val SOURCED = Key.create<CachedValue<List<PsiFile>>>("lite.sh.sourced")

    fun function(
        name: String,
        file: PsiFile,
    ): ShFunction? = withSourced(file).firstNotNullOfOrNull { functions(it)[name] }

    /** The script a `source` designates: relative to the script's folder, or absolute, or under `~`. */
    fun sourced(include: ShInclude): PsiFile? {
        val rel = include.relativePath?.value ?: return null
        val vf = include.containingFile.originalFile.virtualFile ?: return null
        val target = when {
            rel.startsWith("~/") -> {
                val absolute = System.getProperty("user.home") + rel.substring(1)
                vf
                    .fileSystem
                    .findFileByPath(absolute)
            }
            rel.startsWith("/") -> vf.fileSystem.findFileByPath(rel)
            else -> vf.parent?.findFileByRelativePath(rel)
        }
        if (target == null || target.isDirectory) return null
        return PsiManager
            .getInstance(include.project)
            .findFile(target)
    }

    fun variable(
        name: String,
        place: PsiElement,
    ): ShVarDecl? {
        val innermost = enclosingFunction(place)
        val enclosing = generateSequence(innermost) { enclosingFunction(it) }
        val local = enclosing.firstNotNullOfOrNull { locals(it)[name] }
        if (local != null) return local
        val file = place.containingFile ?: return null
        return globals(file)[name] ?: sourcedFiles(file).firstNotNullOfOrNull { globals(it)[name] }
    }

    private fun <T> cached(
        holder: PsiElement,
        key: Key<CachedValue<T>>,
        compute: () -> T,
    ): T {
        return CachedValuesManager.getCachedValue(
            holder,
            key,
        ) {
            val value = compute()
            CachedValueProvider.Result.create(value, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    private fun declarations(root: PsiElement): List<ShVarDecl> {
        return PsiTreeUtil
            .findChildrenOfType(root, ShVarDecl::class.java)
            .filter { it.isDeclaration }
    }

    private fun enclosingFunction(e: PsiElement): ShFunction? = PsiTreeUtil.getParentOfType(e, ShFunction::class.java)

    /** The elements by name; the first one wins. */
    private fun <E : PsiNamedElement> firstByName(elements: Iterable<E>): Map<String, E> {
        val byName = LinkedHashMap<String, E>()
        elements.forEach { e -> e.name?.let { byName.putIfAbsent(it, e) } }
        return byName
    }

    private fun functions(file: PsiFile): Map<String, ShFunction> {
        return cached(
            file,
            FUNCTIONS,
        ) {
            val functions = PsiTreeUtil.findChildrenOfType(file, ShFunction::class.java)
            firstByName(functions)
        }
    }

    private fun globals(file: PsiFile): Map<String, ShVarDecl> {
        return cached(file, GLOBALS) {
            val globals = declarations(file).filterNot { it.isLocal }
            firstByName(globals)
        }
    }

    /** Variables local to [function]. */
    private fun locals(function: ShFunction): Map<String, ShVarDecl> {
        return cached(function, LOCALS) {
            val locals = declarations(function).filter { it.localFunction == function }
            firstByName(locals)
        }
    }

    private fun sourcedFiles(file: PsiFile): List<PsiFile> {
        return cached(
            file,
            SOURCED,
        ) { PsiTreeUtil.findChildrenOfType(file, ShInclude::class.java).mapNotNull { sourced(it) }.distinct().filter { it != file } }
    }

    /** [file], then the scripts it sources, depth first; a script sourced twice (or in a cycle) comes once. */
    private fun withSourced(file: PsiFile): Sequence<PsiFile> {
        return sequence {
            val seen = HashSet<PsiFile>()
            val pending = ArrayDeque(listOf(file))
            while (pending.isNotEmpty()) {
                val script = pending.removeLast()
                if (!seen.add(script)) continue
                yield(script)
                val sourced = sourcedFiles(script).asReversed()
                pending.addAll(sourced)
            }
        }
    }
}

/** Token sets of the imported lexer, as Lite reads them. */
object ShTokenSets {
    val KEYWORDS: TokenSet = TokenSet.orSet(ShTokenTypes.HUMAN_READABLE_KEYWORDS, TokenSet.create(T.LET, T.EVAL))
    val STRINGS: TokenSet = TokenSet.create(T.STRING_CONTENT, T.RAW_STRING, T.HEREDOC_CONTENT)
    val NAMES: TokenSet = TokenSet.create(T.WORD, T.VAR)
}

private fun PsiElement.child(type: IElementType): PsiElement? = node.findChildByType(type)?.psi

/** The only token of a node such as `LITERAL(word)`, when it is a [type]. */
private fun PsiElement.soleToken(type: IElementType): PsiElement? = firstChild?.takeIf { it === lastChild && it.isA(type) }

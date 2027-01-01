package me.kevinlot.lite.dart

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

/** What a name leads to: [element], and the type [owner] that it is a member of. */
data class DartMember(
    val element: PsiElement,
    val owner: DartType?,
)

/**
 * Dart name resolution: locals and patterns, parameters, members (also inherited), top-level names of the library, of
 * its imports and of what they export. A member of `a.b` comes from the type of `a`, written or of its initializer.
 */
object DartResolver {
    private val BODIES = setOf(
        E.GETTER_DECLARATION,
        E.METHOD_DECLARATION,
        E.SETTER_DECLARATION,
    )
    private val GUARD = RecursionGuard()
    private val RESOLVED = Key.create<CachedValue<List<PsiElement>>>("lite.dart.resolved")
    private val RUNNING = ThreadLocal.withInitial { HashSet<PsiElement>() }

    val CLASSES = setOf(
        E.CLASS_DEFINITION,
        E.ENUM_DEFINITION,
        E.EXTENSION_TYPE_DECLARATION,
        E.MIXIN_DECLARATION,
    )
    val CONSTRUCTORS = setOf(
        E.FACTORY_CONSTRUCTOR_DECLARATION,
        E.NAMED_CONSTRUCTOR_DECLARATION,
    )
    val FUNCTIONS = setOf(
        E.FACTORY_CONSTRUCTOR_DECLARATION,
        E.FUNCTION_DECLARATION,
        E.FUNCTION_EXPRESSION,
        E.GETTER_DECLARATION,
        E.METHOD_DECLARATION,
        E.NAMED_CONSTRUCTOR_DECLARATION,
        E.SETTER_DECLARATION,
    )
    private val FIELD_KEYWORDS = listOf(T.kw("final"), T.kw("var"))
    private val PATTERN_OWNERS = setOf(
        E.IF_ELEMENT,
        E.IF_STATEMENT,
        E.SWITCH_CASE,
        E.SWITCH_EXPRESSION_CASE,
    )
    private val TRANSPARENT = setOf(
        E.ARRAY_ACCESS_EXPRESSION,
        E.CALL_EXPRESSION,
        E.REFERENCE_EXPRESSION,
    )

    fun classMembers(owner: PsiElement): List<PsiElement> {
        return owner
            .child(E.CLASS_BODY)
            ?.children
            .orEmpty()
            .toList()
    }

    /**
     * `A()` runs the unnamed constructor of `A`: where a click leads when one is written, the class staying what the
     * name means.
     */
    fun constructed(
        ref: DartRef,
        found: List<PsiElement>,
    ): List<PsiElement> {
        if (!isCreation(ref)) return found
        return found.map { target ->
            target
                .parent
                .takeIf { it.elementType in CLASSES }
                ?.let { constructor(it, null) }
                ?.child(E.COMPONENT_NAME)
                ?: target
        }
    }

    /** The unnamed constructor of [owner], or the one named [name]. */
    fun constructor(
        owner: PsiElement,
        name: String?,
    ): PsiElement? {
        val className = owner
            .child(E.COMPONENT_NAME)
            ?.text
        return classMembers(owner).firstOrNull { member ->
            val names = member
                .childrenOf(E.COMPONENT_NAME)
                .map { it.text }
            when {
                name != null -> member.elementType in CONSTRUCTORS && names.getOrNull(1) == name
                member.isA(E.METHOD_DECLARATION) -> names.firstOrNull() == className
                else -> member.isA(E.FACTORY_CONSTRUCTOR_DECLARATION) && names.size == 1
            }
        }
    }

    /**
     * Fields, methods, accessors, named constructors and enum values, also what a primary constructor declares. The
     * unnamed constructor bears the name of the class: it is no member.
     */
    fun declaredMembers(owner: PsiElement): List<DartName> {
        val className = owner
            .child(E.COMPONENT_NAME)
            ?.text
        val fields = DartCalls
            .parameters(owner)
            .filterIsInstance<DartName>()
            .filter {
                owner.isA(E.EXTENSION_TYPE_DECLARATION) || FIELD_KEYWORDS.any { word ->
                    it.declaration.child(word) != null
                }
            }
        val named = owner
            .childrenOf(E.COMPONENT_NAME)
            .drop(1)
            .filterIsInstance<DartName>()
        return named + fields + classMembers(owner).flatMap { member ->
            when (member.elementType) {
                E.VAR_DECLARATION_LIST -> variables(member)
                in CONSTRUCTORS -> member.childrenOf(E.COMPONENT_NAME).drop(1).filterIsInstance<DartName>()
                E.ENUM_CONSTANT_DECLARATION,
                E.GETTER_DECLARATION,
                E.METHOD_DECLARATION,
                E.SETTER_DECLARATION -> {
                    val name = (member.child(E.COMPONENT_NAME) as? DartName)?.takeIf {
                        it.text != className || !member.isA(E.METHOD_DECLARATION)
                    }
                    listOfNotNull(name)
                }
                else -> emptyList()
            }
        }
    }

    /** The class, mixin, enum or extension type around [place], as a type whose arguments are its own parameters. */
    fun enclosingType(place: PsiElement): DartType.Cls? {
        return PsiTreeUtil
            .findFirstParent(place) { it.elementType in CLASSES }
            ?.let { type -> DartType.Cls(
                type,
                typeParameters(type).map { DartType.Param(it) },
            ) }
    }

    /** The name an expression ends with: `c` of `a.b.c`. */
    fun lastName(expression: PsiElement?): DartRef? {
        return generateSequence(
            expression as? DartRef,
        ) { it.children.filterIsInstance<DartRef>().lastOrNull() }
            .lastOrNull()
            ?.takeIf { it.isName }
    }

    /** The members of [type] named [name], those of the nearest type that has some; each with the type declaring it. */
    fun members(
        type: DartType,
        name: String,
    ): List<DartMember> {
        return members(lineage(type), name)
    }

    /** The members named [name] of [receiver], a value of [type]. `super` does not have those of its own class. */
    fun membersOf(
        receiver: PsiElement,
        type: DartType,
        name: String,
    ): List<DartMember> {
        if (!receiver.isA(E.SUPER_EXPRESSION)) return members(type, name)
        return enclosingType(receiver)
            ?.let { members(lineage(it).drop(1), name) }
            .orEmpty()
    }

    /** A name whose type needs the name itself (`var a = b; var b = a;`) resolves to nothing instead of looping. */
    fun resolve(ref: DartRef): List<PsiElement> {
        val running = RUNNING.get()
        if (!running.add(ref)) return emptyList()
        try {
            return GUARD.run(
                emptyList(),
            ) {
                CachedValuesManager.getCachedValue(
                    ref,
                    RESOLVED,
                ) {
                    val resolved = targets(ref)
                        .map { it.element }
                        .distinct()
                    val found = DartLocalizations.entries(ref, resolved)
                    CachedValueProvider.Result.create(
                        found,
                        PsiModificationTracker.MODIFICATION_COUNT,
                    )
                }
            }
        } finally {
            running.remove(ref)
        }
    }

    /** The first target of the name [expression] ends with. */
    fun resolveFirst(expression: PsiElement?): PsiElement? {
        return lastName(expression)
            ?.let(::resolve)
            ?.firstOrNull()
    }

    /** What [ref] names, each with the type it is a member of (whose type arguments give its own type). */
    fun targets(ref: DartRef): List<DartMember> {
        val name = ref.referencedName
        val file = ref.containingFile as? DartFile ?: return emptyList()
        if (ref.isA(E.ARGUMENT_NAME)) {
            return namedParameters(ref)
                .filter { it.text == name }
                .map { DartMember(parameterTarget(it), null) }
        }
        if (ref.isA(E.SHOWN_NAME)) return shown(ref, file, name).map { DartMember(it, null) }
        if (ref.parent.isA(E.FIELD_FORMAL_PARAMETER)) return formalField(ref, name)
        if (ref.parent.isA(E.PATTERN_FIELD)) {
            val field = DartPatterns.target(ref.parent)
            return listOfNotNull(field)
        }
        constructorName(ref)?.let { type -> return members(type, name) }
        val receiver = receiverOf(ref) ?: return lexical(ref, name, file)
        return memberOf(receiver, ref, name, file)
    }

    fun typeParameters(owner: PsiElement): List<PsiElement> {
        return owner
            .child(E.TYPE_PARAMETERS)
            ?.childrenOf(E.TYPE_PARAMETER)
            .orEmpty()
            .mapNotNull { it.child(E.COMPONENT_NAME) }
    }

    fun variables(list: PsiElement): List<DartName> {
        return list
            .children
            .filter { it.isA(E.VAR_ACCESS_DECLARATION) || it.isA(E.VAR_DECLARATION_LIST_PART) }
            .mapNotNull { it.child(E.COMPONENT_NAME) as? DartName }
    }

    private fun bound(pattern: PsiElement?): List<DartName> {
        return PsiTreeUtil
            .collectElementsOfType(pattern, DartName::class.java)
            .filter { it.declaration.isA(E.VARIABLE_PATTERN) }
    }

    /** `new A.named()`, `const A.named()`, `A<int>.named()`: the name after the type of an instance creation. */
    private fun constructorName(ref: DartRef): DartType? {
        val creation = ref
            .parent
            .takeIf { it.isA(E.NEW_EXPRESSION) }
            ?: return null
        if (!ref.prevSibling.isA(T.DOT)) return null
        return DartTypes.of(creation)
    }

    /**
     * `x.name` when the type of `x` has no such member: the extensions the file sees that declare it. Those whose `on`
     * type fits the receiver [type] win, with its type arguments; with none, or an unknown type, all are kept.
     */
    private fun extensions(
        file: DartFile,
        name: String,
        type: DartType,
    ): List<DartMember> {
        val library = DartLibraries.library(file)
        val definingFile = library.first()
        val imports = DartLibraries
            .directives(definingFile)
            .filter { it.kind == "import" }
            .mapNotNull { DartLibraries.resolveUri(file, it.uri) }
        val found = (library + imports)
            .filter { name in it.text }
            .flatMap { it.children.filter { declaration -> declaration.isA(E.EXTENSION_DECLARATION) } }
            .flatMap { extension -> declaredMembers(extension).filter { it.text == name }.map { it to extension } }
        val applied = found.mapNotNull { (member, extension) ->
            type
                .takeIf { it.isKnown }
                ?.let { DartTypes.applied(extension, it) }
                ?.let { member to it }
        }
        val specific = applied.filter { (_, own) ->
            applied.none { (_, other) -> DartTypes.isMoreSpecific(other.decl, own.decl) }
        }
        return specific
            .map { (member, own) -> DartMember(member, own) }
            .ifEmpty { found.map { (member, _) -> DartMember(member, null) } }
    }

    /**
     * `this.x` of a constructor: the field; `super.x`: the parameter of the constructor of the superclass, else its
     * field.
     */
    private fun formalField(
        ref: DartRef,
        name: String,
    ): List<DartMember> {
        val owner = enclosingType(ref) ?: return emptyList()
        if (ref.parent.child(T.kw("this")) != null) return members(owner, name)
        val inherited = owner
            .superclass
            ?.declaration
            ?.let { constructor(it, superConstructorName(ref)) }
            ?.let(DartCalls::parameters)
            .orEmpty()
            .filter { it.text == name }
            .map(::parameterTarget)
        return inherited
            .map { DartMember(it, null) }
            .ifEmpty { members(lineage(owner).drop(1), name) }
    }

    private fun hasCode(member: DartMember): Boolean {
        val declaration = member.element.parent
        return declaration.elementType !in BODIES || declaration.child(E.FUNCTION_BODY) != null
    }

    /** [ref] is the name called by `A()`, `p.A()`, `new A()` or `const A()`. */
    private fun isCreation(ref: DartRef): Boolean {
        val top = generateSequence<PsiElement>(
            ref,
        ) { e -> e.parent.takeIf { it.isA(E.REFERENCE_EXPRESSION) && it.lastChild == e } }
            .last()
        val holder = top.parent
        if (holder.isA(E.CALL_EXPRESSION)) return holder.firstChild == top
        val creation = holder
            .takeIf { it.isA(E.SIMPLE_TYPE) }
            ?.parent
            ?.parent
            ?.takeIf { it.isA(E.NEW_EXPRESSION) }
        return creation != null && creation.children.none { it is DartRef && it.prevSibling.isA(T.DOT) }
    }

    /**
     * The supertypes of [owner] do not see its members: to look there for the `p` of `extends p.A` would need that type
     * first.
     */
    private fun isSupertype(
        owner: PsiElement,
        ref: DartRef,
    ): Boolean {
        val part = PsiTreeUtil.findPrevParent(owner, ref)
        return part.elementType in DartInheritance.CLAUSES || part.isA(E.TYPE)
    }

    private fun lexical(
        ref: DartRef,
        name: String,
        file: DartFile,
    ): List<DartMember> {
        for (scope in generateSequence(ref.parent) { it.parent }.takeWhile { it !is DartFile }) {
            val names = scopeNames(scope, ref, name).filter { it != ref }
            if (names.isNotEmpty()) return names.map { DartMember(it, null) }
            val members = scopeMembers(scope, ref, name)
            if (members.isNotEmpty()) return members
        }
        return DartLibraries
            .declared(file, name)
            .ifEmpty { DartLibraries.prefixes(file, name) }
            .ifEmpty { DartLibraries.imported(file, name) }
            .map { DartMember(it, null) }
    }

    /**
     * [type], then all its supertypes, in the order where Dart looks for a member: the ones that give code, then the
     * interfaces. Each branch ends with `Object`, so it comes after all of them.
     */
    private fun lineage(type: DartType): Sequence<DartType> {
        return sequence {
            val seen = HashSet<Any>()
            val next = ArrayDeque(listOf(type))
            val interfaces = ArrayDeque<DartType>()
            var root: DartType? = null
            while (true) {
                val each = next.removeFirstOrNull() ?: interfaces.removeFirstOrNull() ?: break
                if (!seen.add(each.declaration ?: each)) continue
                if (each.name == "Object") {
                    root = each
                    continue
                }
                yield(each)
                next.addAll(0, each.parents())
                interfaces += each.interfaces()
            }
            root?.let { yield(it) }
        }
    }

    private fun loopVariables(
        scope: PsiElement,
        name: String,
    ): List<PsiElement> {
        val loop = scope.child(E.FOR_IN_PART)
        val loopVariable = loop
            ?.child(E.VAR_ACCESS_DECLARATION)
            ?.child(E.COMPONENT_NAME)
        val declared = scope.childrenOf(E.VAR_DECLARATION_LIST).flatMap(::variables) + listOfNotNull(loopVariable)
        val loopName = loop?.child(E.COMPONENT_NAME)
        return (declared + listOfNotNull(loopName) + loop?.let(::bound).orEmpty()).filter { it.text == name }
    }

    private fun memberOf(
        receiver: PsiElement,
        ref: DartRef,
        name: String,
        file: DartFile,
    ): List<DartMember> {
        val prefix = (receiver as? DartRef)
            ?.takeIf { it.isName }
            ?.let(::resolve)
            ?.firstOrNull { it.parent.isA(E.IMPORT_STATEMENT) }
        if (prefix != null) return DartLibraries.imported(file, name, prefix.text).map { DartMember(it, null) }
        val type = DartTypes.of(receiver)
        return membersOf(receiver, type, name).ifEmpty { extensions(file, name, type) }
    }

    /**
     * A class may declare the setter alone and inherit the getter (`List.first`): the search goes on to the getter. A
     * mixin may declare what it needs from the class: the search goes on to the code.
     */
    private fun members(
        types: Sequence<DartType>,
        name: String,
    ): List<DartMember> {
        val found = mutableListOf<DartMember>()
        val needed = mutableListOf<DartMember>()
        for ((index, type) in types.withIndex()) {
            val own = ownMembers(type, name).map { DartMember(it, type) }
            if (index > 0 && own.isNotEmpty() && type.declaration.isA(E.MIXIN_DECLARATION) && own.none(::hasCode)) {
                needed += own
                continue
            }
            found += own
            if (own.any { !it.element.parent.isA(E.SETTER_DECLARATION) }) break
        }
        if (found.any(::hasCode)) return found
        return needed.ifEmpty { found }
    }

    /** The parameters of what the argument list around [argument] calls. */
    private fun namedParameters(argument: DartRef): List<PsiElement> {
        val call = PsiTreeUtil
            .findFirstParent(argument) { it.isA(E.ARGUMENTS) }
            ?.parent
            ?: return emptyList()
        return DartCalls
            .callee(call)
            ?.let { DartCalls.parameters(it.function) }
            .orEmpty()
    }

    private fun ownMembers(
        type: DartType,
        name: String,
    ): List<PsiElement> {
        return when (type) {
            is DartType.Cls -> declaredMembers(type.decl).filter { it.text == name }
            is DartType.Function,
            is DartType.Param,
            DartType.Unknown -> emptyList()
            is DartType.Record -> {
                val field = DartPatterns.recordField(type, name)
                listOfNotNull(field)
            }
        }
    }

    /** `this.x` as a parameter is the field `x`. */
    private fun parameterTarget(parameter: PsiElement): PsiElement {
        return (parameter as? DartRef)
            ?.let(::resolve)
            ?.firstOrNull()
            ?: parameter
    }

    /** The variables the patterns of [owner] bind, the ones of the statements inside it left to their own scope. */
    private fun patternVariables(
        owner: PsiElement,
        name: String,
    ): List<PsiElement> {
        return owner
            .children
            .filter { !it.isA(E.BLOCK) }
            .flatMap(::bound)
            .filter { it.text == name }
    }

    /** The expression before the dot: `a` of `a.b`, the target of a cascade (`a..b()`). */
    private fun receiverOf(ref: DartRef): PsiElement? {
        val parent = ref.parent
        if (parent.isA(E.REFERENCE_EXPRESSION) && parent.firstChild != ref) return parent.firstChild
        val top = generateSequence<PsiElement>(
            ref,
        ) { e -> e.parent.takeIf { it.elementType in TRANSPARENT && it.firstChild == e } }
            .last()
        val cascaded = top.prevSibling?.let { it.isA(T.op("..")) || it.isA(T.op("?..")) } == true
        return top
            .parent
            .takeIf { it.isA(E.CASCADE_REFERENCE_EXPRESSION) && cascaded }
            ?.parent
            ?.firstChild
    }

    /** The members that [ref] reads without `this`, in the class or the extension [scope]. */
    private fun scopeMembers(
        scope: PsiElement,
        ref: DartRef,
        name: String,
    ): List<DartMember> {
        val isExtension = scope.isA(E.EXTENSION_DECLARATION)
        if (!isExtension && scope.elementType !in CLASSES || isSupertype(scope, ref)) return emptyList()
        if (!isExtension) return enclosingType(scope)?.let { members(it, name) }.orEmpty()
        val extended = DartTypes.resolve(scope.child(E.TYPE))
        return declaredMembers(scope)
            .filter { it.text == name }
            .map { DartMember(it, null) }
            .ifEmpty { members(extended, name) }
    }

    /** What [scope] declares under [name], its members apart. */
    private fun scopeNames(
        scope: PsiElement,
        ref: DartRef,
        name: String,
    ): List<PsiElement> {
        return when (scope.elementType) {
            E.BLOCK -> statements(scope, name, ref.textRange.startOffset)
            E.FOR_ELEMENT,
            E.FOR_STATEMENT -> loopVariables(scope, name)
            E.ON_PART -> scope
                .child(E.CATCH_PART)
                ?.childrenOf(E.COMPONENT_NAME)
                .orEmpty()
                .filter { it.text == name }
            in PATTERN_OWNERS -> patternVariables(scope, name)
            in FUNCTIONS ->
                (
                    DartCalls.parameters(scope).filter { it.text == name }.map(::parameterTarget)
                    + typeParameters(scope, name)
                )
            E.EXTENSION_DECLARATION,
            E.FUNCTION_TYPE_ALIAS,
            in CLASSES -> typeParameters(scope, name)
            else -> emptyList()
        }
    }

    /** The names a `show` / `hide` lists are those of the library the directive names. */
    private fun shown(
        ref: DartRef,
        file: DartFile,
        name: String,
    ): List<PsiElement> {
        val directive = PsiTreeUtil.findFirstParent(
            ref,
        ) { it.isA(E.IMPORT_STATEMENT) || it.isA(E.EXPORT_STATEMENT) }
            ?: return emptyList()
        val uri = directive.child(E.URI_ELEMENT) as? DartUriLiteral ?: return emptyList()
        return DartLibraries
            .resolveUri(file, uri.uri)
            ?.let { DartLibraries.exported(it, name) }
            .orEmpty()
    }

    /** Variables are visible after their declaration, local functions everywhere in the block. */
    private fun statements(
        block: PsiElement,
        name: String,
        at: Int,
    ): List<PsiElement> {
        return block
            .children
            .flatMap { statement ->
                when (statement.elementType) {
                    E.FUNCTION_DECLARATION -> {
                        val function = statement.child(E.COMPONENT_NAME)
                        listOfNotNull(function)
                    }
                    E.PATTERN_VARIABLE_DECLARATION -> bound(statement).filter { statement.textRange.endOffset <= at }
                    E.VAR_DECLARATION_LIST -> variables(statement).filter { visibleFrom(it) <= at }
                    else -> emptyList()
                }
            }
            .filter { it.text == name }
            .takeLast(1)
    }

    /** `named` when the constructor around [parameter] has `: super.named(…)`. */
    private fun superConstructorName(parameter: PsiElement): String? {
        val constructor = PsiTreeUtil.findFirstParent(
            parameter,
        ) { it.elementType in FUNCTIONS }
        return constructor
            ?.children
            .orEmpty()
            .flatMap { listOf(it) + it.children }
            .firstOrNull { it.isA(E.INITIALIZER) && it.child(E.SUPER_EXPRESSION) != null }
            ?.children
            ?.firstOrNull { it is DartRef }
            ?.text
    }

    private fun typeParameters(
        owner: PsiElement,
        name: String,
    ): List<PsiElement> {
        return typeParameters(owner).filter { it.text == name }
    }

    /** A variable is not visible in its own initializer: `var x = x;` reads the outer `x`. */
    private fun visibleFrom(variable: DartName): Int {
        val declaration = variable.declaration
        val value = declaration.child(E.VAR_INIT)
            ?: declaration.parent?.child(E.VAR_INIT)?.takeIf { declaration.isA(E.VAR_ACCESS_DECLARATION) }
        return (value ?: variable).textRange.endOffset
    }
}

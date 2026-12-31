package me.kevinlot.lite.dart

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

/**
 * A class, mixin, enum or extension type with its type arguments: `List<Shape>` is `List` with `[Shape]`. A record is
 * its type as written (`(A, {B b})`) or its literal, with the type parameters known there in [scope].
 */
data class DartType(
    val declaration: PsiElement,
    val arguments: List<DartType?> = emptyList(),
    val scope: Map<PsiElement, DartType?> = emptyMap(),
) {
    val isRecord: Boolean
        get() {
            return declaration.isA(E.RECORD) || declaration.isA(E.RECORD_TYPE)
        }

    val name: String?
        get() {
            return declaration
                .child(E.COMPONENT_NAME)
                ?.text
        }
}

/** Types of expressions, as far as they are written: declared types, constructor calls, return types, initializers. */
object DartTypes {
    private val ALIAS_GUARD = RecursionGuard(maxRuns = 1_000)
    private val GUARD = RecursionGuard()
    val FUTURES = setOf("Future", "FutureOr")
    private val RETURNING = setOf(
        E.FUNCTION_DECLARATION,
        E.GETTER_DECLARATION,
        E.METHOD_DECLARATION,
    )

    /**
     * [extension] as it applies to [receiver]: with the type arguments its `on` type takes there, or null when it is
     * another type.
     */
    fun applied(
        extension: PsiElement,
        receiver: DartType,
    ): DartType? {
        val open = DartResolver.typeParameters(extension)
        if (extendedClass(extension)?.let { asInstanceOf(receiver, it) == null } == true) return null
        val bound = HashMap<PsiElement, DartType?>()
        val onType = extension.child(E.TYPE)
        DartCalls.unify(onType, receiver, bound, open)
        val arguments = open.map(bound::get)
        return DartType(extension, arguments)
    }

    /** The types a `<…>` list writes. */
    fun arguments(
        list: PsiElement?,
        bindings: Map<PsiElement, DartType?>,
    ): List<DartType?> {
        return list
            ?.childrenOf(E.TYPE)
            .orEmpty()
            .map { resolve(it, bindings) }
    }

    /**
     * [type] seen as an instance of [declaration], one of its supertypes: a `List<Shape>` as an `Iterable` is
     * `Iterable<Shape>`.
     */
    fun asInstanceOf(
        type: DartType,
        declaration: PsiElement?,
        seen: MutableSet<PsiElement> = HashSet(),
    ): DartType? {
        if (type.declaration == declaration) return type
        if (!seen.add(type.declaration)) return null
        return supertypes(type).firstNotNullOfOrNull { asInstanceOf(it, declaration, seen) }
    }

    /** Each type parameter with the argument at its position, null when none is given. */
    fun bindings(
        parameters: List<PsiElement>,
        arguments: List<DartType?>,
    ): Map<PsiElement, DartType?> {
        return parameters
            .mapIndexed { index, parameter -> parameter to arguments.getOrNull(index) }
            .toMap()
    }

    /** The type parameters of [type]'s declaration with the arguments [type] gives them. */
    fun bindings(type: DartType?): Map<PsiElement, DartType?> {
        type ?: return emptyMap()
        val parameters = DartResolver.typeParameters(type.declaration)
        return type.scope + bindings(parameters, type.arguments)
    }

    /** A class of `dart:core`, when the SDK is known. */
    fun core(
        place: PsiElement,
        name: String,
    ): DartType? {
        val file = place.containingFile as? DartFile ?: return null
        return DartLibraries
            .resolveUri(file, DartUri.CORE)
            ?.let { DartLibraries.exported(it, name) }
            ?.firstOrNull()
            ?.parent
            ?.let { DartType(it) }
    }

    /** The type of what [name] declares, [owner] being the type it is a member of. */
    fun declared(
        name: PsiElement,
        owner: DartType?,
        given: Map<PsiElement, DartType?> = emptyMap(),
    ): DartType? {
        val declaration = name.parent ?: return null
        val bindings = bindings(owner) + given
        val written = declaration.child(E.TYPE)
        return when (declaration.elementType) {
            E.VAR_ACCESS_DECLARATION -> resolve(written, bindings) ?: initializer(declaration)
            E.VAR_DECLARATION_LIST_PART -> {
                val shared = declaration
                    .parent
                    ?.child(E.VAR_ACCESS_DECLARATION)
                    ?.child(E.TYPE)
                resolve(shared, bindings) ?: of(declaration.child(E.VAR_INIT)?.lastChild)
            }
            E.SIMPLE_FORMAL_PARAMETER -> resolve(written, bindings) ?: DartCalls.closureParameter(declaration)
            E.VARIABLE_PATTERN -> resolve(written, bindings) ?: DartPatterns.matched(declaration)
            E.RECORD_FIELD -> of(declaration.lastChild)
            E.RECORD_TYPE_FIELD,
            E.RECORD_TYPE_NAMED_FIELD -> resolve(written, bindings)
            in RETURNING -> {
                val returnType = declaration
                    .child(E.RETURN_TYPE)
                    ?.child(E.TYPE)
                resolve(returnType, bindings)
            }
            E.ENUM_CONSTANT_DECLARATION -> DartResolver.enclosingType(declaration)
            E.CATCH_PART -> {
                val caught = declaration
                    .parent
                    ?.child(E.TYPE)
                resolve(caught, bindings).takeIf { declaration.child(E.COMPONENT_NAME) == name }
            }
            E.FOR_IN_PART -> iterated(declaration)
            else -> null
        }
    }

    /**
     * The type [expression] is given to, when one is written: the variable it initializes, the result of its function,
     * its parameter.
     */
    fun expected(expression: PsiElement?): DartType? {
        val holder = expression?.parent ?: return null
        return when (holder.elementType) {
            E.ARGUMENTS,
            E.NAMED_ARGUMENT -> DartCalls.parameterType(expression)
            E.ASSIGN_EXPRESSION -> of(holder.firstChild).takeIf { holder.firstChild != expression }
            E.FUNCTION_BODY,
            E.RETURN_STATEMENT -> returned(holder)
            E.PARENTHESIZED_EXPRESSION -> expected(holder)
            E.VAR_INIT -> {
                val type = holder
                    .parent
                    ?.child(E.VAR_ACCESS_DECLARATION)
                    ?.child(E.TYPE)
                resolve(type, emptyMap())
            }
            else -> null
        }
    }

    /** [extension] is `on` a subtype of what [other] is on: it wins when both apply. */
    fun isMoreSpecific(
        extension: PsiElement,
        other: PsiElement,
    ): Boolean {
        val own = extendedClass(extension) ?: return false
        val theirs = extendedClass(other) ?: return true
        return own != theirs && asInstanceOf(DartType(own), theirs) != null
    }

    fun of(expression: PsiElement?): DartType? {
        return GUARD.run(null) { expression?.let(::compute) }
    }

    /**
     * The type a `type` node writes; [bindings] are the type parameters known from the receiver (`E` of a
     * `List<Shape>`).
     */
    fun resolve(
        type: PsiElement?,
        bindings: Map<PsiElement, DartType?>,
    ): DartType? {
        type
            ?.child(E.RECORD_TYPE)
            ?.let { return DartType(it, scope = bindings) }
        val simple = simpleType(type) ?: return null
        val target = DartResolver.resolveFirst(simple.firstChild) ?: return null
        val declaration = target.parent ?: return null
        return when (declaration.elementType) {
            E.TYPE_PARAMETER -> bindings[target]
            E.FUNCTION_TYPE_ALIAS -> {
                ALIAS_GUARD.run(
                    null,
                ) {
                    val aliased = declaration.child(E.TYPE)
                    resolve(aliased, emptyMap())
                }
            }
            in DartResolver.CLASSES -> {
                val typeArguments = simple.child(E.TYPE_ARGUMENTS)
                val arguments = arguments(typeArguments, bindings)
                DartType(declaration, arguments)
            }
            else -> null
        }
    }

    /**
     * The return type of the function around [place], as written, the value of its `Future` when it is one; none inside
     * a closure.
     */
    fun returnType(place: PsiElement): PsiElement? {
        val function = PsiTreeUtil.findFirstParent(
            place,
        ) { it.elementType in RETURNING || it.isA(E.FUNCTION_EXPRESSION) }
        val written = function
            ?.takeIf { it.elementType in RETURNING }
            ?.child(E.RETURN_TYPE)
            ?.child(E.TYPE)
        val future = written
            ?.child(E.SIMPLE_TYPE)
            ?.takeIf { it.firstChild?.text in FUTURES }
        return future
            ?.child(E.TYPE_ARGUMENTS)
            ?.child(E.TYPE)
            ?: written
    }

    /** The `SIMPLE_TYPE` node [type] is, or the one it holds. */
    fun simpleType(type: PsiElement?): PsiElement? {
        return type?.child(E.SIMPLE_TYPE) ?: type?.takeIf { it.isA(E.SIMPLE_TYPE) }
    }

    /** The superclass, mixins and interfaces of [type] (`on` types of a mixin), else `Object`. */
    fun supertypes(type: DartType): List<DartType> {
        val bindings = bindings(type)
        val declaration = type.declaration
        val application = declaration.child(E.MIXIN_APPLICATION)
        val lists = listOf(E.MIXINS, E.INTERFACES, E.ON_MIXINS).flatMap { kind ->
            val own = declaration.child(kind)
            val applied = application?.child(kind)
            listOfNotNull(own, applied)
        }
        val superclass = declaration
            .child(E.SUPERCLASS)
            ?.child(E.TYPE)
        val written = (
            listOfNotNull(superclass)
            + application?.childrenOf(E.TYPE).orEmpty()
            + lists.flatMap { it.childrenOf(E.TYPE) }
        )
        val found = written.mapNotNull { resolve(it, bindings) }
        val root = if (declaration.isA(E.ENUM_DEFINITION)) "Enum" else "Object"
        return found.ifEmpty {
            val rootType = core(declaration, root)?.takeIf { it.declaration != declaration }
            listOfNotNull(rootType)
        }
    }

    /**
     * `a + b` gives what `operator +` of the type of `a` returns; `int + int` is an `int`, not the `num` that `num`
     * declares.
     */
    private fun binary(e: PsiElement): DartType? {
        val operands = e
            .children
            .filter { !it.isA(E.OPERATOR) }
        val leftOperand = operands.firstOrNull()
        val left = of(leftOperand) ?: return null
        val sign = e
            .child(E.OPERATOR)
            ?.text
            ?: return null
        val result = operator(left, sign, 1)
        if (result?.name != "num") return result
        val rightOperand = operands.getOrNull(1)
        val right = of(rightOperand)
        return listOf(left, right)
            .firstOrNull { it?.name == "double" }
            ?: left.takeIf { it.name == "int" && right?.name == "int" }
            ?: result
    }

    /** `{a}` is a `Set`, `{k: v}` and `{}` a `Map`, unless the type arguments say otherwise. */
    private fun braces(e: PsiElement): DartType? {
        val typeArguments = e.child(E.TYPE_ARGUMENTS)
        val written = arguments(typeArguments, emptyMap())
        val types = written.ifEmpty { items(e).orEmpty() }
        val firstElement = e.child(E.ELEMENT)
        val first = leading(firstElement)
        val set = types.size == 1 || (types.isEmpty() && first != null && !first.isA(E.MAP_ENTRY))
        val name = if (set) "Set" else "Map"
        return core(e, name)?.copy(arguments = types)
    }

    private fun compute(e: PsiElement): DartType? {
        return when (e.elementType) {
            E.ARRAY_ACCESS_EXPRESSION -> {
                val target = indexed(e)
                of(target)?.let { operator(it, "[]", 1) ?: it.arguments.lastOrNull() }
            }
            E.AS_EXPRESSION -> {
                val type = e.child(E.TYPE)
                resolve(type, emptyMap())
            }
            E.ASSIGN_EXPRESSION -> of(e.lastChild)
            E.AWAIT_EXPRESSION ->
                of(e.lastChild)
                    ?.let { future -> future.arguments.firstOrNull().takeIf { future.name in FUTURES } ?: future }
            E.BINARY_EXPRESSION -> binary(e)
            E.CALL_EXPRESSION,
            E.REFERENCE_EXPRESSION -> named(e)
            E.COMPARE_EXPRESSION -> core(e, "bool")
            E.IF_NULL_EXPRESSION -> e.children.firstNotNullOfOrNull(::of)
            E.LIST_LITERAL_EXPRESSION -> {
                val element = elementType(e)
                core(e, "List")?.copy(arguments = listOf(element))
            }
            E.LITERAL_EXPRESSION -> literal(e)
            E.NEW_EXPRESSION -> created(e)
            E.PARENTHESIZED_EXPRESSION,
            E.SUFFIX_EXPRESSION,
            E.VALUE_EXPRESSION -> {
                val inner = e
                    .children
                    .firstOrNull()
                of(inner)
            }
            E.PREFIX_EXPRESSION -> core(e, "bool").takeIf { e.firstChild?.text == "!" } ?: of(e.lastChild)
            E.RECORD -> DartType(e)
            E.SET_OR_MAP_LITERAL_EXPRESSION -> braces(e)
            E.STRING_LITERAL_EXPRESSION -> core(e, "String")
            E.SUPER_EXPRESSION -> DartResolver.enclosingType(e)?.let(::supertypes)?.firstOrNull()
            E.SWITCH_EXPRESSION -> {
                val value = e
                    .child(E.SWITCH_EXPRESSION_CASE)
                    ?.lastChild
                of(value)
            }
            E.TERNARY_EXPRESSION -> e.children.drop(1).firstNotNullOfOrNull(::of)
            E.THIS_EXPRESSION -> {
                DartResolver
                    .enclosingType(e)
                    ?.let {
                        val own = parameters(it.declaration)
                        DartType(it.declaration, own)
                    }
            }
            else -> null
        }
    }

    private fun created(e: PsiElement): DartType? {
        e
            .child(E.TYPE)
            ?.let { return resolve(it, emptyMap()) }
        val name = e
            .children
            .firstOrNull { it is DartRef }
            ?: return null
        val named = DartResolver
            .resolveFirst(name)
            ?.parent
        val target = named?.takeIf { it.elementType in DartResolver.CLASSES } ?: return null
        val typeArguments = e.child(E.TYPE_ARGUMENTS)
        val arguments = arguments(typeArguments, emptyMap())
        return DartType(target, arguments)
    }

    private fun elementType(list: PsiElement): DartType? {
        val typeArguments = list.child(E.TYPE_ARGUMENTS)
        return arguments(typeArguments, emptyMap()).firstOrNull() ?: items(list)?.firstOrNull()
    }

    /** `List<int>.filled(…)`, `Box<Shape>()`: the type arguments written after the name. */
    private fun explicit(ref: DartRef): List<DartType?> {
        return ref
            .outermost
            .nextSibling
            ?.takeIf { it.isA(E.TYPE_ARGUMENTS) }
            .let { arguments(it, emptyMap()) }
    }

    /** `Ext(x)` is the extension applied to `x`, `Ext` alone the holder of its static members. */
    private fun extended(
        extension: PsiElement,
        call: PsiElement?,
    ): DartType {
        val receiver = call
            ?.child(E.ARGUMENTS)
            ?.children
            ?.firstOrNull()
            ?.let(::of)
        return receiver?.let { applied(extension, it) } ?: DartType(extension)
    }

    /** The class [extension] is `on`; none for a type parameter (`on T`), a function or a record type. */
    private fun extendedClass(extension: PsiElement): PsiElement? {
        val head = extension
            .child(E.TYPE)
            ?.child(E.SIMPLE_TYPE)
            ?.let { DartResolver.resolveFirst(it.firstChild) }
        return head
            ?.parent
            ?.takeIf { it.elementType in DartResolver.CLASSES }
    }

    /** `a[i]`, or the target of the cascade for `a..[i]`. */
    private fun indexed(access: PsiElement): PsiElement? {
        val first = access
            .firstChild
            ?.takeIf { it.firstChild != null }
        return first
            ?: PsiTreeUtil.findFirstParent(
                access,
            ) { it.isA(E.CASCADE_REFERENCE_EXPRESSION) }?.parent?.firstChild
    }

    /** `var x = …;` has the type of its value; the variable of `for (final x in xs)` the element type of `xs`. */
    private fun initializer(variable: PsiElement): DartType? {
        val owner = variable.parent ?: return null
        if (owner.isA(E.FOR_IN_PART)) return iterated(owner)
        val value = owner
            .child(E.VAR_INIT)
            ?.lastChild
        return of(value)
    }

    /**
     * What an element adds: itself, an entry, the elements of a spread, those of the branches of an `if` or of the body
     * of a `for`.
     */
    private fun item(element: PsiElement): List<DartType?>? {
        val content = element.firstChild ?: return null
        return when (content.elementType) {
            E.FOR_ELEMENT,
            E.IF_ELEMENT -> items(content)
            E.MAP_ENTRY -> {
                val key = of(content.firstChild)
                val value = of(content.lastChild)
                listOf(key, value)
            }
            E.SPREAD_ELEMENT -> of(content.lastChild)?.let(::iterated)?.arguments
            else -> {
                val type = of(content)
                listOf(type)
            }
        }
    }

    /**
     * The types the elements of a collection literal have: one, or a key and a value. The first element that tells
     * gives them.
     */
    private fun items(literal: PsiElement): List<DartType?>? {
        return literal
            .childrenOf(E.ELEMENT)
            .firstNotNullOfOrNull { element -> item(element)?.takeIf { types -> types.any { it != null } } }
    }

    private fun iterated(loop: PsiElement): DartType? {
        return of(loop.lastChild)
            ?.arguments
            ?.firstOrNull()
    }

    /** A spread collection as the `Iterable` it is, for its element type; a `Map` stays one, for its key and value. */
    private fun iterated(spread: DartType): DartType {
        return core(spread.declaration, "Iterable")?.let { asInstanceOf(spread, it.declaration) } ?: spread
    }

    /** The first thing [element] adds, through the `if` and `for` around it. */
    private fun leading(element: PsiElement?): PsiElement? {
        return generateSequence(
            element?.firstChild,
        ) { it.takeIf { e -> e.isA(E.FOR_ELEMENT) || e.isA(E.IF_ELEMENT) }?.child(E.ELEMENT)?.firstChild }
            .lastOrNull()
    }

    private fun literal(e: PsiElement): DartType? {
        return when (e.firstChild?.elementType) {
            T.NUMBER -> {
                val text = e.text
                val isDouble = !text.startsWith("0x", ignoreCase = true) && text.any { it in ".eE" }
                core(e, if (isDouble) "double" else "int")
            }
            T.kw("false"),
            T.kw("true") -> core(e, "bool")
            else -> null
        }
    }

    /** `a`, `a.b`, `f()`, `a.f()`, `A()`, `A.named()`: the type the last name gives. */
    private fun named(e: PsiElement): DartType? {
        val call = e.isA(E.CALL_EXPRESSION)
        val callee = if (call) e.firstChild else e
        val ref = DartResolver.lastName(callee) ?: return null
        // a setter and its getter share a name: the first target that has a type gives it
        return DartResolver
            .targets(ref)
            .firstNotNullOfOrNull { (target, owner) -> typeOf(target, owner, ref, call) }
    }

    /** What the operator [sign] of [type] returns, the one taking [count] operands: `-a` and `a - b` share a name. */
    private fun operator(
        type: DartType,
        sign: String,
        count: Int,
    ): DartType? {
        return DartResolver
            .members(type, sign)
            .filter { DartCalls.parameters(it.element.parent).size == count }
            .firstNotNullOfOrNull { (member, owner) -> declared(member, owner) }
    }

    /** Inside a class, its type parameters stand for themselves. */
    private fun parameters(declaration: PsiElement): List<DartType?> {
        return DartResolver
            .typeParameters(declaration)
            .map { null }
    }

    private fun returned(place: PsiElement): DartType? {
        val returnType = returnType(place)
        return resolve(returnType, emptyMap())
    }

    private fun typeOf(
        target: PsiElement,
        owner: DartType?,
        ref: DartRef,
        call: Boolean,
    ): DartType? {
        val declaration = target.parent ?: return null
        val expression = ref
            .outermost
            .parent
            .takeIf { call }
        if (declaration.isA(E.EXTENSION_DECLARATION)) return extended(declaration, expression)
        val callee = expression?.let(DartCalls::callee)
        val given = callee
            ?.let { DartCalls.inferred(expression, it) }
            .orEmpty()
        if (
            declaration.elementType in DartResolver.CLASSES
            || (call && declaration.elementType in DartResolver.CONSTRUCTORS)
        ) {
            val owning = PsiTreeUtil.findFirstParent(
                declaration,
                false,
            ) { it.elementType in DartResolver.CLASSES }
                ?: return null
            val read = DartResolver
                .typeParameters(owning)
                .map(given::get)
                .takeIf { arguments -> arguments.any { it != null } }
                .orEmpty()
            val arguments = explicit(ref).ifEmpty { read }
            return DartType(owning, arguments)
        }
        if (call && declaration.elementType !in RETURNING) return DartCalls.called(target, owner)
        return declared(target, owner, given)
    }
}

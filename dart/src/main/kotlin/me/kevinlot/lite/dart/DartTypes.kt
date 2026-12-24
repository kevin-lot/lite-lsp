package me.kevinlot.lite.dart

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.upstream.DartTokenTypes as T

/**
 * A class, mixin, enum or extension type with its type arguments: `List<Shape>` is `List` with `[Shape]`. A record is its type as written
 * (`(A, {B b})`) or its literal, with the type parameters known there in [scope].
 */
data class DartType(
    val declaration: PsiElement,
    val arguments: List<DartType?> = emptyList(),
    val scope: Map<PsiElement, DartType?> = emptyMap(),
) {
    val isRecord: Boolean
        get() = declaration.isA(T.RECORD) || declaration.isA(T.RECORD_TYPE)

    val name: String?
        get() = declaration.child(T.COMPONENT_NAME)?.text
}

/** Types of expressions, as far as they are written: declared types, constructor calls, return types, initializers. */
object DartTypes {
    private val GUARD = RecursionGuard()
    val FUTURES = setOf("Future", "FutureOr")
    private val BINARY = setOf(T.ADDITIVE_EXPRESSION, T.BITWISE_EXPRESSION, T.MULTIPLICATIVE_EXPRESSION, T.SHIFT_EXPRESSION)
    private val BOOLEAN = setOf(T.COMPARE_EXPRESSION, T.IS_EXPRESSION, T.LOGIC_AND_EXPRESSION, T.LOGIC_OR_EXPRESSION)
    private val OPERATORS = setOf(T.ADDITIVE_OPERATOR, T.BITWISE_OPERATOR, T.MULTIPLICATIVE_OPERATOR, T.SHIFT_OPERATOR)
    private val RETURNING = setOf(
        T.FUNCTION_DECLARATION_WITH_BODY,
        T.FUNCTION_DECLARATION_WITH_BODY_OR_NATIVE,
        T.GETTER_DECLARATION,
        T.METHOD_DECLARATION,
    )

    /** [extension] as it applies to [receiver]: with the type arguments its `on` type takes there, or null when it is another type. */
    fun applied(
        extension: PsiElement,
        receiver: DartType,
    ): DartType? {
        val open = DartResolver.typeParameters(extension)
        if (extendedClass(extension)?.let { asInstanceOf(receiver, it) == null } == true) return null
        val bound = HashMap<PsiElement, DartType?>()
        val onType = extension.child(T.TYPE)
        DartCalls.unify(onType, receiver, bound, open)
        val arguments = open.map(bound::get)
        return DartType(extension, arguments)
    }

    /** The types a `<…>` list writes. */
    fun arguments(
        list: PsiElement?,
        bindings: Map<PsiElement, DartType?>,
    ): List<DartType?> = list?.child(T.TYPE_LIST)?.childrenOf(T.TYPE).orEmpty().map { resolve(it, bindings) }

    /** [type] seen as an instance of [declaration], one of its supertypes: a `List<Shape>` as an `Iterable` is `Iterable<Shape>`. */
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
    ): Map<PsiElement, DartType?> = parameters.mapIndexed { index, parameter -> parameter to arguments.getOrNull(index) }.toMap()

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
        val written = declaration.child(T.TYPE)
        return when (declaration.elementType) {
            T.VAR_ACCESS_DECLARATION -> resolve(written, bindings) ?: initializer(declaration)
            T.VAR_DECLARATION_LIST_PART -> {
                val shared = declaration
                    .parent
                    ?.child(T.VAR_ACCESS_DECLARATION)
                    ?.child(T.TYPE)
                resolve(shared, bindings) ?: of(declaration.child(T.VAR_INIT)?.lastChild)
            }
            T.SIMPLE_FORMAL_PARAMETER -> resolve(written, bindings) ?: DartCalls.closureParameter(declaration)
            T.VARIABLE_PATTERN -> resolve(written, bindings) ?: DartPatterns.matched(declaration)
            T.CONSTANT_PATTERN -> DartPatterns.matched(declaration)
            T.RECORD_FIELD -> of(declaration.lastChild)
            T.RECORD_TYPE_FIELD,
            T.RECORD_TYPE_NAMED_FIELD -> resolve(written, bindings)
            in RETURNING -> {
                val returnType = declaration
                    .child(T.RETURN_TYPE)
                    ?.child(T.TYPE)
                resolve(returnType, bindings)
            }
            T.ENUM_CONSTANT_DECLARATION -> declaration.parent?.let { DartType(it) }
            T.CATCH_PART -> {
                val caught = declaration
                    .parent
                    ?.child(T.TYPE)
                resolve(caught, bindings).takeIf { declaration.child(T.COMPONENT_NAME) == name }
            }
            T.FOR_IN_PART -> iterated(declaration)
            else -> null
        }
    }

    /** The type [expression] is given to, when one is written: the variable it initializes, the result of its function, its parameter. */
    fun expected(expression: PsiElement?): DartType? {
        val holder = expression?.parent ?: return null
        return when (holder.elementType) {
            T.ARGUMENT_LIST,
            T.NAMED_ARGUMENT -> DartCalls.parameterType(expression)
            T.ASSIGN_EXPRESSION -> of(holder.firstChild).takeIf { holder.firstChild != expression }
            T.FUNCTION_BODY,
            T.RETURN_STATEMENT -> returned(holder)
            T.PARENTHESIZED_EXPRESSION -> expected(holder)
            T.VAR_INIT -> {
                val type = holder
                    .parent
                    ?.child(T.VAR_ACCESS_DECLARATION)
                    ?.child(T.TYPE)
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

    fun of(expression: PsiElement?): DartType? = GUARD.run(null) { expression?.let(::compute) }

    /** The type a `type` node writes; [bindings] are the type parameters known from the receiver (`E` of a `List<Shape>`). */
    fun resolve(
        type: PsiElement?,
        bindings: Map<PsiElement, DartType?>,
    ): DartType? {
        type
            ?.child(T.RECORD_TYPE)
            ?.let { return DartType(it, scope = bindings) }
        val simple = simpleType(type) ?: return null
        val target = DartResolver.resolveFirst(simple.firstChild) ?: return null
        val declaration = target.parent ?: return null
        return when (declaration.elementType) {
            T.TYPE_PARAMETER -> bindings[target]
            T.FUNCTION_TYPE_ALIAS -> {
                GUARD.run(null) {
                    val aliased = declaration.child(T.TYPE)
                    resolve(aliased, emptyMap())
                }
            }
            in DartResolver.CLASSES -> {
                val typeArguments = simple.child(T.TYPE_ARGUMENTS)
                val arguments = arguments(typeArguments, bindings)
                DartType(declaration, arguments)
            }
            else -> null
        }
    }

    /** The return type of the function around [place], as written, the value of its `Future` when it is one; none inside a closure. */
    fun returnType(place: PsiElement): PsiElement? {
        val function = PsiTreeUtil.findFirstParent(place) { it.elementType in RETURNING || it.isA(T.FUNCTION_EXPRESSION) }
        val written = function
            ?.takeIf { it.elementType in RETURNING }
            ?.child(T.RETURN_TYPE)
            ?.child(T.TYPE)
        val future = written
            ?.child(T.SIMPLE_TYPE)
            ?.takeIf { it.firstChild?.text in FUTURES }
        return future
            ?.child(T.TYPE_ARGUMENTS)
            ?.child(T.TYPE_LIST)
            ?.child(T.TYPE)
            ?: written
    }

    /** The `SIMPLE_TYPE` node [type] is, or the one it holds. */
    fun simpleType(type: PsiElement?): PsiElement? = type?.child(T.SIMPLE_TYPE) ?: type?.takeIf { it.isA(T.SIMPLE_TYPE) }

    /** The superclass, mixins and interfaces of [type] (`on` types of a mixin), else `Object`. */
    fun supertypes(type: DartType): List<DartType> {
        val bindings = bindings(type)
        val declaration = type.declaration
        val application = declaration.child(T.MIXIN_APPLICATION)
        val lists = listOf(T.MIXINS, T.INTERFACES, T.ON_MIXINS).flatMap { kind ->
            val own = declaration.child(kind)
            val applied = application?.child(kind)
            listOfNotNull(own, applied)
        }
        val superclass = declaration
            .child(T.SUPERCLASS)
            ?.child(T.TYPE)
        val written = (
            listOfNotNull(superclass)
            + application?.childrenOf(T.TYPE).orEmpty()
            + lists.flatMap { it.child(T.TYPE_LIST)?.childrenOf(T.TYPE).orEmpty() }
        )
        val found = written.mapNotNull { resolve(it, bindings) }
        val root = if (declaration.isA(T.ENUM_DEFINITION)) "Enum" else "Object"
        return found.ifEmpty {
            val rootType = core(declaration, root)?.takeIf { it.declaration != declaration }
            listOfNotNull(rootType)
        }
    }

    /** `a + b` gives what `operator +` of the type of `a` returns; `int + int` is an `int`, not the `num` that `num` declares. */
    private fun binary(e: PsiElement): DartType? {
        val operands = e
            .children
            .filter { it.elementType !in OPERATORS }
        val leftOperand = operands.firstOrNull()
        val left = of(leftOperand) ?: return null
        val sign = e
            .children
            .firstOrNull { it.elementType in OPERATORS }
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
        val typeArguments = e.child(T.TYPE_ARGUMENTS)
        val written = arguments(typeArguments, emptyMap())
        val types = written.ifEmpty { items(e).orEmpty() }
        val firstElement = e.child(T.ELEMENT)
        val first = leading(firstElement)
        val set = types.size == 1 || (types.isEmpty() && first != null && !first.isA(T.MAP_ENTRY))
        val name = if (set) "Set" else "Map"
        return core(e, name)?.copy(arguments = types)
    }

    private fun compute(e: PsiElement): DartType? {
        return when (e.elementType) {
            T.REFERENCE_EXPRESSION,
            T.CALL_EXPRESSION -> named(e)
            T.NEW_EXPRESSION,
            T.CONST_OBJECT_EXPRESSION -> created(e)
            T.THIS_EXPRESSION -> {
                DartResolver
                    .enclosingType(e)
                    ?.let {
                        val own = parameters(it.declaration)
                        DartType(it.declaration, own)
                    }
            }
            T.SUPER_EXPRESSION -> DartResolver.enclosingType(e)?.let(::supertypes)?.firstOrNull()
            T.AWAIT_EXPRESSION ->
                of(e.lastChild)?.let { future -> future.arguments.firstOrNull().takeIf { future.name in FUTURES } ?: future }
            T.AS_EXPRESSION -> {
                val type = e.child(T.TYPE)
                resolve(type, emptyMap())
            }
            T.PARENTHESIZED_EXPRESSION,
            T.SUFFIX_EXPRESSION,
            T.VALUE_EXPRESSION,
            T.IF_NULL_EXPRESSION -> {
                val inner = e
                    .children
                    .firstOrNull()
                of(inner)
            }
            T.TERNARY_EXPRESSION -> {
                val branch = e
                    .children
                    .getOrNull(1)
                of(branch)
            }
            T.ARRAY_ACCESS_EXPRESSION -> {
                val target = indexed(e)
                of(target)?.let { operator(it, "[]", 1) ?: it.arguments.lastOrNull() }
            }
            T.ASSIGN_EXPRESSION -> of(e.lastChild)
            in BINARY -> binary(e)
            in BOOLEAN -> core(e, "bool")
            T.PREFIX_EXPRESSION -> core(e, "bool").takeIf { e.firstChild?.text == "!" } ?: of(e.lastChild)
            T.SET_OR_MAP_LITERAL_EXPRESSION -> braces(e)
            T.SWITCH_EXPRESSION -> {
                val value = e
                    .child(T.SWITCH_EXPRESSION_CASE)
                    ?.lastChild
                of(value)
            }
            T.STRING_LITERAL_EXPRESSION -> core(e, "String")
            T.LIST_LITERAL_EXPRESSION -> {
                val element = elementType(e)
                core(e, "List")?.copy(arguments = listOf(element))
            }
            T.LITERAL_EXPRESSION -> literal(e)
            else -> null
        }
    }

    private fun created(e: PsiElement): DartType? {
        e
            .child(T.TYPE)
            ?.let { return resolve(it, emptyMap()) }
        val name = e
            .children
            .firstOrNull { it is DartRef }
            ?: return null
        val named = DartResolver
            .resolveFirst(name)
            ?.parent
        val target = named?.takeIf { it.elementType in DartResolver.CLASSES } ?: return null
        val typeArguments = e.child(T.TYPE_ARGUMENTS)
        val arguments = arguments(typeArguments, emptyMap())
        return DartType(target, arguments)
    }

    private fun elementType(list: PsiElement): DartType? {
        val typeArguments = list.child(T.TYPE_ARGUMENTS)
        return arguments(typeArguments, emptyMap()).firstOrNull() ?: items(list)?.firstOrNull()
    }

    /** `List<int>.filled(…)`, `Box<Shape>()`: the type arguments written after the name. */
    private fun explicit(ref: DartRef): List<DartType?> {
        return ref
            .outermost
            .nextSibling
            ?.takeIf { it.isA(T.TYPE_ARGUMENTS) }
            .let { arguments(it, emptyMap()) }
    }

    /** `Ext(x)` is the extension applied to `x`, `Ext` alone the holder of its static members. */
    private fun extended(
        extension: PsiElement,
        call: PsiElement?,
    ): DartType {
        val receiver = call
            ?.child(T.ARGUMENTS)
            ?.child(T.ARGUMENT_LIST)
            ?.children
            ?.firstOrNull()
            ?.let(::of)
        return receiver?.let { applied(extension, it) } ?: DartType(extension)
    }

    /** The class [extension] is `on`; none for a type parameter (`on T`), a function or a record type. */
    private fun extendedClass(extension: PsiElement): PsiElement? {
        val head = extension
            .child(T.TYPE)
            ?.child(T.SIMPLE_TYPE)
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
        return first ?: PsiTreeUtil.findFirstParent(access) { it.isA(T.CASCADE_REFERENCE_EXPRESSION) }?.parent?.firstChild
    }

    /** `var x = …;` has the type of its value; the variable of `for (final x in xs)` the element type of `xs`. */
    private fun initializer(variable: PsiElement): DartType? {
        val owner = variable.parent ?: return null
        if (owner.isA(T.FOR_IN_PART)) return iterated(owner)
        val value = owner
            .child(T.VAR_INIT)
            ?.lastChild
        return of(value)
    }

    /** What an element adds: itself, an entry, the elements of a spread, those of the branches of an `if` or of the body of a `for`. */
    private fun item(element: PsiElement): List<DartType?>? {
        val content = element.firstChild ?: return null
        return when (content.elementType) {
            T.FOR_ELEMENT,
            T.IF_ELEMENT -> items(content)
            T.MAP_ENTRY -> {
                val key = of(content.firstChild)
                val value = of(content.lastChild)
                listOf(key, value)
            }
            T.SPREAD_ELEMENT -> of(content.lastChild)?.let(::iterated)?.arguments
            else -> {
                val type = of(content)
                listOf(type)
            }
        }
    }

    /** The types the elements of a collection literal have: one, or a key and a value. The first element that tells gives them. */
    private fun items(literal: PsiElement): List<DartType?>? {
        return literal
            .childrenOf(T.ELEMENT)
            .firstNotNullOfOrNull { element -> item(element)?.takeIf { types -> types.any { it != null } } }
    }

    private fun iterated(loop: PsiElement): DartType? = of(loop.lastChild)?.arguments?.firstOrNull()

    /** A spread collection as the `Iterable` it is, for its element type; a `Map` stays one, for its key and value. */
    private fun iterated(spread: DartType): DartType {
        return core(spread.declaration, "Iterable")?.let { asInstanceOf(spread, it.declaration) } ?: spread
    }

    /** The first thing [element] adds, through the `if` and `for` around it. */
    private fun leading(element: PsiElement?): PsiElement? {
        return generateSequence(
            element?.firstChild,
        ) { it.takeIf { e -> e.isA(T.FOR_ELEMENT) || e.isA(T.IF_ELEMENT) }?.child(T.ELEMENT)?.firstChild }
            .lastOrNull()
    }

    private fun literal(e: PsiElement): DartType? {
        return when (e.firstChild?.elementType) {
            T.FALSE,
            T.TRUE -> core(e, "bool")
            T.HEX_NUMBER -> core(e, "int")
            T.NUMBER -> {
                val name = if ('.' in e.text) "double" else "int"
                core(e, name)
            }
            T.RECORD -> e.firstChild?.let { DartType(it) }
            else -> null
        }
    }

    /** `a`, `a.b`, `f()`, `a.f()`, `A()`, `A.named()`: the type the last name gives. */
    private fun named(e: PsiElement): DartType? {
        val call = e.isA(T.CALL_EXPRESSION)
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
    private fun parameters(declaration: PsiElement): List<DartType?> = DartResolver.typeParameters(declaration).map { null }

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
        if (declaration.isA(T.EXTENSION_DECLARATION)) return extended(declaration, expression)
        val callee = expression?.let(DartCalls::callee)
        val given = callee
            ?.let { DartCalls.inferred(expression, it) }
            .orEmpty()
        if (declaration.elementType in DartResolver.CLASSES || (call && declaration.elementType in DartResolver.CONSTRUCTORS)) {
            val owning = PsiTreeUtil.findFirstParent(declaration, false) { it.elementType in DartResolver.CLASSES } ?: return null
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

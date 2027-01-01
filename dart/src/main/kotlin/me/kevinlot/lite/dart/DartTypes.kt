package me.kevinlot.lite.dart

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.LiteType
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.TypeHierarchy
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

/** Types of expressions, as far as they are written: declared types, constructor calls, return types, initializers. */
object DartTypes {
    /** The receivers that one level of recursion reads: with the depth of the guard, 2 048 calls in a chain. */
    private const val STEP = 32
    private val ALIAS_GUARD = RecursionGuard(maxRuns = 1_000)
    private val GUARD = RecursionGuard()
    val METHODS = setOf(
        E.FUNCTION_DECLARATION,
        E.METHOD_DECLARATION,
    )
    private val RETURNING = METHODS + E.GETTER_DECLARATION
    private val RUNNING = METHODS + DartResolver.CLASSES + DartResolver.CONSTRUCTORS

    /** The expressions whose value is one of theirs: what they are given to is what it is given to. */
    val TRANSPARENT = setOf(
        E.IF_NULL_EXPRESSION,
        E.PARENTHESIZED_EXPRESSION,
        E.TERNARY_EXPRESSION,
    )
    private val TYPE = Key.create<CachedValue<DartType>>("lite.dart.type")
    private val WRITTEN = setOf(
        E.FUNCTION_TYPE,
        E.RECORD_TYPE,
        E.SIMPLE_TYPE,
    )

    /** [extension] as it applies to [receiver], with the arguments found there. Null when it is on another type. */
    fun applied(
        extension: PsiElement,
        receiver: DartType,
    ): DartType.Cls? {
        val extended = extendedType(extension)
        if (!extended.accepts(TypeHierarchy(receiver))) return null
        val open = DartResolver.typeParameters(extension)
        return DartType.Cls(
            extension,
            arguments(open, extended.match(receiver)),
        )
    }

    /** The types a `<…>` list writes. */
    fun arguments(
        list: PsiElement?,
        bindings: TypeBindings<DartType> = TypeBindings(),
    ): List<DartType> {
        return list
            ?.childrenOf(E.TYPE)
            .orEmpty()
            .map { resolve(it, bindings) }
    }

    /** What [found] has for each one of [parameters]. The code does not tell the others. */
    fun arguments(
        parameters: List<PsiElement>,
        found: TypeBindings<DartType>,
    ): List<DartType> {
        return parameters.map { found[it] ?: DartType.Param(it, isFree = true) }
    }

    /** A class of `dart:core`, when the SDK is known. */
    fun core(
        place: PsiElement,
        name: String,
    ): DartType.Cls? {
        val file = place.containingFile as? DartFile ?: return null
        return DartLibraries
            .resolveUri(file, DartUri.CORE)
            ?.let { DartLibraries.exported(it, name) }
            ?.firstOrNull()
            ?.parent
            ?.let { DartType.Cls(it) }
    }

    /** The type of what [name] declares, [owner] being the type it is a member of. */
    fun declared(
        name: PsiElement,
        owner: DartType?,
        given: TypeBindings<DartType> = TypeBindings(),
    ): DartType {
        val declaration = name.parent ?: return DartType.Unknown
        val bindings = (owner?.bindings ?: TypeBindings()) + given
        return when (declaration.elementType) {
            E.CATCH_PART -> {
                val caught = declaration
                    .parent
                    ?.child(E.TYPE)
                    ?.takeIf { declaration.child(E.COMPONENT_NAME) == name }
                resolve(caught, bindings)
            }
            E.ENUM_CONSTANT_DECLARATION -> DartResolver.enclosingType(declaration) ?: DartType.Unknown
            E.FOR_IN_PART -> iterated(declaration)
            E.RECORD_FIELD -> of(declaration.lastChild)
            E.RECORD_TYPE_FIELD,
            E.RECORD_TYPE_NAMED_FIELD,
            in RETURNING -> written(declaration, bindings)
            E.FUNCTION_FORMAL_PARAMETER,
            E.SIMPLE_FORMAL_PARAMETER ->
                written(declaration, bindings).orElse { DartCalls.closureParameter(declaration) }
            E.VARIABLE_PATTERN -> written(declaration, bindings).orElse { DartPatterns.matched(declaration) }
            E.VAR_ACCESS_DECLARATION -> written(declaration, bindings).orElse { initializer(declaration) }
            E.VAR_DECLARATION_LIST_PART ->
                written(declaration, bindings).orElse { of(declaration.child(E.VAR_INIT)?.lastChild) }
            else -> DartType.Unknown
        }
    }

    /**
     * The type [expression] is given to, when one is written: of the variable, of the parameter, of the result of its
     * function, or of the elements of the typed collection around it.
     */
    fun expected(expression: PsiElement?): DartType {
        val holder = expression?.parent ?: return DartType.Unknown
        return when (holder.elementType) {
            E.ARGUMENTS,
            E.NAMED_ARGUMENT -> DartCalls.parameterType(expression)
            E.ASSIGN_EXPRESSION -> {
                val assigned = holder
                    .firstChild
                    .takeIf { it != expression }
                of(assigned)
            }
            E.ELEMENT,
            E.MAP_ENTRY -> element(holder)
            E.FUNCTION_BODY,
            E.RETURN_STATEMENT -> resolve(returnType(holder))
            in TRANSPARENT -> expected(holder)
            E.VAR_INIT -> {
                val variable = holder
                    .parent
                    ?.child(E.VAR_ACCESS_DECLARATION)
                    ?: holder.parent
                variable
                    ?.let(::written)
                    ?: DartType.Unknown
            }
            else -> DartType.Unknown
        }
    }

    /** [extension] is `on` a subtype of what [other] is on: it wins when both apply. */
    fun isMoreSpecific(
        extension: PsiElement,
        other: PsiElement,
    ): Boolean {
        val own = extendedType(extension)
        val theirs = extendedType(other)
        return theirs.accepts(TypeHierarchy(own)) && !own.accepts(TypeHierarchy(theirs))
    }

    /** The receivers come first, from the start of the chain: its length does not make the recursion deep. */
    fun of(expression: PsiElement?): DartType {
        expression ?: return DartType.Unknown
        generateSequence(receiver(expression), ::receiver)
            .take(STEP)
            .toList()
            .asReversed()
            .forEach { val _ = cached(it) }
        return cached(expression)
    }

    /**
     * The type that [type] writes, a `type` node or what it holds; [bindings] are the type parameters known from the
     * receiver (`E` of a `List<Shape>`).
     */
    fun resolve(
        type: PsiElement?,
        bindings: TypeBindings<DartType> = TypeBindings(),
    ): DartType {
        return when (type?.elementType) {
            E.FUNCTION_TYPE -> {
                val own = bindings + free(type, bindings)
                val parameters = type
                    .child(E.PARAMETER_TYPE_LIST)
                    ?.childrenOf(E.PARAMETER_TYPE)
                    .orEmpty()
                    .map { resolve(it.child(E.TYPE), own) }
                val result = type
                    .children
                    .firstOrNull { it.elementType in WRITTEN }
                sized(DartType.Function(
                    parameters,
                    resolve(result, own),
                ))
            }
            E.RECORD_TYPE -> sized(DartType.Record(type, bindings))
            E.SIMPLE_TYPE -> simple(type, bindings)
            E.TYPE -> {
                val content = type
                    .children
                    .firstOrNull { it.elementType in WRITTEN }
                resolve(content, bindings)
            }
            else -> DartType.Unknown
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
            ?.takeIf { DartType.isFuture(it.firstChild?.text) }
        return future
            ?.child(E.TYPE_ARGUMENTS)
            ?.child(E.TYPE)
            ?: written
    }

    /** What [declaration] writes for its name: its type, its result, or a function for `R f(A a)`. */
    fun written(
        declaration: PsiElement,
        bindings: TypeBindings<DartType> = TypeBindings(),
    ): DartType {
        return when (declaration.elementType) {
            E.FUNCTION_FORMAL_PARAMETER -> function(declaration, bindings)
            E.VAR_DECLARATION_LIST_PART -> {
                val shared = declaration
                    .parent
                    ?.child(E.VAR_ACCESS_DECLARATION)
                    ?.child(E.TYPE)
                resolve(shared, bindings)
            }
            in RETURNING -> {
                val result = declaration
                    .child(E.RETURN_TYPE)
                    ?.child(E.TYPE)
                resolve(result, bindings)
            }
            else -> resolve(declaration.child(E.TYPE), bindings)
        }
    }

    /**
     * `a + b` gives what `operator +` of the type of `a` returns; `int + int` is an `int`, not the `num` that `num`
     * declares.
     */
    private fun binary(e: PsiElement): DartType {
        val operands = e
            .children
            .filter { !it.isA(E.OPERATOR) }
        val sign = e
            .child(E.OPERATOR)
            ?.text
            ?: return DartType.Unknown
        val leftOperand = operands.firstOrNull() ?: return DartType.Unknown
        val left = of(leftOperand)
        val result = operator(leftOperand, left, sign)
        if (result.name != "num") return result
        val right = of(operands.getOrNull(1))
        return listOf(left, right)
            .firstOrNull { it.name == "double" }
            ?: left.takeIf { it.name == "int" && right.name == "int" }
            ?: result
    }

    /** `{a}` is a `Set`, `{k: v}` and `{}` a `Map`, unless the type arguments say otherwise. */
    private fun braces(e: PsiElement): DartType? {
        val types = arguments(e.child(E.TYPE_ARGUMENTS)).ifEmpty { items(e).orEmpty() }
        val firstElement = e.child(E.ELEMENT)
        val first = leading(firstElement)
        val set = types.size == 1 || (types.isEmpty() && first != null && !first.isA(E.MAP_ENTRY))
        if (set) return collection(
            e,
            "Set",
            types.ifEmpty { listOf(DartType.Unknown) },
        )
        return collection(
            e,
            "Map",
            types.ifEmpty { listOf(DartType.Unknown, DartType.Unknown) },
        )
    }

    /** A closure reads the receiver of its call again: without the cache, each call of a chain doubles the work. */
    private fun cached(expression: PsiElement): DartType {
        return GUARD.run(
            DartType.Unknown,
        ) { LiteCache.cachedNonRecursive(
            expression,
            TYPE,
            DartLibraryOracle,
            DartType.Unknown,
        ) { compute(expression) ?: DartType.Unknown } }
    }

    private fun collection(
        place: PsiElement,
        name: String,
        arguments: List<DartType>,
    ): DartType? {
        return core(place, name)
            ?.copy(arguments = arguments)
            ?.let(::sized)
    }

    private fun compute(e: PsiElement): DartType? {
        return when (e.elementType) {
            E.ARRAY_ACCESS_EXPRESSION -> {
                val target = indexed(e) ?: return null
                val type = of(target)
                operator(target, type, "[]").orElse { lastArgument(type) }
            }
            E.AS_EXPRESSION -> resolve(e.child(E.TYPE))
            E.ASSIGN_EXPRESSION -> of(e.lastChild)
            E.AWAIT_EXPRESSION -> of(e.lastChild).awaited()
            E.BINARY_EXPRESSION -> binary(e)
            E.CALL_EXPRESSION,
            E.REFERENCE_EXPRESSION -> named(e)
            E.COMPARE_EXPRESSION -> core(e, "bool")
            E.FUNCTION_EXPRESSION -> sized(DartCalls.closure(e))
            E.IF_NULL_EXPRESSION -> firstKnown(e.children.asList())
            E.LIST_LITERAL_EXPRESSION -> {
                val element = arguments(e.child(E.TYPE_ARGUMENTS)).firstOrNull() ?: items(e)?.firstOrNull()
                collection(
                    e,
                    "List",
                    listOf(element ?: DartType.Unknown),
                )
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
            E.RECORD -> DartType.Record(e)
            E.SET_OR_MAP_LITERAL_EXPRESSION -> braces(e)
            E.STRING_LITERAL_EXPRESSION -> core(e, "String")
            E.SUPER_EXPRESSION -> DartResolver.enclosingType(e)?.supertypes()?.firstOrNull()
            E.SWITCH_EXPRESSION -> {
                val value = e
                    .child(E.SWITCH_EXPRESSION_CASE)
                    ?.lastChild
                of(value)
            }
            E.TERNARY_EXPRESSION -> firstKnown(e.children.drop(1))
            E.THIS_EXPRESSION -> {
                val extension = PsiTreeUtil.findFirstParent(e) { it.isA(E.EXTENSION_DECLARATION) }
                DartResolver.enclosingType(e) ?: extension?.let(::extendedType)
            }
            else -> null
        }
    }

    private fun created(e: PsiElement): DartType? {
        e
            .child(E.TYPE)
            ?.let { return resolve(it) }
        val name = e
            .children
            .firstOrNull { it is DartRef }
            ?: return null
        val named = DartResolver
            .resolveFirst(name)
            ?.parent
        val target = named?.takeIf { it.elementType in DartResolver.CLASSES } ?: return null
        return DartType.Cls(
            target,
            arguments(e.child(E.TYPE_ARGUMENTS)),
        )
    }

    /** `<A>[…]`, `<String, A>{…}`: the last type argument of the literal around [holder]. */
    private fun element(holder: PsiElement): DartType {
        val literal = PsiTreeUtil.findFirstParent(
            holder,
        ) { it.isA(E.LIST_LITERAL_EXPRESSION) || it.isA(E.SET_OR_MAP_LITERAL_EXPRESSION) }
        val type = literal
            ?.child(E.TYPE_ARGUMENTS)
            ?.childrenOf(E.TYPE)
            ?.lastOrNull()
        return resolve(type)
    }

    /** `List<int>.filled(…)`, `Box<Shape>()`: the type arguments written after the name. */
    private fun explicit(ref: DartRef): List<DartType> {
        return ref
            .outermost
            .nextSibling
            ?.takeIf { it.isA(E.TYPE_ARGUMENTS) }
            .let { arguments(it) }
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
        return receiver?.let { applied(extension, it) } ?: DartType.Cls(extension)
    }

    private fun extendedType(extension: PsiElement): DartType {
        return resolve(extension.child(E.TYPE))
    }

    private fun firstKnown(expressions: List<PsiElement>): DartType {
        return expressions.fold<PsiElement, DartType>(
            DartType.Unknown,
        ) { found, e -> found.orElse { of(e) } }
    }

    /** The type parameters of [function] itself: only a call tells them, but the ones of a `typedef` are [known]. */
    private fun free(
        function: PsiElement,
        known: TypeBindings<DartType>,
    ): TypeBindings<DartType> {
        val open = DartResolver.typeParameters(function)
        return TypeBindings.of(open, arguments(open, known))
    }

    /** `R name(A a)`: a function, a method, a function-typed parameter, or a `typedef` in its older form. */
    private fun function(
        owner: PsiElement,
        bindings: TypeBindings<DartType>,
    ): DartType {
        val own = bindings + free(owner, bindings)
        val parameters = DartCalls
            .parameters(owner)
            .map { DartCalls.typeOf(it, own) }
        val result = owner
            .child(E.RETURN_TYPE)
            ?.child(E.TYPE)
        return sized(DartType.Function(
            parameters,
            resolve(result, own),
        ))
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
    private fun initializer(variable: PsiElement): DartType {
        val owner = variable.parent ?: return DartType.Unknown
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
    private fun item(element: PsiElement): List<DartType>? {
        val content = element.firstChild ?: return null
        return when (content.elementType) {
            E.FOR_ELEMENT,
            E.IF_ELEMENT -> items(content)
            E.MAP_ENTRY -> {
                val key = of(content.firstChild)
                val value = of(content.lastChild)
                listOf(key, value)
            }
            E.SPREAD_ELEMENT -> spread(of(content.lastChild))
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
    private fun items(literal: PsiElement): List<DartType>? {
        return literal
            .childrenOf(E.ELEMENT)
            .firstNotNullOfOrNull { element -> item(element)?.takeIf { types -> types.any { it.isKnown } } }
    }

    private fun iterated(loop: PsiElement): DartType {
        return of(loop.lastChild).elementType() ?: DartType.Unknown
    }

    /** Without the SDK, `a[i]` gives the value of a map or the element of a list. */
    private fun lastArgument(type: DartType): DartType {
        return (type as? DartType.Cls)
            ?.arguments
            ?.lastOrNull()
            ?: DartType.Unknown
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
        val types = DartResolver
            .targets(ref)
            .map { (target, owner) -> typeOf(target, owner, ref, call) }
        return DartType.best(types)
    }

    /** What `a + b` or `a[b]` returns, [operand] being the `a` of [type]: `-a` and `a - b` share a name. */
    private fun operator(
        operand: PsiElement,
        type: DartType,
        sign: String,
    ): DartType {
        val types = DartResolver
            .membersOf(operand, type, sign)
            .filter { DartCalls.parameters(it.element.parent).size == 1 }
            .map { (member, owner) -> declared(member, owner) }
        return DartType.best(types)
    }

    /** The expression whose type [e] needs first: `a` for `a.b()`, `a[0]`, `a!` and `a + b`. */
    private fun receiver(e: PsiElement): PsiElement? {
        return when (e.elementType) {
            E.ARRAY_ACCESS_EXPRESSION -> indexed(e)
            E.BINARY_EXPRESSION,
            E.PARENTHESIZED_EXPRESSION,
            E.SUFFIX_EXPRESSION,
            E.VALUE_EXPRESSION -> e.children.firstOrNull()
            E.CALL_EXPRESSION -> DartResolver.lastName(e.firstChild)?.let(DartResolver::receiverOf)
            E.REFERENCE_EXPRESSION -> DartResolver.lastName(e)?.let(DartResolver::receiverOf)
            else -> null
        }
    }

    /** The type that a name writes: a class, a type parameter, or what a `typedef` names. */
    private fun simple(
        type: PsiElement,
        bindings: TypeBindings<DartType>,
    ): DartType {
        val target = DartResolver.resolveFirst(type.firstChild) ?: return DartType.Unknown
        val declaration = target.parent ?: return DartType.Unknown
        return when (declaration.elementType) {
            E.FUNCTION_TYPE_ALIAS -> ALIAS_GUARD.run(
                DartType.Unknown,
            ) {
                val parameters = DartResolver.typeParameters(declaration)
                val given = TypeBindings.of(
                    parameters,
                    arguments(type.child(E.TYPE_ARGUMENTS), bindings),
                )
                val own = TypeBindings.of(parameters, arguments(parameters, given))
                if (declaration.child(E.FORMAL_PARAMETER_LIST) != null) {
                    function(declaration, own)
                } else {
                    resolve(declaration.child(E.TYPE), own)
                }
            }
            E.TYPE_PARAMETER -> bindings[target] ?: DartType.Param(target)
            in DartResolver.CLASSES -> sized(DartType.Cls(
                declaration,
                arguments(type.child(E.TYPE_ARGUMENTS), bindings),
            ))
            else -> DartType.Unknown
        }
    }

    private fun sized(type: DartType): DartType {
        return type.takeIf { it.size <= LiteType.MAX_SIZE } ?: DartType.Unknown
    }

    /** What `...xs` adds: the key and the value of a map, else the element. */
    private fun spread(type: DartType): List<DartType> {
        return type
            .asMap()
            ?.arguments
            ?: listOfNotNull(type.elementType())
    }

    private fun typeOf(
        target: PsiElement,
        owner: DartType?,
        ref: DartRef,
        call: Boolean,
    ): DartType {
        val declaration = target.parent ?: return DartType.Unknown
        val expression = ref
            .outermost
            .parent
            .takeIf { call }
        if (declaration.isA(E.EXTENSION_DECLARATION)) return extended(declaration, expression)
        if (declaration.elementType !in RUNNING) {
            val type = declared(target, owner)
            if (expression == null) return type
            if (type is DartType.Function) return type.result
            val method = DartCalls.callMethod(type) ?: return DartType.Unknown
            return written(
                method.function,
                (method.owner?.bindings ?: TypeBindings()) + DartCalls.inferred(expression, method),
            )
        }
        val given = expression
            ?.let { DartCalls.callable(target, owner) }
            ?.let { DartCalls.inferred(expression, it) }
            ?: TypeBindings()
        if (declaration.elementType in METHODS) {
            if (call) return declared(target, owner, given)
            return function(
                declaration,
                owner?.bindings ?: TypeBindings(),
            )
        }
        // without a call, the name of a constructor is a function that Lite does not read
        if (!call && declaration.elementType in DartResolver.CONSTRUCTORS) return DartType.Unknown
        val owning = DartResolver
            .enclosingType(declaration)
            ?.decl
            ?: return DartType.Unknown
        val written = explicit(ref)
        val arguments = written.ifEmpty { arguments(
            DartResolver.typeParameters(owning),
            given,
        ) }
        return sized(DartType.Cls(owning, arguments))
    }
}

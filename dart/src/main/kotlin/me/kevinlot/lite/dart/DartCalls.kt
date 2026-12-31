package me.kevinlot.lite.dart

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

/** What a call runs: a function, method or constructor, and the type it is a member of. */
class DartCallee(
    val function: PsiElement,
    val owner: DartType?,
)

/**
 * A function type: the types of its parameters and of its result, as written, with the type arguments known around
 * them.
 */
class DartSignature(
    val parameters: List<PsiElement?>,
    val result: PsiElement?,
    val bindings: Map<PsiElement, DartType?>,
)

/**
 * Calls: the function that gets an argument list, the parameter of each argument, and the types they give. A closure
 * parameter gets the type that the function expects, and `T` of `map<T>` comes from what the closure returns.
 */
object DartCalls {
    private val ALIAS_GUARD = RecursionGuard()

    /**
     * What calling [target] gives when it is a variable: the result of its function type, or of the closure it holds.
     */
    fun called(
        target: PsiElement,
        owner: DartType?,
    ): DartType? {
        val declaration = target.parent ?: return null
        val type = declaration.child(E.TYPE)
        val bindings = DartTypes.bindings(owner)
        val written = signatureOf(type, bindings)
        if (written != null) return DartTypes.resolve(written.result, written.bindings)
        val value = declaration
            .parent
            ?.child(E.VAR_INIT)
            ?.lastChild
            ?.takeIf { declaration.isA(E.VAR_ACCESS_DECLARATION) && it.isA(E.FUNCTION_EXPRESSION) }
        return value?.let(::result)
    }

    /** The function the arguments of [call] are given to. */
    fun callee(call: PsiElement): DartCallee? {
        return when (call.elementType) {
            E.CALL_EXPRESSION,
            E.METADATA -> {
                val called = call
                    .firstChild
                    ?.takeIf { it is DartRef }
                    ?: call.children.firstOrNull()
                DartResolver
                    .lastName(called)
                    ?.let(DartResolver::targets)
                    ?.firstNotNullOfOrNull { (target, owner) -> callable(target, owner) }
            }
            E.INITIALIZER -> {
                val owner = DartResolver.enclosingType(call)
                val target = owner?.takeIf { call.child(E.THIS_EXPRESSION) != null }
                    ?: owner?.let(DartTypes::supertypes)?.firstOrNull()
                target?.let { type ->
                    val named = call
                        .children
                        .firstOrNull { it is DartRef }
                        ?.text
                    DartResolver
                        .constructor(type.declaration, named)
                        ?.let { DartCallee(it, type) }
                }
            }
            E.NEW_EXPRESSION -> {
                DartTypes
                    .of(call)
                    ?.let { type ->
                        val named = call
                            .children
                            .lastOrNull { it is DartRef && it.prevSibling.isA(T.DOT) }
                            ?.text
                        DartResolver
                            .constructor(type.declaration, named)
                            ?.let { DartCallee(it, type) }
                    }
            }
            else -> null
        }
    }

    /**
     * The type of the parameter [form] of a closure, when it writes none: that of the function type the closure is
     * given to.
     */
    fun closureParameter(form: PsiElement): DartType? {
        val closure = PsiTreeUtil
            .findFirstParent(form) { it.isA(E.FORMAL_PARAMETER_LIST) }
            ?.parent
            ?.takeIf { it.isA(E.FUNCTION_EXPRESSION) }
            ?: return null
        val index = parameters(closure).indexOfFirst { it.parent == form }
        val expected = expected(closure) ?: return null
        val parameter = expected
            .parameters
            .getOrNull(index)
        return DartTypes.resolve(parameter, expected.bindings)
    }

    /**
     * The type arguments of a call of [callee]: written (`f<int>()`), else read from the arguments. Those of a constructor are the type
     * parameters of its class. [closures] off leaves the closures out: their own parameters are typed from the rest.
     */
    fun inferred(
        call: PsiElement,
        callee: DartCallee,
        closures: Boolean = true,
    ): Map<PsiElement, DartType?> {
        val constructor = callee.function.elementType in DartResolver.CONSTRUCTORS
            || isUnnamedConstructor(callee.function)
        val generic = callee
            .owner
            ?.declaration
            ?.takeIf { constructor }
            ?: callee.function
        val open = DartResolver.typeParameters(generic)
        if (open.isEmpty()) return emptyMap()
        val typeArguments = call.child(E.TYPE_ARGUMENTS)
        val written = DartTypes.arguments(typeArguments, emptyMap())
        if (written.isNotEmpty()) return DartTypes.bindings(open, written)
        val known = HashMap<PsiElement, DartType?>()
        val base = DartTypes
            .bindings(callee.owner)
            .filterKeys { it !in open }
        val (functions, values) = filled(call, callee.function)
            .partition { (_, argument) -> argument.isA(E.FUNCTION_EXPRESSION) }
        values.forEach { (parameter, argument) ->
            val parameterType = typeOf(parameter)
            val argumentType = DartTypes.of(argument)
            unify(parameterType, argumentType, known, open)
        }
        if (closures) {
            functions.forEach { (parameter, closure) ->
                val expectedResult = signature(parameter, base + known)?.result
                val returned = result(closure)
                unify(expectedResult, returned, known, open)
            }
        }
        return known
    }

    /** The names of the parameters of [function]: a `componentName`, or the reference of `this.x` / `super.x`. */
    fun parameters(function: PsiElement): List<PsiElement> {
        return function
            .child(E.FORMAL_PARAMETER_LIST)
            ?.children
            .orEmpty()
            .mapNotNull { form -> form.child(E.COMPONENT_NAME) ?: form.children.firstOrNull { it is DartRef } }
    }

    /** The type written on the parameter [argument] fills. */
    fun parameterType(argument: PsiElement): DartType? {
        val site = argumentSite(argument) ?: return null
        val type = typeOf(site.parameter)
        val bindings = DartTypes.bindings(site.callee.owner)
        return DartTypes.resolve(type, bindings)
    }

    /** The function type a `type` node writes: `R Function(A)`, or a name a `typedef` gives one. */
    fun signatureOf(
        type: PsiElement?,
        bindings: Map<PsiElement, DartType?>,
    ): DartSignature? {
        val function = type
            ?.child(E.FUNCTION_TYPE)
        if (function != null) {
            val parameters = function
                .child(E.PARAMETER_TYPE_LIST)
                ?.childrenOf(E.PARAMETER_TYPE)
                .orEmpty()
                .map { it.child(E.TYPE) }
            val result = function
                .children
                .firstOrNull { it.isA(E.SIMPLE_TYPE) }
            return DartSignature(parameters, result, bindings)
        }
        val simple = type?.child(E.SIMPLE_TYPE) ?: return null
        val named = DartResolver
            .resolveFirst(simple.firstChild)
            ?.parent
        val alias = named?.takeIf { it.isA(E.FUNCTION_TYPE_ALIAS) } ?: return null
        val typeArguments = simple.child(E.TYPE_ARGUMENTS)
        val given = DartTypes.arguments(typeArguments, bindings)
        val parameters = DartResolver.typeParameters(alias)
        val own = DartTypes.bindings(parameters, given)
        return alias
            .child(E.TYPE)
            ?.let { ALIAS_GUARD.run(null) { signatureOf(it, own) } }
            ?: declared(alias, own).takeIf { alias.child(E.FORMAL_PARAMETER_LIST) != null }
    }

    /**
     * Binds the [open] type parameters [written] names to what [actual] holds there: `List<T>` against a `List<Shape>`
     * gives `T`.
     */
    fun unify(
        written: PsiElement?,
        actual: DartType?,
        known: MutableMap<PsiElement, DartType?>,
        open: List<PsiElement>,
    ) {
        actual ?: return
        val simple = DartTypes.simpleType(written) ?: return
        val target = DartResolver.resolveFirst(simple.firstChild) ?: return
        if (target in open) {
            known.putIfAbsent(target, actual)
            return
        }
        val arguments = simple
            .child(E.TYPE_ARGUMENTS)
            ?.childrenOf(E.TYPE)
            .orEmpty()
        if (arguments.isEmpty()) return
        // `FutureOr<R>` takes an `R` as well as a `Future<R>`
        if (target.text == "FutureOr") {
            val value = actual
                .arguments
                .firstOrNull()
                .takeIf { actual.name in DartTypes.FUTURES }
                ?: actual
            val argument = arguments.first()
            return unify(argument, value, known, open)
        }
        val instance = DartTypes.asInstanceOf(actual, target.parent) ?: return
        arguments.forEachIndexed { index, argument ->
            val held = instance
                .arguments
                .getOrNull(index)
            unify(argument, held, known, open)
        }
    }

    private fun argument(closure: PsiElement): DartSignature? {
        val site = argumentSite(closure) ?: return null
        val bindings = DartTypes.bindings(site.callee.owner) + inferred(site.call, site.callee, closures = false)
        return signature(site.parameter, bindings)
    }

    /** The arguments of [call]: each expression, with its name when it has one. */
    private fun arguments(call: PsiElement): List<Argument> {
        return call
            .child(E.ARGUMENTS)
            ?.children
            .orEmpty()
            .mapNotNull { argument ->
                if (!argument.isA(E.NAMED_ARGUMENT)) return@mapNotNull Argument(null, argument)
                argument
                    .lastChild
                    ?.let { Argument(argument.firstChild?.text, it) }
            }
    }

    /** The call [argument] is given to, the function it runs, and the parameter [argument] fills. */
    private fun argumentSite(argument: PsiElement): ArgumentSite? {
        val call = PsiTreeUtil
            .findFirstParent(argument) { it.isA(E.ARGUMENTS) }
            ?.parent
            ?: return null
        val callee = callee(call) ?: return null
        val parameter = filled(call, callee.function)
            .firstOrNull { it.argument == argument }
            ?.parameter
            ?: return null
        return ArgumentSite(call, callee, parameter)
    }

    /** What a call of [target] runs: a function, or the unnamed constructor of a class. */
    private fun callable(
        target: PsiElement,
        owner: DartType?,
    ): DartCallee? {
        val declaration = target.parent ?: return null
        return when (declaration.elementType) {
            in DartResolver.CLASSES -> DartResolver.constructor(declaration, null)?.let { DartCallee(
                it,
                DartType(declaration),
            ) }
            in DartResolver.CONSTRUCTORS -> {
                val enclosing = DartResolver.enclosingType(declaration)
                DartCallee(declaration, enclosing)
            }
            in DartResolver.FUNCTIONS -> DartCallee(declaration, owner)
            else -> null
        }
    }

    /** `R name(A a)`: a function-typed parameter, or a `typedef` in its older form. */
    private fun declared(
        owner: PsiElement,
        bindings: Map<PsiElement, DartType?>,
    ): DartSignature {
        val parameters = parameters(owner).map { it.parent?.child(E.TYPE) }
        val result = owner
            .child(E.RETURN_TYPE)
            ?.child(E.TYPE)
        return DartSignature(parameters, result, bindings)
    }

    /**
     * `<void Function(A)>[(a) => …]`, `<String, void Function(A)>{'k': (a) => …}`: the last type argument of the
     * literal.
     */
    private fun element(holder: PsiElement): DartSignature? {
        val literal = PsiTreeUtil.findFirstParent(
            holder,
        ) { it.isA(E.LIST_LITERAL_EXPRESSION) || it.isA(E.SET_OR_MAP_LITERAL_EXPRESSION) }
        val type = literal
            ?.child(E.TYPE_ARGUMENTS)
            ?.childrenOf(E.TYPE)
            ?.lastOrNull()
        return signatureOf(type, emptyMap())
    }

    /**
     * The function type [closure] must have: that of the parameter it is an argument of, of the variable it initializes
     * or is assigned to, of the result of its function, or of the elements of the typed collection it is in.
     */
    private fun expected(closure: PsiElement): DartSignature? {
        val holder = closure.parent ?: return null
        return when (holder.elementType) {
            E.ARGUMENTS,
            E.NAMED_ARGUMENT -> argument(closure)
            E.ASSIGN_EXPRESSION -> {
                val assigned = holder
                    .firstChild
                    .takeIf { it != closure }
                DartResolver
                    .lastName(assigned)
                    ?.let(DartResolver::targets)
                    ?.firstOrNull()
                    ?.let { (target, owner) ->
                        val bindings = DartTypes.bindings(owner)
                        signature(target, bindings)
                    }
            }
            E.ELEMENT,
            E.MAP_ENTRY -> element(holder)
            E.FUNCTION_BODY,
            E.RETURN_STATEMENT -> {
                val returnType = DartTypes.returnType(holder)
                signatureOf(returnType, emptyMap())
            }
            E.IF_NULL_EXPRESSION,
            E.PARENTHESIZED_EXPRESSION,
            E.TERNARY_EXPRESSION -> expected(holder)
            E.VAR_INIT -> {
                val type = holder
                    .parent
                    ?.child(E.VAR_ACCESS_DECLARATION)
                    ?.child(E.TYPE)
                signatureOf(type, emptyMap())
            }
            else -> null
        }
    }

    /** The parameter of [function] each argument of [call] fills: by name, else by position. */
    private fun filled(
        call: PsiElement,
        function: PsiElement,
    ): List<Filled> {
        val parameters = parameters(function)
        val arguments = arguments(call)
        val positional = arguments
            .filter { it.name == null }
            .map { it.expression }
        return arguments.mapNotNull { (name, argument) ->
            val parameter = name?.let { parameters.firstOrNull { p -> p.text == it } }
                ?: parameters.getOrNull(positional.indexOf(argument)).takeIf { name == null }
            parameter?.let { Filled(it, argument) }
        }
    }

    private fun isUnnamedConstructor(function: PsiElement): Boolean {
        return function.isA(E.METHOD_DECLARATION)
            && function.child(E.COMPONENT_NAME)?.text == DartResolver.enclosingType(function)?.name
    }

    /**
     * What a closure returns: the expression after `=>`, or the first `return` of its block; a `Future` of it when it
     * is `async`.
     */
    private fun result(closure: PsiElement): DartType? {
        val body = closure.child(E.FUNCTION_BODY) ?: return null
        val returned = body
            .children
            .firstOrNull { !it.isA(E.BLOCK) }
            ?: PsiTreeUtil.collectElements(body) { it.isA(E.RETURN_STATEMENT) }.firstOrNull()?.children?.lastOrNull()
        val type = DartTypes.of(returned)
        if (body.child(T.kw("async")) == null || type?.name in DartTypes.FUTURES) return type
        return DartTypes
            .core(closure, "Future")
            ?.copy(arguments = listOf(type))
            ?: type
    }

    /**
     * The function type of [parameter] (the name of a parameter): written on it, behind a `typedef`, or that of the
     * field of `this.x`.
     */
    private fun signature(
        parameter: PsiElement,
        bindings: Map<PsiElement, DartType?>,
    ): DartSignature? {
        val form = parameter.parent ?: return null
        return when (form.elementType) {
            E.FIELD_FORMAL_PARAMETER -> (parameter as? DartRef)
                ?.let(DartResolver::resolve)
                ?.firstOrNull()
                ?.let { signature(it, bindings) }
            E.FUNCTION_FORMAL_PARAMETER -> declared(form, bindings)
            E.SIMPLE_FORMAL_PARAMETER,
            E.VAR_ACCESS_DECLARATION -> signatureOf(form.child(E.TYPE), bindings)
            else -> null
        }
    }

    /** The type written on a parameter; for `this.x`, on the field. */
    private fun typeOf(parameter: PsiElement): PsiElement? {
        val form = parameter.parent ?: return null
        if (!form.isA(E.FIELD_FORMAL_PARAMETER)) return form.child(E.TYPE)
        return (parameter as? DartRef)
            ?.let(DartResolver::resolve)
            ?.firstOrNull()
            ?.parent
            ?.child(E.TYPE)
    }

    /** An argument of a call: its [expression], and its [name] when it has one. */
    private data class Argument(
        val name: String?,
        val expression: PsiElement,
    )

    /** Where an argument goes: the [call] it is in, the [callee] that call runs, and the [parameter] it fills. */
    private data class ArgumentSite(
        val call: PsiElement,
        val callee: DartCallee,
        val parameter: PsiElement,
    )

    /** A [parameter], and the [argument] that fills it. */
    private data class Filled(
        val parameter: PsiElement,
        val argument: PsiElement,
    )
}

package me.kevinlot.lite.dart

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.TypeHierarchy
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

/** What a call runs: a function, method or constructor, and the type it is a member of. */
class DartCallee(
    val function: PsiElement,
    val owner: DartType?,
)

/**
 * Calls: the function that gets an argument list, the parameter of each argument, and the types they give. A closure
 * parameter gets the type that the function expects, and `T` of `map<T>` comes from what the closure returns.
 */
object DartCalls {
    /** What a call of [target] runs: a function, or the unnamed constructor of a class. */
    fun callable(
        target: PsiElement,
        owner: DartType?,
    ): DartCallee? {
        val declaration = target.parent ?: return null
        return when (declaration.elementType) {
            in DartResolver.CLASSES -> DartResolver.constructor(declaration, null)?.let { DartCallee(
                it,
                DartType.Cls(declaration),
            ) }
            in DartResolver.CONSTRUCTORS -> {
                val enclosing = DartResolver.enclosingType(declaration)
                DartCallee(declaration, enclosing)
            }
            in DartTypes.METHODS -> DartCallee(declaration, owner)
            else -> callMethod(DartTypes.declared(target, owner))
        }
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
                    ?: owner?.superclass as? DartType.Cls
                target?.let { type ->
                    val named = call
                        .children
                        .firstOrNull { it is DartRef }
                        ?.text
                    DartResolver
                        .constructor(type.decl, named)
                        ?.let { DartCallee(it, type) }
                }
            }
            E.NEW_EXPRESSION -> {
                (DartTypes.of(call) as? DartType.Cls)
                    ?.let { type ->
                        val named = call
                            .children
                            .lastOrNull { it is DartRef && it.prevSibling.isA(T.DOT) }
                            ?.text
                        DartResolver
                            .constructor(type.decl, named)
                            ?.let { DartCallee(it, type) }
                    }
            }
            else -> null
        }
    }

    /** The method `call` of [type]: a value with one is called as a function. */
    fun callMethod(type: DartType): DartCallee? {
        return DartResolver
            .members(type, "call")
            .firstOrNull()
            ?.let { (member, owner) -> DartCallee(member.parent, owner) }
    }

    /** A closure as a function. The types that it does not write stay unknown: its place gives them. */
    fun closure(expression: PsiElement): DartType.Function {
        val parameters = parameters(expression).map { typeOf(it) }
        return DartType.Function(parameters, result(expression))
    }

    /**
     * The type of the parameter [form] of a closure, when it writes none: that of the function type the closure is
     * given to.
     */
    fun closureParameter(form: PsiElement): DartType {
        val closure = PsiTreeUtil
            .findFirstParent(form) { it.isA(E.FORMAL_PARAMETER_LIST) }
            ?.parent
            ?.takeIf { it.isA(E.FUNCTION_EXPRESSION) }
            ?: return DartType.Unknown
        val index = parameters(closure).indexOfFirst { it.parent == form }
        val expected = DartTypes.expected(closure) as? DartType.Function
        return expected
            ?.parameters
            ?.getOrNull(index)
            ?: DartType.Unknown
    }

    /**
     * The type arguments of a call of [callee]: written (`f<int>()`), else read from the arguments. A constructor has
     * the type parameters of its class. [closures] off leaves the closures out: the rest gives their types.
     */
    fun inferred(
        call: PsiElement,
        callee: DartCallee,
        closures: Boolean = true,
    ): TypeBindings<DartType> {
        val constructor = callee.function.elementType in DartResolver.CONSTRUCTORS
            || isUnnamedConstructor(callee.function)
        val generic = callee
            .owner
            ?.declaration
            ?.takeIf { constructor }
            ?: callee.function
        val open = DartResolver.typeParameters(generic)
        if (open.isEmpty()) return TypeBindings()
        val written = DartTypes.arguments(call.child(E.TYPE_ARGUMENTS))
        if (written.isNotEmpty()) return TypeBindings.of(open, written)
        val (functions, values) = filled(call, callee.function)
            .partition { (_, argument) -> holdsClosure(argument) }
        val base = callee.owner?.bindings ?: TypeBindings()
        // the first argument that tells a type gives it, and the closures come last: the values give their types
        val found = (values + functions.filter { closures }).fold(
            TypeBindings<DartType>(),
        ) { found, (parameter, argument) -> typeOf(parameter, base).match(DartTypes.of(argument)) + found }
        return TypeBindings.of(open, DartTypes.arguments(open, found))
    }

    /** The names of the parameters of [function]: a `componentName`, or the reference of `this.x` / `super.x`. */
    fun parameters(function: PsiElement): List<PsiElement> {
        return function
            .child(E.FORMAL_PARAMETER_LIST)
            ?.children
            .orEmpty()
            .mapNotNull { form -> form.child(E.COMPONENT_NAME) ?: form.children.firstOrNull { it is DartRef } }
    }

    /** The type of the parameter [argument] fills, with what the other arguments of the call tell. */
    fun parameterType(argument: PsiElement): DartType {
        val site = argumentSite(argument) ?: return DartType.Unknown
        val owner = site.callee.owner?.bindings ?: TypeBindings()
        return typeOf(
            site.parameter,
            owner + inferred(site.call, site.callee, closures = false),
        )
    }

    /** The type written on [parameter]; for `this.x` and `super.x`, on what it names. */
    fun typeOf(
        parameter: PsiElement,
        bindings: TypeBindings<DartType> = TypeBindings(),
    ): DartType {
        val named = (parameter as? DartRef)
            ?.let(DartResolver::resolve)
            ?.firstOrNull()
        val declaration = (named ?: parameter).parent ?: return DartType.Unknown
        val owner = named?.let { DartResolver.enclosingType(parameter) } ?: return DartTypes.written(
            declaration,
            bindings,
        )
        val arguments = DartTypes.arguments(
            DartResolver.typeParameters(owner.decl),
            bindings,
        )
        val inherited = TypeHierarchy<DartType>(DartType.Cls(owner.decl, arguments)).bindings
        return DartTypes.written(declaration, inherited + bindings)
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

    /** The type of a closure needs its place, and its place needs the types of the other arguments only. */
    private fun holdsClosure(argument: PsiElement): Boolean {
        if (argument.isA(E.FUNCTION_EXPRESSION)) return true
        return argument.elementType in DartTypes.TRANSPARENT && argument.children.any(::holdsClosure)
    }

    private fun isUnnamedConstructor(function: PsiElement): Boolean {
        return function.isA(E.METHOD_DECLARATION)
            && function.child(E.COMPONENT_NAME)?.text == DartResolver.enclosingType(function)?.name
    }

    /**
     * What a closure returns: the expression after `=>`, or the first `return` of its block; a `Future` of it when it
     * is `async`.
     */
    private fun result(closure: PsiElement): DartType {
        val body = closure.child(E.FUNCTION_BODY) ?: return DartType.Unknown
        val returned = body
            .children
            .firstOrNull { !it.isA(E.BLOCK) }
            ?: PsiTreeUtil
                .collectElements(body) { it.isA(E.RETURN_STATEMENT) }
                .firstOrNull { PsiTreeUtil.findFirstParent(
                    it,
                ) { e -> e.elementType in DartResolver.FUNCTIONS } == closure }
                ?.children
                ?.lastOrNull()
        val type = DartTypes.of(returned)
        if (body.child(T.kw("async")) == null || DartType.isFuture(type.name)) return type
        return DartTypes
            .core(closure, "Future")
            ?.copy(arguments = listOf(type))
            ?: type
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

package me.kevinlot.lite.rust.types

import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RS_EXPRS
import me.kevinlot.lite.rust.psi.RS_TYPES
import me.kevinlot.lite.rust.psi.RsMethodCall
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.RsStructLiteralField
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.children
import me.kevinlot.lite.rust.psi.elementType
import me.kevinlot.lite.rust.psi.selfParameter
import me.kevinlot.lite.rust.resolve.NameResolver

/**
 * What a call fills and gives: a function, or a struct or variant with fields by position. Its type [parameters] can
 * have a value in [bindings] already. With a receiver, the arguments come after `self`.
 */
class RsSignature(
    private val declaration: PsiElement,
    val bindings: TypeBindings<RsType>,
    val parameters: List<PsiElement>,
    private val hasReceiver: Boolean = false,
) {
    private val nodes: List<PsiElement>
        get() {
            if (!declaration.isA(E.FUNCTION)) return declaration
                .child(E.TUPLE_FIELDS)
                ?.children(E.TUPLE_FIELD_DECL)
                .orEmpty()
            val list = declaration.child(E.VALUE_PARAMETER_LIST) ?: return emptyList()
            val all = list
                .children
                .filter { it.isA(E.SELF_PARAMETER) || it.isA(E.VALUE_PARAMETER) }
            return if (hasReceiver) all.filter { !it.isA(E.SELF_PARAMETER) } else all
        }

    /** The function as a value: `A::name` in `map(A::name)`. */
    fun function(): RsType.Function {
        return RsType.Function(
            nodes.indices.map { parameter(it, bindings) },
            result(bindings),
        )
    }

    fun parameter(
        index: Int,
        given: TypeBindings<RsType>,
    ): RsType {
        val node = nodes.getOrNull(index) ?: return RsType.Unknown
        return if (node.isA(E.SELF_PARAMETER)) RsTypes.self(node, given) else RsTypes.writtenIn(node, given)
    }

    fun result(given: TypeBindings<RsType>): RsType {
        if (!declaration.isA(E.FUNCTION)) {
            val item = RsTypes.itemOf(declaration) ?: return RsType.Unknown
            return RsTypes.item(item, given)
        }
        val written = declaration.child(E.RET_TYPE) ?: return RsType.Tuple(emptyList())
        val type = RsTypes.writtenIn(written, given)
        val isAsync = declaration
            .children(T.SOFT_KEYWORD)
            .any { it.text == "async" }
        return if (isAsync) RsType.Future(type) else type
    }
}

/**
 * Calls: the function that one runs, and what its type parameters are there. `B` of `map<B>` comes from what the
 * closure returns, and a parameter of the closure has the type that the function gives to it.
 */
object RsCalls {
    /** [found], with each one of [parameters] that it does not have as unknown. */
    fun closed(
        parameters: List<PsiElement>,
        found: TypeBindings<RsType>,
    ): TypeBindings<RsType> {
        return TypeBindings<RsType>(parameters.associateWith { RsType.Unknown }) + found
    }

    /** [found], with what the bounds of [parameters] tell: `B` from the closure that is the `F: Fn(A) -> B`. */
    fun completed(
        parameters: List<PsiElement>,
        found: TypeBindings<RsType>,
    ): TypeBindings<RsType> {
        return parameters.fold(
            found,
        ) { all, parameter ->
            RsTypes
                .bounds(parameter, all)
                .fold(
                    all,
                ) { known, bound ->
                    val actual = known[parameter] ?: return@fold known
                    val refined = refined(actual, bound)
                    val told = bound
                        .match(refined)
                        .types
                        .filterKeys { it in parameters }
                    TypeBindings(told) + known + TypeBindings(mapOf(parameter to refined))
                }
        }
    }

    /** The type that [value] must have where the code writes it, when its place tells it. */
    fun expected(value: PsiElement): RsType {
        val holder = value.parent ?: return RsType.Unknown
        return when (holder.elementType) {
            E.CALL_EXPR,
            E.METHOD_CALL -> argumentType(holder, value)
            E.LET_DECL -> RsTypes.writtenIn(holder)
            E.PAREN_EXPR -> expected(holder)
            E.STRUCT_LITERAL_FIELD -> {
                NameResolver
                    .resolveStructLiteralField(holder as RsStructLiteralField)
                    .firstOrNull()
                    ?.let { RsTypes.writtenIn(it) }
                    ?: RsType.Unknown
            }
            else -> RsType.Unknown
        }
    }

    /**
     * The methods [name] for a [receiver]: of its type, then of what it points to, then of the traits for all types.
     */
    fun methods(
        receiver: RsType,
        name: String,
        place: PsiElement,
    ): List<RsMember> {
        return receiver
            .derefs
            .firstNotNullOfOrNull { type -> own(type, name, place).takeIf { it.isNotEmpty() } }
            ?: receiver
                .derefs
                .filter { it.isKnown && it !is RsType.Ref }
                .firstNotNullOfOrNull { type ->
                    RsImpl
                        .blanketMethods(name, type, place)
                        .takeIf { it.isNotEmpty() }
                }
                .orEmpty()
    }

    /** What [call], a `CALL_EXPR`, gives. */
    fun result(call: PsiElement): RsType {
        val signature = signature(call)
        if (signature != null) return signature.result(inferred(call, signature))
        return RsTypes
            .of(call.child(RS_EXPRS))
            .derefs
            .firstNotNullOfOrNull { it.function() }
            ?.result
            ?: RsType.Unknown
    }

    /** What the method [call] of a [receiver] gives. */
    fun result(
        call: RsMethodCall,
        receiver: RsType,
    ): RsType {
        val signature = signature(call, receiver) ?: return RsType.Unknown
        return signature.result(inferred(call, signature))
    }

    /** The function, or the struct or variant with fields by position, that [path] names as a value. */
    fun signature(path: RsPath): RsSignature? {
        val target = NameResolver
            .resolvePath(path)
            .firstOrNull()
            ?: return null
        return when (target.elementType) {
            E.ENUM_VARIANT,
            E.STRUCT_ITEM -> {
                if (target.child(E.TUPLE_FIELDS) == null) return null
                val item = RsTypes.itemOf(target) ?: return null
                val given = (RsTypes.named(path) as? RsType.Adt)
                    ?.bindings
                    ?: TypeBindings()
                RsSignature(
                    target,
                    given.known(),
                    RsTypes.parameters(item),
                )
            }
            E.FUNCTION -> functionSignature(target, path)
            else -> null
        }
    }

    /** What the arguments of [call] are: the expressions between its parentheses. */
    private fun arguments(call: PsiElement): List<PsiElement> {
        val expressions = call.children(RS_EXPRS)
        return if (call.isA(E.CALL_EXPR)) expressions.drop(1) else expressions
    }

    private fun argumentType(
        call: PsiElement,
        argument: PsiElement,
    ): RsType {
        val index = arguments(call)
            .indexOf(argument)
            .takeIf { it >= 0 }
            ?: return RsType.Unknown
        val signature = if (call is RsMethodCall) {
            signature(
                call,
                RsTypes.of(call.parent.child(RS_EXPRS)),
            )
        } else {
            signature(call)
        } ?: return RsType.Unknown
        val found = inferred(call, signature, before = argument)
        val type = signature.parameter(
            index,
            TypeBindings(found.types.filterKeys { it !in signature.parameters || found[it]?.isKnown == true }),
        )
        if (type !is RsType.Param || type.parameter !in signature.parameters) return type.bind(found)
        // the function that `F: Fn(A) -> B` asks for
        return RsTypes
            .bounds(type.parameter, found)
            .firstOrNull { it is RsType.Function }
            ?: RsType.Unknown
    }

    private fun functionSignature(
        function: PsiElement,
        path: RsPath,
    ): RsSignature {
        val own = RsTypes.parameters(function)
        val written = path
            .child(E.TYPE_ARGUMENT_LIST)
            ?.children(RS_TYPES)
            .orEmpty()
            .map { RsTypes.written(it) }
        val given = TypeBindings
            .of(own, written)
            .known()
        val owner = function.parent?.parent
        val self = RsTypes.qualifier(path)
        return when (owner?.elementType) {
            E.IMPL_ITEM -> {
                val impl = RsImpl(owner)
                RsSignature(
                    function,
                    given + self
                        ?.let { impl.self.match(it) }
                        .orEmpty()
                        .known(),
                    own + RsTypes.parameters(owner),
                )
            }
            E.TRAIT_ITEM -> {
                val type = self?.takeIf { it !is RsType.Traits }
                // `Clone::clone(&a)`: the argument gives `Self`
                    ?: return RsSignature(
                        function,
                        given,
                        own + owner + RsTypes.parameters(owner),
                    )
                val trait = type
                    .implemented(RsType.Trait(owner, TypeBindings()))
                    ?.bindings
                    .orEmpty()
                RsSignature(
                    function,
                    given + trait + TypeBindings(mapOf(owner to type)),
                    own,
                )
            }
            else -> RsSignature(function, given, own)
        }
    }

    /**
     * What the type parameters of [signature] are in [call]: written, else read from the arguments, else from the type
     * that its place expects. For an argument [before], only what does not need its type.
     */
    private fun inferred(
        call: PsiElement,
        signature: RsSignature,
        before: PsiElement? = null,
    ): TypeBindings<RsType> {
        val open = signature.parameters
        if (open.isEmpty()) return signature.bindings
        val (closures, values) = arguments(call)
            .withIndex()
            .filter { it.value != before }
            .partition { it.value.isA(E.LAMBDA_EXPR) }

        fun read(
            found: TypeBindings<RsType>,
            arguments: List<IndexedValue<PsiElement>>,
        ): TypeBindings<RsType> {
            val all = arguments.fold(
                found,
            ) { known, (index, argument) ->
                // the first argument that tells a type gives it
                val told = signature
                    .parameter(index, known)
                    .match(RsTypes.of(argument))
                    .types
                    .filterKeys { it in open }
                TypeBindings(told) + known
            }
            return completed(open, all)
        }
        // the values give the types of the closures
        val told = read(signature.bindings, values)
        val usable = closures.filter { before == null || it.value.textOffset < before.textOffset }
        val found = usable.fold(
            told,
        ) { known, closure -> read(known, listOf(closure)) }
        val isResult = before == null && (signature.result(found) as? RsType.Param)?.parameter in open
        if (!isResult) return closed(open, found)
        val place = if (call is RsMethodCall) call.parent else call
        val expected = signature
            .result(found)
            .match(expected(place))
        return closed(open, completed(open, expected + found))
    }

    /** The methods that the type itself has, for a receiver of this [type]. */
    private fun own(
        type: RsType,
        name: String,
        place: PsiElement,
    ): List<RsMember> {
        if (type !is RsType.Ref) return type.methods(name, place)
        // for a reference, `&self` of the type comes before `&self` of the reference: `clone` of `&A`
        return type
            .inner
            .methods(name, place)
            .filter { it.declaration.selfParameter?.child(T.AND) != null }
            .ifEmpty { type.methods(name, place) }
    }

    /** `Vec<A>` for the `Vec<_>` of `collect::<Vec<_>>()`, from the `FromIterator<A>` that it must be. */
    private fun refined(
        type: RsType,
        bound: RsType,
    ): RsType {
        if (type.isComplete || type !is RsType.Adt || bound !is RsType.Trait) return type
        return type
            .impls(type.item)
            .firstNotNullOfOrNull { it.refined(type, bound) }
            ?: type
    }

    private fun signature(call: PsiElement): RsSignature? {
        val path = call
            .child(RS_EXPRS)
            ?.takeIf { it.isA(E.PATH_EXPR) }
            ?.child(E.PATH) as RsPath?
        return path?.let(::signature)
    }

    private fun signature(
        call: RsMethodCall,
        receiver: RsType,
    ): RsSignature? {
        val name = call.nameElement?.text ?: return null
        val method = methods(receiver, name, call).firstOrNull() ?: return null
        val own = RsTypes.parameters(method.declaration)
        val written = call
            .child(E.TYPE_ARGUMENT_LIST)
            ?.children(RS_TYPES)
            .orEmpty()
            .map { RsTypes.written(it) }
        return RsSignature(
            method.declaration,
            method.bindings + TypeBindings.of(own, written).known(),
            own,
            hasReceiver = true,
        )
    }

    private fun TypeBindings<RsType>?.orEmpty(): TypeBindings<RsType> {
        return this ?: TypeBindings()
    }
}

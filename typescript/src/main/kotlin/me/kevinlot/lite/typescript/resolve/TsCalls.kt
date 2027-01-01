package me.kevinlot.lite.typescript.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.TypeHierarchy
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.typescript.parser.TsElementTypes as E
import me.kevinlot.lite.typescript.psi.TsElement
import me.kevinlot.lite.typescript.psi.TsFunction
import me.kevinlot.lite.typescript.psi.TsNamedDecl

/**
 * Calls: the signature that one runs, and what its type parameters are there. `U` of `map<U>` comes from what the
 * callback returns, and a parameter of the callback has the type that the signature expects.
 */
object TsCalls {
    private val CALLBACKS = setOf(E.ARROW_FUNCTION, E.FUNCTION_EXPRESSION)
    private val SIGNATURES = setOf(E.CALL_SIGNATURE, E.CONSTRUCT_SIGNATURE)

    /** What [call] runs, with its type parameters known. */
    fun called(call: TsElement): TsType.Function? {
        val signature = signature(call) ?: return null
        return signature.bind(inferred(call, signature))
    }

    /** The type that [value] must have where the code writes it: the one of the parameter, the variable, the result. */
    fun expected(value: PsiElement): TsType {
        val holder = value.parent ?: return TsType.Unknown
        return when (holder.node.elementType) {
            E.ARGUMENT_LIST -> parameterType(holder, value)
            E.ARRAY_LITERAL -> {
                val index = TsTypes
                    .operands(holder)
                    .indexOf(value)
                expected(holder).at(index.toString())
            }
            E.ARROW_FUNCTION -> resultType(holder)
            E.AS_EXPRESSION -> TsTypes.resolve(TsTypes.types(holder).firstOrNull())
            E.ASSIGNMENT_EXPRESSION -> TsTypes.of(holder.firstChild.takeIf { it != value })
            E.BINARY_EXPRESSION,
            E.PAREN_EXPRESSION -> expected(holder)
            E.CONDITIONAL_EXPRESSION -> {
                if (holder.firstChild == value) TsType.Unknown else expected(holder)
            }
            // a method of an object that has a type
            E.OBJECT_LITERAL -> {
                (value as? TsNamedDecl)
                    ?.name
                    ?.let { expected(holder).property(it) }
                    ?: TsType.Unknown
            }
            E.PARAMETER,
            E.PROPERTY,
            E.VARIABLE -> TsTypes.resolve((holder as TsElement).typeNode)
            E.PROPERTY_ASSIGNMENT -> {
                (holder as TsNamedDecl)
                    .name
                    ?.let { expected(holder.parent).property(it) }
                    ?: TsType.Unknown
            }
            E.RETURN_STATEMENT -> {
                PsiTreeUtil
                    .findFirstParent(holder) { it is TsFunction }
                    ?.let(::resultType)
                    ?: TsType.Unknown
            }
            else -> TsType.Unknown
        }
    }

    private fun arguments(call: TsElement): List<PsiElement> {
        return call
            .child(E.ARGUMENT_LIST)
            ?.let(TsTypes::operands)
            .orEmpty()
    }

    private fun given(argument: PsiElement): TsType {
        if (!argument.isA(E.SPREAD)) return TsTypes.of(argument)
        val spread = TsTypes
            .operands(argument)
            .firstOrNull()
        return TsTypes
            .of(spread)
            .elementType()
            ?: TsType.Unknown
    }

    /**
     * The type arguments of [call]: written, else read from its arguments, else from the type that its place expects.
     * For an argument [before], only what does not need its type: an open one after it would read it again.
     */
    private fun inferred(
        call: TsElement,
        signature: TsType.Function,
        before: PsiElement? = null,
    ): TypeBindings<TsType> {
        val open = signature.open
        if (open.isEmpty()) return TypeBindings()
        val written = call.child(E.TYPE_ARGUMENT_LIST)
        if (written != null) return TsTypes.completed(
            open,
            TsTypes.types(written).map { TsTypes.resolve(it) },
            signature.bindings,
        )
        val arguments = arguments(call).withIndex()
        val (callbacks, values) = arguments
            .filter { it.value != before }
            .partition { isOpen(it.value) }
        // the values give the types of the callbacks, and the first argument that tells a type gives it
        val usable = values + callbacks.filter { before == null || it.value.textOffset < before.textOffset }
        val found = usable.fold(
            TypeBindings<TsType>(),
        ) { found, (index, argument) -> signature.parameter(index).match(given(argument)) + found }
        val all = if (open.all { it in found.types }) found else ofPlace(call, signature) + found
        return TsTypes.completed(
            open,
            open.map { all[it] ?: TsType.Unknown },
            signature.bindings,
        )
    }

    /** Whether [argument] has a callback with a parameter whose type only its place tells. */
    private fun isOpen(argument: PsiElement): Boolean {
        return SyntaxTraverser
            .psiTraverser(argument)
            .filter(TsFunction::class.java)
            .any { f -> f.node.elementType in CALLBACKS && f.parameters.any { it.typeNode == null } }
    }

    /** `pipe(map((x) => x.id))`: what `pipe` expects gives the `T` of `map<T>`. */
    private fun ofPlace(
        call: TsElement,
        signature: TsType.Function,
    ): TypeBindings<TsType> {
        val isTyped = signature.created != null
            || (signature.sig as? TsElement)?.typeNode != null
            || signature.sig.isA(E.FUNCTION_TYPE)
        val expected = expected(call)
        if (!isTyped || !expected.isKnown) return TypeBindings()
        val result = signature.result
        // the result can be a subtype of what the place expects
        val same = TypeHierarchy(result)
            .types
            .firstOrNull { it.declaration != null && it.declaration == expected.declaration }
        return (same ?: result).match(expected)
    }

    /** Overloads are told apart by their number of arguments and of written type arguments only. */
    private fun overload(
        call: TsElement,
        signature: TsType.Function,
    ): TsType.Function {
        val sig = signature.sig
        val name = (sig as? TsNamedDecl)?.name
        val isSignature = sig.node.elementType in SIGNATURES || (name != null && sig is TsFunction)
        if (!isSignature) return signature
        val overloads = sig
            .parent
            ?.children
            .orEmpty()
            .filter { it.node.elementType == sig.node.elementType && (it as? TsNamedDecl)?.name == name }
        if (overloads.size < 2) return signature
        val count = arguments(call).size
        val written = call
            .child(E.TYPE_ARGUMENT_LIST)
            ?.let { TsTypes.types(it).size }
            ?: 0
        val best = overloads.firstOrNull { each ->
            val candidate = each as TsElement
            val parameters = candidate.parameters
            val required = parameters.count { !it.isOptional }
            val generic = (signature.created as? TsElement ?: candidate).typeParameters
            val isRoom = count <= parameters.size || parameters.lastOrNull()?.isRest == true
            written <= generic.size && count >= required && isRoom
        } ?: return signature
        return TsType.Function.of(
            best,
            signature.bindings,
            signature.created,
        )
    }

    private fun parameterType(
        list: PsiElement,
        argument: PsiElement,
    ): TsType {
        val call = list.parent as? TsElement ?: return TsType.Unknown
        val signature = signature(call) ?: return TsType.Unknown
        val index = arguments(call).indexOf(argument)
        return signature
            .bind(inferred(
                call,
                signature,
                before = argument,
            ))
            .parameter(index)
    }

    /** What the place of [function] or its written type asks it to return, without the promise of an `async` one. */
    private fun resultType(function: PsiElement): TsType {
        val written = (function as TsFunction).returnType
        val result = written?.let { TsTypes.resolve(it) }
            ?: expected(function).signature(TsCallKind.CALL)?.result
            ?: return TsType.Unknown
        return if (function.hasModifier("async")) result.awaited() else result
    }

    private fun signature(call: TsElement): TsType.Function? {
        val callee = TsTypes
            .operands(call)
            .firstOrNull()
            ?.takeIf { it.node.elementType != E.ARGUMENT_LIST }
        val kind = if (call.isA(E.NEW_EXPRESSION)) TsCallKind.CONSTRUCT else TsCallKind.CALL
        return TsTypes
            .of(callee)
            .signature(kind)
            ?.let { overload(call, it) }
    }
}

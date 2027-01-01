package me.kevinlot.lite.kotlin.types

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiArrayType
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiField
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiMember
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiModifier
import com.intellij.psi.PsiPrimitiveType
import com.intellij.psi.PsiType
import com.intellij.psi.PsiTypeParameter
import com.intellij.psi.PsiWildcardType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.parser.KtElementTypes as E
import me.kevinlot.lite.kotlin.psi.KtClass
import me.kevinlot.lite.kotlin.psi.KtDestructuringEntry
import me.kevinlot.lite.kotlin.psi.KtElement
import me.kevinlot.lite.kotlin.psi.KtEnumEntry
import me.kevinlot.lite.kotlin.psi.KtFunction
import me.kevinlot.lite.kotlin.psi.KtNameReferenceExpression
import me.kevinlot.lite.kotlin.psi.KtNamedDeclaration
import me.kevinlot.lite.kotlin.psi.KtObjectDeclaration
import me.kevinlot.lite.kotlin.psi.KtParameter
import me.kevinlot.lite.kotlin.psi.KtProperty
import me.kevinlot.lite.kotlin.psi.KtTypeAlias
import me.kevinlot.lite.kotlin.psi.KtTypeParameter
import me.kevinlot.lite.kotlin.resolve.KtFiles
import me.kevinlot.lite.kotlin.resolve.KtJava
import me.kevinlot.lite.kotlin.resolve.KtResolver
import me.kevinlot.lite.kotlin.resolve.Namespace

/** Small type model: an array, a class (Kotlin or Java) with arguments, a type parameter, or unknown. */
sealed class KtTy {
    /** `Array<T>`, or `IntArray` when [isPrimitive]. No class file declares them. */
    data class Arr(
        val element: KtTy,
        val isPrimitive: Boolean = false,
    ) : KtTy()

    data class Cls(
        val decl: PsiElement,
        val args: List<KtTy> = emptyList(),
    ) : KtTy()

    data class Param(
        val param: PsiElement,
    ) : KtTy()

    data object Unknown : KtTy()
}

object KtTypes {
    private val ALIAS_GUARD = RecursionGuard(maxRuns = 1_000)

    /** `(A) -> B` compiles to `Function1<A, B>`. */
    private val COMPILED_FUNCTION = Regex("Function\\d+")
    private val GUARD = RecursionGuard(48)
    private val PRIMITIVES = setOf(
        "Boolean",
        "Byte",
        "Char",
        "Double",
        "Float",
        "Int",
        "Long",
        "Short",
    )
    private val ITERATED = setOf(
        "java.lang.Iterable",
        "java.util.Iterator",
        "kotlin.sequences.Sequence",
    )
    private val MAP = setOf("java.util.Map")
    private val TYPE_KEY = Key.create<CachedValue<KtTy>>("lite.kt.exprType")

    /** Lambda calls whose `it` is the receiver itself / an element of the receiver. */
    private val IT_IS_RECEIVER = setOf(
        "let",
        "also",
        "takeIf",
        "takeUnless",
        "use",
    )
    private val THIS_IS_RECEIVER = setOf("apply", "run", "with")
    private val IT_IS_ELEMENT = setOf(
        "map",
        "mapNotNull",
        "flatMap",
        "filter",
        "filterNot",
        "forEach",
        "onEach",
        "first",
        "firstOrNull",
        "last",
        "lastOrNull",
        "find",
        "findLast",
        "any",
        "all",
        "none",
        "count",
        "sortedBy",
        "sortedByDescending",
        "groupBy",
        "associateBy",
        "associateWith",
        "associate",
        "partition",
        "sumOf",
        "maxByOrNull",
        "minByOrNull",
        "maxBy",
        "minBy",
        "distinctBy",
        "takeWhile",
        "dropWhile",
        "single",
        "singleOrNull",
        "indexOfFirst",
        "indexOfLast",
        "filterTo",
        "mapTo",
        "firstNotNullOf",
        "firstNotNullOfOrNull",
        "mapNotNullTo",
        "flatMapTo",
        "groupingBy",
        "sumBy",
        "minOf",
        "maxOf",
        "minOfOrNull",
        "maxOfOrNull",
        "zip",
    )

    /** Lambda calls whose first parameter is the index of the element. */
    private val INDEXED = setOf(
        "filterIndexed",
        "forEachIndexed",
        "mapIndexed",
        "mapIndexedNotNull",
        "onEachIndexed",
    )

    private val LAMBDA_WRAPPERS = TokenSet.create(
        E.LAMBDA_EXPRESSION,
        E.LAMBDA_ARGUMENT,
        E.VALUE_ARGUMENT,
        E.VALUE_ARGUMENT_LIST,
        E.LABELED_EXPRESSION,
        E.ANNOTATED_EXPRESSION,
    )

    private val TYPE_NODES = TokenSet.create(
        E.USER_TYPE,
        E.NULLABLE_TYPE,
        E.FUNCTION_TYPE,
        E.DYNAMIC_TYPE,
    )

    /** CALL_EXPRESSION a lambda (FUNCTION_LITERAL) is an argument of. */
    fun callOfLambda(literal: PsiElement): KtElement? {
        var e: PsiElement? = literal.parent // LAMBDA_EXPRESSION
        while (e != null && e.node.elementType in LAMBDA_WRAPPERS) e = e.parent
        return e?.takeIf { it.node.elementType == E.CALL_EXPRESSION } as? KtElement
    }

    /** Element type of collections, sequences, arrays and their Java counterparts. */
    fun elementType(ty: KtTy): KtTy {
        if (ty is KtTy.Arr) return ty.element
        val cls = ty as? KtTy.Cls ?: return KtTy.Unknown
        asSupertype(cls, ITERATED)
            ?.args
            ?.firstOrNull()
            ?.let { return it }
        if (cls.args.size == 1) return cls.args[0]
        // Map<K, V> iterates over Map.Entry<K, V>
        val map = asSupertype(cls, MAP) ?: return KtTy.Unknown
        val entry = (map.decl as? PsiClass)?.findInnerClassByName("Entry", false) ?: return KtTy.Unknown
        return KtTy.Cls(entry, map.args)
    }

    /** The type that the Java or compiled declaration [member] names. */
    fun fromPsiType(
        type: PsiType?,
        member: PsiElement,
        subst: Map<PsiElement, KtTy> = emptyMap(),
    ): KtTy {
        if (type is PsiArrayType) {
            val component = type.componentType
            val isPrimitive = component is PsiPrimitiveType
            val named = if (component is PsiPrimitiveType) component.getBoxedType(member) else component
            return KtTy.Arr(
                fromPsiType(named, member, subst),
                isPrimitive,
            )
        }
        val ct = type as? PsiClassType ?: return KtTy.Unknown
        return when (val cls = KtJava.classOf(ct, member)) {
            is PsiTypeParameter -> subst[cls] ?: KtTy.Param(cls)
            null -> KtTy.Unknown
            else -> {
                val arguments = ct
                    .parameters
                    .map { fromPsiType(it, member, subst) }
                KtTy.Cls(cls, arguments)
            }
        }
    }

    fun inferType(expr: PsiElement?): KtTy {
        expr ?: return KtTy.Unknown
        return KtFiles.cachedNonRecursive(
            expr,
            TYPE_KEY,
            KtTy.Unknown,
        ) { GUARD.run(KtTy.Unknown) { infer(expr) } }
    }

    fun isSuper(e: PsiElement): Boolean {
        return e.node.elementType == E.EXPRESSION && e.firstChild?.node?.elementType == T.kw("super")
    }

    /** `it` of a lambda without parameters. */
    fun itType(literal: KtElement): KtTy {
        return lambdaArgumentType(literal, 0)
    }

    fun lambdaThis(literal: KtElement): KtTy? {
        val call = callOfLambda(literal) ?: return null
        val name = (call.children.firstOrNull() as? KtNameReferenceExpression)?.referencedName
        if (name == "with") {
            val firstArg = call
                .child(E.VALUE_ARGUMENT_LIST)
                ?.children
                ?.firstOrNull { it.node.elementType == E.VALUE_ARGUMENT }
            val value = firstArg
                ?.children
                ?.lastOrNull()
            return inferType(value)
        }
        if (name in THIS_IS_RECEIVER) return KtResolver.receiverOf(call)?.let { inferType(it) }
        return null
    }

    fun returnType(
        fn: KtFunction,
        subst: Map<PsiElement, KtTy> = emptyMap(),
    ): KtTy {
        fn
            .returnTypeReference
            ?.let { return typeOf(it, subst) }
        val body = fn.bodyExpression ?: return KtTy.Unknown
        if (body.node.elementType == E.BLOCK) return KtTy.Unknown
        return inferType(body)
    }

    /**
     * Type parameters of the class of [ty] and of its supertypes -> their arguments (`List<String>`: E -> String). A
     * member of a supertype is typed with them: `UserBox().item` where `class UserBox : Box<User>`.
     */
    fun substOf(ty: KtTy): Map<PsiElement, KtTy> {
        val seen = HashSet<PsiElement>()
        val queue = ArrayDeque(listOf(ty))
        val out = HashMap<PsiElement, KtTy>()
        while (queue.isNotEmpty()) {
            val cls = queue.removeFirst() as? KtTy.Cls ?: continue
            if (!seen.add(cls.decl)) continue
            val own = parametersOf(cls.decl)
                .zip(cls.args)
                .toMap()
            out += own
            queue += supertypes(cls.decl, own)
        }
        return out
    }

    /** What `super`, `super<A>` or `super@a` stands for: a class can have several supertypes. */
    fun superTypes(expression: PsiElement): List<KtTy> {
        val e = expression as? KtElement ?: return emptyList()
        e
            .child(E.TYPE_REFERENCE)
            ?.let { return listOf(typeOf(it)) }
        val label = e
            .child(E.LABEL)
            ?.text
            ?.removePrefix("@")
        val owner = generateSequence(e.parent) { it.parent }
            .takeWhile { it !is PsiFile }
            .filter { it is KtClass || it is KtObjectDeclaration }
            .firstOrNull { label == null || (it as KtNamedDeclaration).name == label }
            ?: return emptyList()
        return supertypes(owner, emptyMap()).ifEmpty {
            val name = if ((owner as? KtClass)?.isEnum == true) "java.lang.Enum" else "java.lang.Object"
            val implicit = KtJava.findClass(e, QualifiedName(name))
            listOfNotNull(implicit?.let { KtTy.Cls(it) })
        }
    }

    /** Implicit receiver inside `x.apply { }`, `with(x) { }`, `fun T.ext()` or a class body. */
    fun thisType(place: PsiElement): KtTy {
        var e: PsiElement? = place.parent
        while (e != null && e !is PsiFile) {
            when {
                e.node.elementType == E.FUNCTION_LITERAL ->
                    lambdaThis(e as KtElement)?.let { return it }
                e is KtFunction && e.receiverTypeReference != null -> return typeOf(e.receiverTypeReference)
                e is KtClass -> {
                    val ownParameters = e
                        .typeParameters
                        .map { KtTy.Param(it) }
                    return KtTy.Cls(e, ownParameters)
                }
                e is KtObjectDeclaration -> return KtTy.Cls(e)
            }
            e = e.parent
        }
        return KtTy.Unknown
    }

    fun typeOf(
        typeRef: PsiElement?,
        subst: Map<PsiElement, KtTy> = emptyMap(),
    ): KtTy {
        typeRef ?: return KtTy.Unknown
        val inner = (typeRef as? KtElement)
            ?.children
            ?.firstOrNull { it.node.elementType in TYPE_NODES }
            ?: return KtTy.Unknown
        val user = if (inner.node.elementType == E.NULLABLE_TYPE) {
            inner
                .children
                .firstOrNull { it.node.elementType in TYPE_NODES }
        } else {
            inner
        }
        if (user?.node?.elementType == E.NULLABLE_TYPE) return typeOf(user.parent, subst)
        if (user?.node?.elementType != E.USER_TYPE) return KtTy.Unknown
        val name = user.children.lastOrNull { it is KtNameReferenceExpression } as? KtNameReferenceExpression
            ?: return KtTy.Unknown
        val args = typeArguments(user as KtElement, subst)
        return when (val target = KtResolver.resolve(name).firstOrNull()) {
            is KtTypeParameter -> subst[target] ?: KtTy.Param(target)
            is KtTypeAlias -> {
                val aliased = subst + target.typeParameters.zip(args).toMap()
                ALIAS_GUARD.run(
                    KtTy.Unknown,
                ) { typeOf(target.typeReference, aliased) }
            }
            is KtClass,
            is KtObjectDeclaration -> KtTy.Cls(target, args)
            is PsiTypeParameter -> subst[target] ?: KtTy.Param(target)
            is PsiClass -> KtTy.Cls(target, args)
            else -> arrayType(name.referencedName, args, name)
        }
    }

    /** Type of the value [target] denotes. */
    fun valueType(
        target: PsiElement?,
        subst: Map<PsiElement, KtTy> = emptyMap(),
    ): KtTy {
        return when (target) {
            is KtProperty -> {
                target
                    .typeReference
                    ?.let { typeOf(it, subst) }
                    ?: target.initializer?.let { inferType(it) }
                    ?: target.delegateExpression?.let { lazyValue(it) }
                    ?: KtTy.Unknown
            }
            is KtParameter -> {
                target
                    .typeReference
                    ?.let { if (target.hasModifier(T.kw("vararg"))) varargType(it, subst) else typeOf(it, subst) }
                    ?: lambdaParameterType(target)
            }
            is KtDestructuringEntry -> target.typeReference?.let { typeOf(it, subst) } ?: destructuredType(target)
            is KtObjectDeclaration -> KtTy.Cls(target)
            is KtClass -> {
                target
                    .body
                    ?.childrenOf<KtObjectDeclaration>()
                    ?.firstOrNull { it.isCompanion }
                    ?.let { KtTy.Cls(it) }
                    ?: KtTy.Cls(target)
            }
            is KtEnumEntry -> PsiTreeUtil.getParentOfType(target, KtClass::class.java)
                ?.let { KtTy.Cls(it) }
                ?: KtTy.Unknown
            is KtElement -> if (target.node.elementType == E.FUNCTION_LITERAL) itType(target) else KtTy.Unknown
            is PsiField -> memberType(target, target.type, subst)
            is PsiMethod -> memberType(target, target.returnType, subst)
            is PsiClass -> KtTy.Cls(target)
            else -> KtTy.Unknown
        }
    }

    /** `x` of `f(x = 1)`. */
    private fun argumentName(argument: PsiElement): String? {
        return (argument as? KtElement)
            ?.child(E.VALUE_ARGUMENT_NAME)
            ?.text
    }

    /**
     * `listOf(a, b)`, `setOf(x)`, `Pair(a, b)`: binds `T` from the arguments passed for `T` / `vararg T`.
     * `xs.map(A::p)` and `xs.map { it.p }`: binds `R` from the result of the function passed for `(T) -> R`.
     */
    private fun argumentSubst(
        method: PsiMethod,
        call: KtElement,
    ): Map<PsiElement, KtTy> {
        if (method.typeParameters.isEmpty()) return emptyMap()
        val params = method.parameterList.parameters
        val offset = if (extensionReceiver(method, call) == null) 0 else 1
        val out = HashMap<PsiElement, KtTy>()
        valueArguments(call).forEachIndexed { i, arg ->
            val name = argumentName(arg)
            val p = params.firstOrNull { it.name == name }
                ?: params.getOrNull(i + offset)
                ?: params.lastOrNull()?.takeIf { it.isVarArgs }
                ?: return@forEachIndexed
            val component = (p.type as? PsiArrayType)
                ?.componentType
                ?.takeIf { p.isVarArgs && arg.node.findChildByType(T.STAR) == null }
            bindArgument(method, component ?: p.type, arg, out)
        }
        val lastType = params
            .lastOrNull()
            ?.type
        call
            .childrenOf(E.LAMBDA_ARGUMENT)
            .forEach { bindArgument(method, lastType, it, out) }
        return out
    }

    /**
     * What `arrayOf(a)`, `Array(3) { a }` or `intArrayOf(1)` gives: the compiler makes these arrays, not a function.
     */
    private fun arrayCallType(
        name: String?,
        call: KtElement,
    ): KtTy {
        val arguments = typeArguments(call, emptyMap())
        // no argument of these two is an element
        if (name == "arrayOfNulls" || name == "emptyArray") return arrayType("Array", arguments, call)
        val arrayName = name
            ?.removeSuffix("Of")
            ?.takeIf { it != name }
            ?.replaceFirstChar { it.uppercase() }
        val type = arrayType(arrayName ?: name, arguments, call)
        if (type != KtTy.Arr(KtTy.Unknown)) return type
        val argument = call
            .childrenOf(E.LAMBDA_ARGUMENT)
            .firstOrNull()
            ?: valueArguments(call).lastOrNull()
        val value = argument
            ?.children
            ?.lastOrNull { it is KtElement }
        val element = when {
            name == "Array" -> functionResult(value)
            argument?.node?.findChildByType(T.STAR) != null -> elementType(inferType(value))
            else -> inferType(value)
        }
        return KtTy.Arr(element)
    }

    /** The array that Kotlin calls [name], or unknown when it is not the name of an array. */
    private fun arrayType(
        name: String?,
        arguments: List<KtTy>,
        place: PsiElement,
    ): KtTy {
        if (name == "Array") return KtTy.Arr(arguments.firstOrNull() ?: KtTy.Unknown)
        val element = name
            ?.removeSuffix("Array")
            ?.takeIf { it != name && it in PRIMITIVES }
            ?: return KtTy.Unknown
        return KtTy.Arr(
            builtin(place, element),
            isPrimitive = true,
        )
    }

    /** [ty] as the one of its supertypes that [names] has: `class U : ArrayList<B>()` is an `Iterable<B>`. */
    private fun asSupertype(
        ty: KtTy,
        names: Set<String>,
    ): KtTy.Cls? {
        val subst = substOf(ty)
        val owner = subst
            .keys
            .mapNotNull { (it as? PsiTypeParameter)?.owner as? PsiClass }
            .firstOrNull { it.qualifiedName in names }
            ?: return null
        val arguments = owner
            .typeParameters
            .map { subst[it] ?: KtTy.Unknown }
        return KtTy.Cls(owner, arguments)
    }

    /**
     * Binds the type parameters of [type] to what [ty] has in their place: `Iterable<R>` and a `List<B>` bind `R` to
     * `B`.
     */
    private fun bind(
        method: PsiMethod,
        type: PsiType?,
        ty: KtTy,
        out: MutableMap<PsiElement, KtTy>,
    ) {
        // the parameter of a Java class whose arguments are not known
        if (ty == KtTy.Unknown || (ty as? KtTy.Param)?.param is PsiTypeParameter) return
        val bound = if (type is PsiWildcardType) type.bound else type
        if (bound is PsiArrayType) {
            (ty as? KtTy.Arr)?.let { bind(
                method,
                bound.componentType,
                it.element,
                out,
            ) }
            return
        }
        val classType = bound as? PsiClassType ?: return
        val cls = KtJava.classOf(classType, method) ?: return
        if (cls is PsiTypeParameter) {
            out.putIfAbsent(cls, ty)
            return
        }
        val subst = substOf(ty)
        cls
            .typeParameters
            .zip(classType.parameters)
            .forEach { (parameter, argument) -> bind(
                method,
                argument,
                subst[parameter] ?: KtTy.Unknown,
                out,
            ) }
    }

    /**
     * Binds the type parameters that [type] names, from the value of [argument] or from the result of the function that
     * it is.
     */
    private fun bindArgument(
        method: PsiMethod,
        type: PsiType?,
        argument: PsiElement,
        out: MutableMap<PsiElement, KtTy>,
    ) {
        val value = argument
            .children
            .lastOrNull { it is KtElement }
        if (type !is PsiClassType || !type.className.matches(COMPILED_FUNCTION)) {
            val valueType = inferType(value)
            bind(method, type, valueType, out)
            return
        }
        val result = type
            .parameters
            .lastOrNull()
        val resultType = functionResult(value)
        bind(method, result, resultType, out)
    }

    private fun builtin(
        place: PsiElement,
        name: String,
    ): KtTy {
        return KtJava
            .builtin(place, name)
            ?.let { KtTy.Cls(it) }
            ?: KtTy.Unknown
    }

    private fun callType(call: KtElement): KtTy {
        val callee = call.children.firstOrNull() as? KtNameReferenceExpression ?: return KtTy.Unknown
        val subst = receiverSubst(call)
        return when (val target = KtResolver.resolve(callee).firstOrNull()) {
            is KtFunction -> returnType(target, subst)
            is KtClass -> {
                val arguments = typeArguments(call, emptyMap())
                KtTy.Cls(target, arguments)
            }
            is PsiMethod -> javaCallType(target, call, subst)
            is PsiClass -> {
                val arguments = typeArguments(call, emptyMap())
                KtTy.Cls(target, arguments)
            }
            is KtParameter -> KtTy.Unknown // invoking a function-typed parameter
            null -> {
                val name = callee.referencedName
                arrayCallType(name, call).takeUnless { it == KtTy.Unknown } ?: scopeFunctionResult(name, call)
            }
            else -> scopeFunctionResult(callee.referencedName, call)
        }
    }

    /**
     * The parameter [index] of the lambda [literal] given to a function on a collection of type [receiverTy], or null
     * for another one.
     */
    private fun collectionArgumentType(
        literal: KtElement,
        call: KtElement,
        receiverTy: KtTy,
        index: Int,
    ): KtTy? {
        val name = (call.children.firstOrNull() as? KtNameReferenceExpression)?.referencedName
        val element = elementType(receiverTy).takeUnless { it == KtTy.Unknown } ?: return null
        val count = (literal.child(E.VALUE_PARAMETER_LIST) as? KtElement)
            ?.childrenOf<KtParameter>()
            ?.size
            ?: 0
        return when {
            // the `forEach` of a Java map: `{ key, value -> … }`
            name == "forEach" && count == 2 -> asSupertype(receiverTy, MAP)?.args?.getOrNull(index)
            name in INDEXED && index == 0 -> builtin(call, "Int")
            name in INDEXED && index == 1 -> element
            name == "fold" && count == 2 && index == 0 -> {
                val arguments = valueArguments(call)
                val initial = (arguments.firstOrNull { argumentName(it) == "initial" } ?: arguments.firstOrNull())
                    ?.children
                    ?.lastOrNull { it is KtElement }
                inferType(initial)
            }
            name == "fold" && count == 2 && index == 1 -> element
            name == "fold" && index == 0 && isSuccess(literal, call) -> element
            name == "reduce" || name == "sortedWith" -> element
            (name == "chunked" || name == "windowed") && index == 0 -> {
                (builtin(call, "List") as? KtTy.Cls)?.let { KtTy.Cls(it.decl, listOf(element)) }
            }
            index == 0 && name in IT_IS_ELEMENT -> element
            else -> null
        }
    }

    /**
     * `val (a, b) = expr`, `for ((k, v) in map)`, `{ (a, b) -> }`: the n-th component of the value — a data class
     * constructor property, `Pair`/`Triple` arguments, or a map entry key/value.
     */
    private fun destructuredType(entry: KtDestructuringEntry): KtTy {
        val decl = entry.parent as? KtElement ?: return KtTy.Unknown
        val index = decl
            .childrenOf<KtDestructuringEntry>()
            .indexOf(entry)
        val holder = decl.parent
        val whole: KtTy = when {
            holder?.node?.elementType == E.FOR -> iteratedType(holder as KtElement)
            holder is KtParameter -> lambdaParameterType(holder)
            else -> {
                val value = decl
                    .children
                    .lastOrNull { it is KtElement && it !is KtDestructuringEntry }
                inferType(value)
            }
        }
        if (whole is KtTy.Arr) return whole.element
        val cls = whole as? KtTy.Cls ?: return KtTy.Unknown
        return when (val d = cls.decl) {
            is KtClass -> {
                val subst = substOf(cls)
                d
                    .primaryConstructorParameters
                    .getOrNull(index)
                    ?.typeReference
                    ?.let { typeOf(it, subst) }
                    ?: KtTy.Unknown
            }
            is PsiClass -> {
                when (d.qualifiedName) {
                    "kotlin.Pair",
                    "kotlin.Triple",
                    "java.util.Map.Entry" -> cls.args.getOrNull(index) ?: KtTy.Unknown
                    else -> KtTy.Unknown
                }
            }
            else -> KtTy.Unknown
        }
    }

    /** `x` of `x.f()` when [method] is a compiled extension, null when it is a member or `Optional.of(x)`. */
    private fun extensionReceiver(
        method: PsiMethod,
        call: KtElement,
    ): PsiElement? {
        if (!method.hasModifierProperty(PsiModifier.STATIC)) return null
        val receiver = KtResolver.receiverOf(call) ?: return null
        val isQualifier = KtResolver
            .namespaceOf(receiver)
            .any { it is Namespace.Pkg || (it as? Namespace.Decl)?.element is PsiClass }
        return receiver.takeUnless { isQualifier }
    }

    /**
     * `cards.toList()` compiles to `CollectionsKt.toList(Iterable<T>)`: binds `T` from the receiver type, so the result
     * is `List<Card>` rather than `List<T>`.
     */
    private fun extensionSubst(
        method: PsiMethod,
        call: KtElement,
    ): Map<PsiElement, KtTy> {
        if (method.typeParameters.isEmpty()) return emptyMap()
        val receiver = extensionReceiver(method, call) ?: return emptyMap()
        val first = method
            .parameterList
            .parameters
            .firstOrNull()
            ?.type
        val receiverType = inferType(receiver)
        val out = HashMap<PsiElement, KtTy>()
        bind(method, first, receiverType, out)
        return out
    }

    /** What a call of the function [value] gives: `{ it.p }`, `A::p`, `::A`, `fun(a: A) = a.p`. */
    private fun functionResult(value: PsiElement?): KtTy {
        return when (value?.node?.elementType) {
            E.ANNOTATED_EXPRESSION,
            E.LABELED_EXPRESSION,
            E.PARENTHESIZED -> {
                val inner = value
                    .children
                    .lastOrNull { it is KtElement }
                functionResult(inner)
            }
            E.CALLABLE_REFERENCE_EXPRESSION -> referencedResult(value.lastChild as? KtNameReferenceExpression)
            E.FUN -> (value as? KtFunction)?.let { returnType(it) } ?: KtTy.Unknown
            E.LAMBDA_EXPRESSION -> {
                val literal = (value as KtElement).child(E.FUNCTION_LITERAL) as? KtElement
                val last = literal
                    ?.child(E.BLOCK)
                    ?.children
                    ?.lastOrNull { it is KtElement }
                val returned = last
                    ?.takeIf { it.node.elementType == E.RETURN }
                    ?.children
                    ?.lastOrNull { it is KtElement }
                inferType(returned ?: last)
            }
            else -> KtTy.Unknown
        }
    }

    /** `map[key]` is the value type, `list[i]` the element type. */
    private fun indexedType(container: KtTy): KtTy {
        return asSupertype(container, MAP)
            ?.args
            ?.getOrNull(1)
            ?: (container as? KtTy.Cls)?.args?.takeIf { it.size == 2 }?.get(1)
            ?: elementType(container)
    }

    private fun infer(e: PsiElement): KtTy {
        return when (e.node.elementType) {
            E.ARRAY_ACCESS_EXPRESSION -> {
                val container = e
                    .children
                    .firstOrNull { it is KtElement }
                val containerType = inferType(container)
                indexedType(containerType)
            }
            E.BINARY_WITH_TYPE -> {
                val type = (e as KtElement).child(E.TYPE_REFERENCE)
                typeOf(type)
            }
            E.BLOCK -> {
                val last = e
                    .children
                    .lastOrNull { it is KtElement }
                inferType(last)
            }
            E.BOOLEAN_CONSTANT -> builtin(e, "Boolean")
            E.CALL_EXPRESSION -> callType(e as KtElement)
            E.CHARACTER_CONSTANT -> builtin(e, "Char")
            E.DOT_QUALIFIED_EXPRESSION,
            E.SAFE_ACCESS_EXPRESSION -> {
                val selector = e
                    .children
                    .lastOrNull()
                inferType(selector)
            }
            E.EXPRESSION -> if (isSuper(e)) superTypes(e).firstOrNull() ?: KtTy.Unknown else KtTy.Unknown
            E.FLOAT_CONSTANT -> {
                val name = if (e.text.endsWith('f') || e.text.endsWith('F')) "Float" else "Double"
                builtin(e, name)
            }
            E.IF -> {
                val then = (e as KtElement)
                    .child(E.THEN)
                    ?.children
                    ?.firstOrNull()
                inferType(then)
            }
            E.INTEGER_CONSTANT -> integerType(e)
            E.PARENTHESIZED,
            E.ANNOTATED_EXPRESSION,
            E.LABELED_EXPRESSION -> {
                val inner = e
                    .children
                    .lastOrNull { it is KtElement }
                inferType(inner)
            }
            E.POSTFIX_EXPRESSION -> {
                val operand = e
                    .children
                    .firstOrNull { it is KtElement }
                inferType(operand)
            }
            E.REFERENCE_EXPRESSION -> {
                val target = KtResolver
                    .resolve(e as KtNameReferenceExpression)
                    .firstOrNull()
                KtSmartCasts.castOf(e, target) ?: valueType(target, receiverSubst(e))
            }
            E.STRING_TEMPLATE -> builtin(e, "String")
            E.THIS_EXPRESSION -> thisType(e)
            E.TRY -> {
                val block = (e as KtElement).child(E.BLOCK)
                inferType(block)
            }
            E.WHEN -> {
                val branch = (e as KtElement)
                    .child(E.WHEN_ENTRY)
                    ?.children
                    ?.lastOrNull { it is KtElement }
                inferType(branch)
            }
            else -> KtTy.Unknown
        }
    }

    /** `1` is an `Int`, `1L` a `Long`; unsigned literals (`1u`) have no Java counterpart. */
    private fun integerType(literal: PsiElement): KtTy {
        val suffix = literal
            .text
            .lowercase()
            .takeLastWhile { it == 'u' || it == 'l' }
        return when (suffix) {
            "" -> builtin(literal, "Int")
            "l" -> builtin(literal, "Long")
            else -> KtTy.Unknown
        }
    }

    /** Whether [literal] is the first function of `result.fold({ value -> … }, { error -> … })`. */
    private fun isSuccess(
        literal: KtElement,
        call: KtElement,
    ): Boolean {
        val argument = generateSequence(literal.parent) { it.parent }
            .takeWhile { it.node.elementType in LAMBDA_WRAPPERS }
            .firstOrNull { it.node.elementType == E.VALUE_ARGUMENT }
            ?: return false
        val name = argumentName(argument) ?: return valueArguments(call).first() == argument
        return name == "onSuccess"
    }

    /** The element type of the range of the `for` [loop]. */
    private fun iteratedType(loop: KtElement): KtTy {
        val range = loop
            .child(E.LOOP_RANGE)
            ?.children
            ?.firstOrNull()
        val rangeType = inferType(range)
        return elementType(rangeType)
    }

    private fun javaCallType(
        method: PsiMethod,
        call: KtElement,
        subst: Map<PsiElement, KtTy>,
    ): KtTy {
        if (method.isConstructor) {
            val arguments = typeArguments(call, emptyMap())
            return method
                .containingClass
                ?.let { KtTy.Cls(it, arguments) }
                ?: KtTy.Unknown
        }
        val written = method
            .typeParameters
            .zip(typeArguments(call, emptyMap()))
            .filter { (_, type) -> type != KtTy.Unknown }
        val bound = subst + argumentSubst(method, call) + extensionSubst(method, call) + written
        return memberType(method, method.returnType, bound)
    }

    private fun lambdaArgumentType(
        literal: KtElement,
        index: Int,
    ): KtTy {
        val call = callOfLambda(literal) ?: return KtTy.Unknown
        val callee = (call.children.firstOrNull() as? KtNameReferenceExpression) ?: return KtTy.Unknown
        val name = callee.referencedName
        val receiver = KtResolver.receiverOf(call)
        val receiverTy = inferType(receiver)
        if (index == 0 && name in IT_IS_RECEIVER) return receiverTy
        collectionArgumentType(literal, call, receiverTy, index)?.let { return it }
        // Declared function: take the function-type parameter the lambda is passed to.
        val fn = KtResolver.resolve(callee).firstOrNull() as? KtFunction ?: return KtTy.Unknown
        val fnType = fn
            .valueParameters
            .lastOrNull()
            ?.typeReference
            ?.children
            ?.firstOrNull { it.node.elementType == E.FUNCTION_TYPE }
            ?: return KtTy.Unknown
        val params = ((fnType as KtElement).child(E.VALUE_PARAMETER_LIST) as? KtElement)
            ?.childrenOf<KtParameter>()
            .orEmpty()
        val receiverSubst = substOf(receiverTy)
        return params
            .getOrNull(index)
            ?.typeReference
            ?.let { typeOf(it, receiverSubst) }
            ?: KtTy.Unknown
    }

    /** Parameter of a lambda without explicit type: `list.map { x -> … }`. */
    private fun lambdaParameterType(param: KtParameter): KtTy {
        val list = param.parent ?: return KtTy.Unknown
        val literal = list.parent ?: return KtTy.Unknown
        if (literal.node.elementType == E.FUNCTION_LITERAL) {
            val index = (list as? KtElement)
                ?.childrenOf<KtParameter>()
                ?.indexOf(param)
                ?: 0
            return lambdaArgumentType(literal as KtElement, index)
        }
        // `for (x in xs)`
        val loop = listOf(list, literal).firstOrNull { it.node.elementType == E.FOR } ?: return KtTy.Unknown
        return iteratedType(loop as KtElement)
    }

    /** `val x by lazy { Foo() }` */
    private fun lazyValue(delegate: PsiElement): KtTy {
        val lambda = PsiTreeUtil
            .collectElements(
                delegate,
            ) { it.node?.elementType == E.FUNCTION_LITERAL }
            .firstOrNull()
        val block = (lambda as? KtElement)?.child(E.BLOCK) ?: return KtTy.Unknown
        return inferType(block)
    }

    /** The type of the value of [member]: Java writes `int` where Kotlin has an `Int`. */
    private fun memberType(
        member: PsiMember,
        type: PsiType?,
        subst: Map<PsiElement, KtTy>,
    ): KtTy {
        if (type?.deepComponentType !is PsiPrimitiveType) return fromPsiType(type, member, subst)
        // compiled Kotlin also writes a `UInt` or a `Duration` as an `int` or a `long`
        if (member.containingClass?.hasAnnotation("kotlin.Metadata") == true) return KtTy.Unknown
        if (type !is PsiPrimitiveType) return fromPsiType(type, member, subst)
        val boxed = type.getBoxedType(member)
        return fromPsiType(boxed, member, subst)
    }

    private fun parametersOf(decl: PsiElement): List<PsiElement> {
        return when (decl) {
            is KtClass -> decl.typeParameters
            is PsiClass -> decl.typeParameters.toList()
            else -> emptyList()
        }
    }

    /** Generic arguments of the receiver when [ref] is `receiver.ref`. */
    private fun receiverSubst(ref: PsiElement): Map<PsiElement, KtTy> {
        val receiver = KtResolver.receiverOf(ref) ?: return emptyMap()
        val receiverType = inferType(receiver)
        return substOf(receiverType)
    }

    /** What the function, the constructor or the property [name] of `A::name` gives. */
    private fun referencedResult(name: KtNameReferenceExpression?): KtTy {
        name ?: return KtTy.Unknown
        val subst = receiverSubst(name)
        return when (val target = KtResolver.resolve(name).firstOrNull()) {
            is KtClass -> KtTy.Cls(target)
            is KtFunction -> returnType(target, subst)
            is PsiMethod -> if (target.isConstructor) valueType(target.containingClass) else valueType(target, subst)
            else -> valueType(target, subst)
        }
    }

    /**
     * `x.apply { … }`, `x.also { … }` and `x.orEmpty()` return `x`. No class file shows `orEmpty` and `get` of an
     * array.
     */
    private fun scopeFunctionResult(
        name: String?,
        call: KtElement,
    ): KtTy {
        val receiver = KtResolver.receiverOf(call) ?: return KtTy.Unknown
        return when (name) {
            "apply",
            "also",
            "orEmpty" -> inferType(receiver)
            "get" -> (inferType(receiver) as? KtTy.Arr)?.element ?: KtTy.Unknown
            else -> KtTy.Unknown
        }
    }

    /** The types that [decl] writes as its supertypes, with the arguments of [subst]. */
    private fun supertypes(
        decl: PsiElement,
        subst: Map<PsiElement, KtTy>,
    ): List<KtTy> {
        return when (decl) {
            is KtClass -> decl.superTypeReferences.map { typeOf(it, subst) }
            is KtObjectDeclaration -> decl.superTypeReferences.map { typeOf(it, subst) }
            is PsiClass -> decl.superTypes.map { fromPsiType(it, decl, subst) }
            else -> emptyList()
        }
    }

    /** `Foo<A, B>`, `foo<A, B>()`: the types of the type arguments of [owner]. */
    private fun typeArguments(
        owner: KtElement,
        subst: Map<PsiElement, KtTy>,
    ): List<KtTy> {
        return owner
            .child(E.TYPE_ARGUMENT_LIST)
            ?.children
            .orEmpty()
            .filter { it.node.elementType == E.TYPE_PROJECTION }
            .map {
                val type = (it as KtElement).child(E.TYPE_REFERENCE)
                typeOf(type, subst)
            }
    }

    private fun valueArguments(call: KtElement): List<PsiElement> {
        return call
            .child(E.VALUE_ARGUMENT_LIST)
            ?.children
            .orEmpty()
            .filter { it.node.elementType == E.VALUE_ARGUMENT }
    }

    /** The array that the function sees for `vararg x: A`. */
    private fun varargType(
        typeRef: KtElement,
        subst: Map<PsiElement, KtTy>,
    ): KtTy {
        return KtTy.Arr(
            typeOf(typeRef, subst),
            isPrimitive = typeRef.text in PRIMITIVES,
        )
    }
}

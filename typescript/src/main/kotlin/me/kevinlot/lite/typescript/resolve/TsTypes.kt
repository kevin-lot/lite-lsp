package me.kevinlot.lite.typescript.resolve

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.LiteChain
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.typescript.lexer.TsTokens as T
import me.kevinlot.lite.typescript.parser.TsElementTypes as E
import me.kevinlot.lite.typescript.psi.TsClass
import me.kevinlot.lite.typescript.psi.TsElement
import me.kevinlot.lite.typescript.psi.TsFunction
import me.kevinlot.lite.typescript.psi.TsModuleSpecifier
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import me.kevinlot.lite.typescript.psi.TsReferenceExpr
import me.kevinlot.lite.typescript.psi.TsShorthandProperty

/** Just enough types to find members: declared, inferred from initializers, calls, `new`, `await`, callbacks. */
sealed class TsTy {
    /** The number of types in this one, itself included: to compare two types reads them all. */
    open val size: Long = 1

    /**
     * Something callable: a function-like declaration, a function type, a call signature. [env]: the type of each type
     * parameter, and of the owner class for `this`.
     */
    data class Fn(
        val sig: PsiElement,
        val env: Map<PsiElement, TsTy>,
        val self: TsTy? = null,
    ) : TsTy() {
        override val size = 1 + env.values.sumOf { it.size } + (self?.size ?: 0)
    }

    /** A type of the language embedding JavaScript (see [TsHostType]). */
    data class Host(
        val type: TsHostType,
    ) : TsTy()

    /** Instance of a class / interface / enum. */
    data class Inst(
        val decl: PsiElement,
        val args: List<TsTy> = emptyList(),
    ) : TsTy() {
        override val size = 1 + args.sumOf { it.size }
    }

    /** Object type literal or object literal. */
    data class Obj(
        val node: PsiElement,
        val env: Map<PsiElement, TsTy>,
    ) : TsTy() {
        override val size = 1 + env.values.sumOf { it.size }
    }

    /** A class itself, an enum object, a namespace, a module (`import * as m`). */
    data class Static(
        val decl: PsiElement,
    ) : TsTy()

    data class Union(
        val parts: List<TsTy>,
    ) : TsTy() {
        override val size = 1 + parts.sumOf { it.size }
    }

    data object Unknown : TsTy()
}

/** A member found on a type: its declaration, and the [receiver] type to evaluate it in. */
data class TsMember(
    val element: PsiElement,
    val receiver: TsTy,
)

object TsTypes {
    private const val MAX_SELF_EXPANSIONS = 3
    private const val MAX_SIZE = 10_000

    private val EXPANSION_GUARD = RecursionGuard(maxRuns = 1_000)
    private val CHAIN = LiteChain(::receiver)
    private val GUARD = RecursionGuard(40)
    private val EXPR = Key.create<CachedValue<TsTy>>("lite.ts.exprTy")
    private val DECL = Key.create<CachedValue<TsTy>>("lite.ts.declTy")
    private val ES5_ASSIGNED = Key.create<CachedValue<Map<Assigned, List<TsReferenceExpr>>>>("lite.ts.es5Assigned")
    private val MEMBERS = Key.create<CachedValue<Map<String, List<TsNamedDecl>>>>("lite.ts.members")
    private val MERGED = Key.create<CachedValue<List<TsClass>>>("lite.ts.merged")
    private val EXPANDING = ThreadLocal.withInitial { HashMap<PsiElement, Int>() }
    private val PRIMITIVES = mapOf(
        "string" to "String",
        "number" to "Number",
        "boolean" to "Boolean",
        "bigint" to "BigInt",
        "symbol" to "Symbol",
        "object" to "Object",
    )
    private val ITERABLES = setOf(
        "Array",
        "ReadonlyArray",
        "Set",
        "ReadonlySet",
        "Iterable",
        "IterableIterator",
        "Iterator",
        "AsyncIterable",
        "AsyncIterableIterator",
        "Generator",
        "AsyncGenerator",
        "ArrayLike",
        "NodeListOf",
        "HTMLCollectionOf",
        "ArrayIterator",
        "SetIterator",
    )
    private val PROMISES = setOf("Promise", "PromiseLike")

    private val ES5_CONSTRUCTORS = setOf(
        E.FUNCTION_DECLARATION,
        E.FUNCTION_EXPRESSION,
    )

    private val PARAMETER_PROPERTY = listOf(
        "public",
        "private",
        "protected",
        "readonly",
    )

    fun awaited(t: TsTy): TsTy {
        if (t is TsTy.Union) {
            val parts = t
                .parts
                .map { awaited(it) }
            return union(parts)
        }
        if (t !is TsTy.Inst || (t.decl as? TsNamedDecl)?.name !in PROMISES) return t
        val promised = t
            .args
            .firstOrNull()
            ?: TsTy.Unknown
        return awaited(promised)
    }

    /** Where a member is really declared: `{ helper }` is the variable/function `helper`. */
    fun declarationOf(member: PsiElement): PsiElement {
        return (member as? TsShorthandProperty)
            ?.reference
            ?.resolve()
            ?: member
    }

    fun declTy(d: PsiElement?): TsTy {
        d ?: return TsTy.Unknown
        return GUARD.run(
            TsTy.Unknown,
        ) { LiteCache.cachedNonRecursive(
            d,
            DECL,
            TsLibraryOracle,
            TsTy.Unknown,
        ) { computeDecl(d) } }
    }

    fun elementOf(t: TsTy): TsTy {
        return when (t) {
            is TsTy.Inst -> {
                when ((t.decl as? TsNamedDecl)?.name) {
                    in ITERABLES -> t.args.firstOrNull() ?: TsTy.Unknown
                    "String" -> t
                    "Map",
                    "ReadonlyMap" -> TsTy.Unknown
                    else -> {
                        expanding(
                            t.decl,
                            TsTy.Unknown,
                        ) {
                            supertypes(t).firstNotNullOfOrNull { s ->
                                elementOf(s).takeIf { it != TsTy.Unknown }
                            } ?: TsTy.Unknown
                        }
                    }
                }
            }
            is TsTy.Union -> {
                val elements = t
                    .parts
                    .map { elementOf(it) }
                union(elements)
            }
            else -> TsTy.Unknown
        }
    }

    fun exprTy(e: PsiElement?): TsTy {
        e ?: return TsTy.Unknown
        return CHAIN.read(e, ::cached)
    }

    /** Members named [name] of a value of type [ty], each with the receiver type to evaluate it in. */
    fun members(
        ty: TsTy,
        name: String,
    ): List<TsMember> {
        return GUARD.run(
            emptyList(),
        ) {
            when (ty) {
                is TsTy.Inst -> {
                    instanceMembers(ty, name).ifEmpty {
                        if ((ty.decl as? TsNamedDecl)?.name == "Object" || ty.decl !is TsClass) {
                            emptyList()
                        } else {
                            TsGlobals
                                .type("Object", ty.decl)
                                ?.let { instanceMembers(TsTy.Inst(it), name) }
                                .orEmpty()
                        }
                    }
                }
                is TsTy.Static -> staticMembers(ty, name)
                is TsTy.Obj -> objectMembers(ty, name)
                is TsTy.Fn -> {
                    es5Members(ty.sig, name, static = true)
                        .map { TsMember(it, ty) }
                        .ifEmpty {
                            TsGlobals
                                .type("Function", ty.sig)
                                ?.let { instanceMembers(TsTy.Inst(it), name) }
                                .orEmpty()
                        }
                }
                is TsTy.Union -> ty.parts.flatMap { members(it, name) }
                is TsTy.Host -> ty.type.hostMembers(name).map { TsMember(it, ty) }
                TsTy.Unknown -> emptyList()
            }
        }
    }

    /** Type of member [m] read on [receiver] (generic parameters of the receiver substituted). */
    fun memberTy(
        m: PsiElement,
        receiver: TsTy,
    ): TsTy {
        val env = envOf(receiver)
        return when (m.node.elementType) {
            E.ENUM_MEMBER -> TsTy.Inst(m.parent)
            E.METHOD -> if ((m as TsFunction).isGetter) {
                m
                    .returnType
                    ?.let { tyOf(it, env) }
                    ?: TsTy.Unknown
            } else {
                TsTy.Fn(m, env, receiver)
            }
            E.PROPERTY,
            E.PARAMETER -> (m as TsElement).typeNode?.let { tyOf(it, env) }
                ?: m.initializer?.let { exprTy(it) }
                ?: TsTy.Unknown
            E.PROPERTY_ASSIGNMENT -> lastOperandTy(m)
            E.SHORTHAND_PROPERTY -> (m as TsShorthandProperty).reference?.resolve()?.let { declTy(it) } ?: TsTy.Unknown
            else -> declTy(m)
        }
    }

    /** Type of the value a destructuring pattern takes apart. */
    fun patternTy(pattern: PsiElement): TsTy {
        val parent = pattern.parent ?: return TsTy.Unknown
        return when (parent.node.elementType) {
            E.ARRAY_PATTERN -> {
                val arrayTy = patternTy(parent)
                elementOf(arrayTy)
            }
            E.PARAMETER -> parameterTy(parent as TsNamedDecl)
            E.PATTERN_PROPERTY -> {
                val objectTy = patternTy(parent.parent)
                val key = (parent as TsElement)
                    .child(E.PROPERTY_KEY)
                    ?.text
                member(objectTy, key)
            }
            E.VARIABLE -> variableTy(parent as TsElement)
            else -> TsTy.Unknown
        }
    }

    fun supertypes(ty: TsTy.Inst): List<TsTy> {
        val cls = ty.decl as? TsClass ?: return emptyList()
        val clause = cls.extendsClause as? TsElement ?: return emptyList()
        val env = envOf(ty)
        if (cls.isInterface) return types(clause).map { tyOf(it, env) }
        val expr = operands(clause).firstOrNull { it is TsReferenceExpr } as? TsReferenceExpr ?: return emptyList()
        val args = clause
            .child(E.TYPE_ARGUMENT_LIST)
            ?.let { types(it) }
            .orEmpty()
            .map { tyOf(it, env) }
        val base = TsResolver
            .resolve(expr)
            .firstOrNull { it is TsClass }
            ?: expr.referencedName?.let { n ->
                TsResolver
                    .resolveName(n, expr, Space.TYPE)
                    .firstOrNull { it is TsClass }
            }
        val baseTy = base?.let { TsTy.Inst(it, args) }
        return listOfNotNull(baseTy)
    }

    /**
     * The type that [node] writes. `P<T, T>` through some aliases doubles at each one: a type that is too large is
     * unknown.
     */
    fun tyOf(
        node: PsiElement?,
        env: Map<PsiElement, TsTy>,
    ): TsTy {
        val ty = GUARD.run(
            TsTy.Unknown,
        ) {
            node ?: return@run TsTy.Unknown
            when (node.node.elementType) {
                E.ARRAY_TYPE -> {
                    val elementTy = firstTypeTy(node, env)
                    global("Array", node, listOf(elementTy))
                }
                E.CONDITIONAL_TYPE -> {
                    val parts = types(node)
                    val trueType = parts.getOrNull(2)
                    val falseType = parts.getOrNull(3)
                    val branches = listOfNotNull(trueType, falseType).map { tyOf(it, env) }
                    union(branches)
                }
                E.FUNCTION_TYPE,
                E.CONSTRUCTOR_TYPE -> TsTy.Fn(node, env)
                E.IMPORT_TYPE -> importType(node as TsElement, env)
                E.INDEXED_ACCESS_TYPE -> indexedAccess(node, env)
                E.LITERAL_TYPE -> literal(node.firstChild, node)
                E.MAPPED_TYPE -> mapped(node as TsElement, env)
                E.OBJECT_TYPE -> TsTy.Obj(node, env)
                E.PAREN_TYPE -> firstTypeTy(node, env)
                E.TEMPLATE_TYPE -> global("String", node)
                E.THIS_TYPE -> owner(node)?.let { env[it] ?: TsTy.Inst(it) } ?: TsTy.Unknown
                E.TUPLE_TYPE -> {
                    val items = types(node).map { tyOf(it, env) }
                    val itemTy = union(items)
                    global("Array", node, listOf(itemTy))
                }
                E.TYPE_OPERATOR -> if (node.firstChild?.text == "keyof") global("String", node) else firstTypeTy(
                    node,
                    env,
                )
                E.TYPE_PREDICATE -> global("Boolean", node)
                E.TYPE_REFERENCE -> typeReference(node as TsElement, env)
                E.TYPEOF_TYPE -> (node as TsElement).child(E.REFERENCE)?.let { exprTy(it) } ?: TsTy.Unknown
                E.UNION_TYPE,
                E.INTERSECTION_TYPE -> {
                    val parts = types(node).map { tyOf(it, env) }
                    union(parts)
                }
                else -> TsTy.Unknown
            }
        }
        return ty.takeIf { it.size <= MAX_SIZE } ?: TsTy.Unknown
    }

    fun union(parts: List<TsTy>): TsTy {
        val flat = parts
            .flatMap { if (it is TsTy.Union) it.parts else listOf(it) }
            .filter { it != TsTy.Unknown }
            .distinct()
        return when (flat.size) {
            0 -> TsTy.Unknown
            1 -> flat[0]
            else -> TsTy.Union(flat)
        }
    }

    private fun arrayElementTy(e: PsiElement): TsTy {
        if (e.node.elementType == E.SPREAD) {
            val spreadTy = firstOperandTy(e)
            return elementOf(spreadTy)
        }
        return exprTy(e)
    }

    /** Top-level `a.b = …` targets of a file, by qualifier text (without spaces) and name. */
    private fun assignedMembers(file: PsiFile): Map<Assigned, List<TsReferenceExpr>> {
        return LiteCache.cached(
            file,
            ES5_ASSIGNED,
            TsLibraryOracle,
        ) {
            file
                .children
                .filter { it.node.elementType == E.EXPRESSION_STATEMENT }
                .mapNotNull {
                    it.firstChild?.takeIf { a ->
                        a.node.elementType == E.ASSIGNMENT_EXPRESSION
                    }?.firstChild as? TsReferenceExpr
                }
                .groupBy { Assigned(
                    it.qualifier?.text?.replace(" ", ""),
                    it.referencedName,
                ) }
        }
    }

    /** Type parameters bound to arguments, then to their defaults. */
    private fun bind(
        params: List<TsNamedDecl>,
        args: List<TsTy>,
        env: Map<PsiElement, TsTy>,
    ): Map<PsiElement, TsTy> {
        return params
            .withIndex()
            .associate { (i, p) ->
                p as PsiElement to
                    (args.getOrNull(i)
                        ?: p.takeIf { it.hasToken(T.EQ) }
                            ?.let {
                                val default = types(it).lastOrNull()
                                tyOf(default, env)
                            }
                        ?: TsTy.Unknown)
            }
    }

    /** Explicit `f<T>()`, else `T` bound from arguments whose parameter is typed `T` or `T[]` (callbacks excluded). */
    private fun bindCall(
        sig: PsiElement,
        call: TsElement,
        env: Map<PsiElement, TsTy>,
    ): Map<PsiElement, TsTy> {
        val tps = (sig as? TsElement)
            ?.typeParameters
            .orEmpty()
        if (tps.isEmpty()) return emptyMap()
        call
            .child(E.TYPE_ARGUMENT_LIST)
            ?.let { list ->
                val typeArgs = types(list).map { tyOf(it, env) }
                return bind(tps, typeArgs, env)
            }
        val args = call
            .child(E.ARGUMENT_LIST)
            ?.let { operands(it) }
            .orEmpty()
        val out = HashMap<PsiElement, TsTy>()
        (sig as? TsElement)
            ?.parameters
            .orEmpty()
            .forEachIndexed { i, p ->
                val arg = args.getOrNull(i) ?: return@forEachIndexed
                val ann = p.typeNode ?: return@forEachIndexed
                if (arg.node.elementType in E.FUNCTIONS) {
                    // `map<U>(cb: (v: T) => U)`: U is what the callback returns
                    val fnType = functionTypeIn(ann) ?: return@forEachIndexed
                    val ret = types(fnType).lastOrNull() ?: return@forEachIndexed
                    val tp = typeParameterIn(ret, tps) ?: return@forEachIndexed
                    if (tp !in out) {
                        returnTy(TsTy.Fn(arg, emptyMap()), null)
                            .takeIf { it != TsTy.Unknown }
                            ?.let { out[tp] = awaited(it) }
                    }
                    return@forEachIndexed
                }
                val (refNode, element) = when (ann.node.elementType) {
                    E.ARRAY_TYPE -> (types(ann).firstOrNull() ?: return@forEachIndexed) to true
                    E.TYPE_REFERENCE -> ann to false
                    else -> return@forEachIndexed
                }
                val tp = typeParameterIn(refNode, tps)
                    ?.takeIf { refNode.node.elementType == E.TYPE_REFERENCE }
                    ?: return@forEachIndexed
                if (tp in out) return@forEachIndexed
                val argTy = exprTy(arg)
                out[tp] = if (element) elementOf(argTy) else argTy
            }
        val inferred = tps.map { out[it] ?: TsTy.Unknown }
        return bind(tps, inferred, env).filterValues { it != TsTy.Unknown } + out
    }

    private fun bindingTy(b: PsiElement): TsTy {
        val parent = b.parent ?: return TsTy.Unknown
        return when (parent.node.elementType) {
            E.OBJECT_PATTERN -> {
                val objectTy = patternTy(parent)
                member(objectTy, (b as TsNamedDecl).name)
            }
            // a binding in these patterns takes the type the pattern itself would take there
            E.PATTERN_PROPERTY,
            E.ARRAY_PATTERN -> patternTy(b)
            else -> TsTy.Unknown
        }
    }

    private fun cached(e: PsiElement): TsTy {
        return GUARD.run(
            TsTy.Unknown,
        ) { LiteCache.cachedNonRecursive(
            e,
            EXPR,
            TsLibraryOracle,
            TsTy.Unknown,
        ) { computeExpr(e) } }
    }

    private fun callable(ty: TsTy): TsTy.Fn? {
        return when (ty) {
            is TsTy.Fn -> ty
            is TsTy.Union -> ty.parts.firstNotNullOfOrNull { callable(it) }
            is TsTy.Inst,
            is TsTy.Obj -> signatureMember(ty, E.CALL_SIGNATURE)
            else -> null
        }
    }

    /** The bindings of [fn] at [call] of its overload [sig], with `this` bound to the receiver. */
    private fun callEnv(
        fn: TsTy.Fn,
        sig: PsiElement,
        call: TsElement,
    ): Map<PsiElement, TsTy> {
        val receiver = fn
            .self
            ?.let { s -> owner(sig)?.let { it to s } }
        return fn.env + bindCall(sig, call, fn.env) + listOfNotNull(receiver)
    }

    private fun callTy(call: TsElement): TsTy {
        val callee = call.firstChild ?: return TsTy.Unknown
        // require("x")
        call
            .child(E.ARGUMENT_LIST)
            ?.let { (it as TsElement).child(E.MODULE_SPECIFIER) as? TsModuleSpecifier }
            ?.let { spec -> return TsModules.targets(spec).firstOrNull()?.let { TsTy.Static(it) } ?: TsTy.Unknown }
        val calleeTy = exprTy(callee)
        val fn = signature(calleeTy, call) ?: return TsTy.Unknown
        return returnTy(fn, call)
    }

    private fun computeDecl(d: PsiElement): TsTy {
        if (d is TsHostDecl) return d.hostType()
        return when (d.node.elementType) {
            E.BINDING -> bindingTy(d)
            E.CLASS_DECLARATION,
            E.CLASS_EXPRESSION,
            E.ENUM_DECLARATION,
            E.NAMESPACE_DECLARATION,
            E.AMBIENT_MODULE -> TsTy.Static(d)
            E.FUNCTION_DECLARATION,
            E.METHOD,
            E.FUNCTION_EXPRESSION,
            E.ARROW_FUNCTION -> TsTy.Fn(d, emptyMap())
            E.IMPORT_SPECIFIER,
            E.IMPORT_DEFAULT,
            E.IMPORT_NAMESPACE,
            E.IMPORT_EQUALS -> {
                val imported = TsResolver
                    .follow(d)
                    .firstOrNull()
                declTy(imported)
            }
            // `module.exports = { … }`: the module required elsewhere is that object
            E.OBJECT_LITERAL -> TsTy.Obj(d, emptyMap())

            E.PARAMETER -> parameterTy(d as TsNamedDecl)
            E.PROPERTY,
            E.PROPERTY_ASSIGNMENT,
            E.SHORTHAND_PROPERTY,
            E.ENUM_MEMBER -> memberTy(d, TsTy.Unknown)
            E.REFERENCE -> d.parent?.takeIf {
                it.node.elementType == E.ASSIGNMENT_EXPRESSION
            }?.let { lastOperandTy(it) } ?: TsTy.Unknown
            E.VARIABLE -> variableTy(d as TsElement)
            else -> if (d is PsiFile) TsTy.Static(d) else TsTy.Unknown
        }
    }

    private fun computeExpr(e: PsiElement): TsTy {
        return when (e.node.elementType) {
            E.ARRAY_LITERAL -> {
                val items = operands(e)
                    .take(8)
                    .map { arrayElementTy(it) }
                val itemTy = union(items)
                global("Array", e, listOf(itemTy))
            }
            E.ARROW_FUNCTION,
            E.FUNCTION_EXPRESSION -> TsTy.Fn(e, emptyMap())
            E.AS_EXPRESSION,
            E.TYPE_ASSERTION -> types(e).firstOrNull()?.let { tyOf(it, emptyMap()) } ?: firstOperandTy(e)
            E.ASSIGNMENT_EXPRESSION -> lastOperandTy(e)
            E.AWAIT_EXPRESSION -> {
                val promise = firstOperandTy(e)
                awaited(promise)
            }
            E.BINARY_EXPRESSION -> {
                val op = e
                    .node
                    .getChildren(null)
                    .firstOrNull { it.elementType == T.OPERATOR }
                    ?.text
                when (op) {
                    "&&" -> lastOperandTy(e)
                    "??",
                    "||" -> {
                        val sides = operands(e).map { exprTy(it) }
                        union(sides)
                    }
                    else -> TsTy.Unknown
                }
            }
            E.CALL_EXPRESSION -> callTy(e as TsElement)
            E.CLASS_EXPRESSION -> TsTy.Static(e)
            E.CONDITIONAL_EXPRESSION -> {
                val branches = operands(e)
                    .drop(1)
                    .map { exprTy(it) }
                union(branches)
            }
            E.IMPORT_CALL -> {
                ((e as TsElement).child(E.MODULE_SPECIFIER) as? TsModuleSpecifier)
                    ?.let { TsModules.targets(it).firstOrNull() }
                    ?.let { global("Promise", e, listOf(TsTy.Static(it))) }
                    ?: TsTy.Unknown
            }
            E.INDEX_EXPRESSION -> {
                val parts = operands(e)
                val obj = parts.getOrNull(0)
                val index = parts.getOrNull(1)
                val key = index
                    ?.takeIf { it.node.elementType == E.LITERAL && it.firstChild.node.elementType == T.STRING }
                    ?.let { TsNamedDecl.unquote(it.text) }
                val objTy = exprTy(obj)
                key?.let { member(objTy, it) } ?: elementOf(objTy)
            }
            E.LITERAL -> literal(e.firstChild, e)
            E.NEW_EXPRESSION -> newTy(e as TsElement)
            E.OBJECT_LITERAL -> TsTy.Obj(e, emptyMap())
            E.PAREN_EXPRESSION,
            E.NON_NULL_EXPRESSION -> firstOperandTy(e)
            E.REFERENCE -> referenceTy(e as TsReferenceExpr)
            E.SUPER_EXPRESSION -> (owner(e) as? TsClass)
                ?.let { supertypes(TsTy.Inst(it)).firstOrNull() }
                ?: TsTy.Unknown
            E.TEMPLATE_EXPRESSION -> global("String", e)
            E.THIS_EXPRESSION -> thisTy(e)
            else -> TsTy.Unknown
        }
    }

    /** Declaration merging: same-named interfaces/classes of the same scope (and of the global scope). */
    private fun computeMerged(cls: TsClass): List<TsClass> {
        val name = cls.name ?: return listOf(cls)
        val container = cls.parent ?: return listOf(cls)
        val local = TsScopes
            .declarations(container)[name]
            .orEmpty()
            .filterIsInstance<TsClass>()
        val isGlobal = (container is PsiFile && !TsModules.isModule(container))
            || container.parent?.node?.elementType == E.GLOBAL_DECLARATION
        val global = if (isGlobal) TsGlobals.lookup(name, cls, Space.TYPE).filterIsInstance<TsClass>() else emptyList()
        return (listOf(cls) + local + global).distinct()
    }

    private fun constructorOf(ty: TsTy): TsTy.Fn? {
        return when (ty) {
            is TsTy.Static -> {
                (ty.decl as? TsClass)
                    ?.members
                    ?.firstOrNull { (it as? TsFunction)?.isConstructor == true }
                    ?.let { TsTy.Fn(it, emptyMap()) }
            }
            is TsTy.Inst,
            is TsTy.Obj -> signatureMember(ty, E.CONSTRUCT_SIGNATURE)
            else -> null
        }
    }

    /** `xs.map(x => x.name)`: the parameter type the callee expects for this callback. */
    private fun contextualParameterTy(p: TsNamedDecl): TsTy {
        val fn = p.parent?.parent as? TsFunction ?: return TsTy.Unknown
        val index = fn
            .parameters
            .indexOf(p)
        val expected = expectedFn(fn) ?: return TsTy.Unknown
        val param = parameterAt(expected.sig, index) ?: return TsTy.Unknown
        return param
            .typeNode
            ?.let { tyOf(it, expected.env) }
            ?: TsTy.Unknown
    }

    private fun envOf(t: TsTy): Map<PsiElement, TsTy> {
        return when (t) {
            is TsTy.Inst -> {
                ((t.decl as? TsClass)
                    ?.typeParameters
                    .orEmpty()
                    .withIndex()
                    .associate { (i, p) -> p as PsiElement to (t.args.getOrNull(i) ?: TsTy.Unknown) }
                    .filterValues { it != TsTy.Unknown }) + (t.decl to t)
            }
            is TsTy.Obj -> t.env
            is TsTy.Fn -> t.env
            else -> emptyMap()
        }
    }

    /**
     * ES5 "classes": `F.prototype.m = …` and `this.m = …` inside `F` are the members of its instances, `F.m = …` its
     * static ones. The assigned name is the declaration, as for `exports.m = …`.
     */
    private fun es5Members(
        fn: PsiElement,
        name: String,
        static: Boolean,
    ): List<PsiElement> {
        val fnName = (fn as? TsNamedDecl)?.name ?: return emptyList()
        val owner = fnName.takeIf { static } ?: "$fnName.prototype"
        val assigned = assignedMembers(fn.containingFile)[Assigned(owner, name)].orEmpty()
        if (static || assigned.isNotEmpty()) return assigned
        return thisAssignment(fn, name)
    }

    /**
     * A recursive alias or a cyclic `extends` re-enters [decl]: past a few rounds the work only grows (exponentially).
     */
    private inline fun <R> expanding(
        decl: PsiElement,
        onCycle: R,
        block: () -> R,
    ): R {
        val rounds = EXPANDING.get()
        if ((rounds[decl] ?: 0) >= MAX_SELF_EXPANSIONS) return onCycle
        rounds.merge(decl, 1, Int::plus)
        try {
            return EXPANSION_GUARD.run(onCycle, block)
        } finally {
            rounds.computeIfPresent(
                decl,
            ) { _, n -> (n - 1).takeIf { it > 0 } }
        }
    }

    private fun expectedFn(fn: PsiElement): TsTy.Fn? {
        val expected = expectedTy(fn) ?: return null
        return callable(expected)
    }

    /** The type a value is expected to have from where it is written (argument, annotated variable, typed object). */
    private fun expectedTy(value: PsiElement): TsTy? {
        val parent = value.parent ?: return null
        return when (parent.node.elementType) {
            E.ARGUMENT_LIST -> {
                val call = parent.parent as? TsElement ?: return null
                val arguments = operands(parent)
                val index = arguments.indexOf(value)
                val callee = operands(call).firstOrNull() ?: return null
                val calleeTy = exprTy(callee)
                val fn = if (call.type == E.NEW_EXPRESSION) constructorOf(calleeTy) else callable(calleeTy)
                fn ?: return null
                val sig = overload(fn.sig, arguments.size)
                val annotation = parameterAt(sig, index)?.typeNode ?: return null
                val env = callEnv(fn, sig, call)
                tyOf(annotation, env)
            }
            E.PAREN_EXPRESSION -> expectedTy(parent)
            E.PROPERTY_ASSIGNMENT -> {
                val objectTy = expectedTy(parent.parent) ?: return null
                member(objectTy, (parent as TsNamedDecl).name)
            }
            E.VARIABLE -> (parent as TsElement).typeNode?.let { tyOf(it, emptyMap()) }
            else -> null
        }
    }

    /** The type of the first operand of [e]. */
    private fun firstOperandTy(e: PsiElement): TsTy {
        val first = operands(e).firstOrNull()
        return exprTy(first)
    }

    private fun firstReturn(block: PsiElement): TsTy {
        return returnsOf(block)
            .mapNotNull { r -> r.children.firstOrNull { it is TsElement } }
            .map { exprTy(it) }
            .firstOrNull { it != TsTy.Unknown }
            ?: TsTy.Unknown
    }

    /** The type of the first type child of [node]. */
    private fun firstTypeTy(
        node: PsiElement,
        env: Map<PsiElement, TsTy>,
    ): TsTy {
        val first = types(node).firstOrNull()
        return tyOf(first, env)
    }

    /** `for (const x of xs)`: element of `xs`; `for (const k in o)`: a string. */
    private fun forOfElement(v: PsiElement): TsTy? {
        val loop = v
            .parent
            ?.parent
            ?.takeIf { v.parent.node.elementType == E.VAR_STATEMENT && it.node.elementType == E.FOR_STATEMENT }
            ?: return null
        val nodes = loop
            .node
            .getChildren(null)
        val of = nodes.indexOfFirst { it.elementType == T.SOFT_KEYWORD && it.text == "of" }
        if (of >= 0) {
            val iterable = nodes
                .drop(of + 1)
                .firstOrNull { it.psi is TsElement }
                ?.psi
            val iterableTy = exprTy(iterable)
            return elementOf(iterableTy)
        }
        if (nodes.any { it.elementType == T.kw("in") }) return global("String", v)
        return null
    }

    /** The function type inside `((x: T) => U) | undefined`. */
    private fun functionTypeIn(t: PsiElement): PsiElement? {
        return when (t.node.elementType) {
            E.FUNCTION_TYPE -> t
            E.PAREN_TYPE,
            E.UNION_TYPE -> types(t).firstNotNullOfOrNull { functionTypeIn(it) }
            else -> null
        }
    }

    private fun global(
        name: String,
        place: PsiElement,
        args: List<TsTy> = emptyList(),
    ): TsTy {
        return TsGlobals
            .type(name, place)
            ?.let { TsTy.Inst(it, args) }
            ?: TsTy.Unknown
    }

    private fun importType(
        node: TsElement,
        env: Map<PsiElement, TsTy>,
    ): TsTy {
        val modules = (node.child(E.MODULE_SPECIFIER) as? TsModuleSpecifier)
            ?.let { TsModules.targets(it) }
            .orEmpty()
        val names = node
            .node
            .getChildren(null)
            .dropWhile { it.elementType != T.RPAR }
            .filter { it.elementType == T.IDENTIFIER }
            .map { it.text }
        var targets: List<PsiElement> = modules
        for (n in names) targets = targets.flatMap { TsModules.exports(it, n) }
        val args = node
            .child(E.TYPE_ARGUMENT_LIST)
            ?.let { types(it) }
            .orEmpty()
            .map { tyOf(it, env) }
        return targets
            .firstOrNull()
            ?.let { typeOfDecl(it, args, env) }
            ?: TsTy.Unknown
    }

    private fun indexedAccess(
        node: PsiElement,
        env: Map<PsiElement, TsTy>,
    ): TsTy {
        val parts = types(node)
        val objNode = parts.getOrNull(0) ?: return TsTy.Unknown
        val indexNode = parts.getOrNull(1) ?: return TsTy.Unknown
        val obj = tyOf(objNode, env)
        val key = indexNode
            .takeIf { it.node.elementType == E.LITERAL_TYPE && it.firstChild?.node?.elementType == T.STRING }
            ?.text
            ?.let { TsNamedDecl.unquote(it) }
        return key?.let { member(obj, it) } ?: elementOf(obj)
    }

    private fun instanceMembers(
        ty: TsTy.Inst,
        name: String,
    ): List<TsMember> {
        val cls = ty.decl as? TsClass ?: return es5Members(ty.decl, name, static = false).map { TsMember(it, ty) }
        val own = merged(cls)
            .flatMap { d -> ownMembers(d, name, static = false).map { TsMember(it, TsTy.Inst(d, ty.args)) } }
        if (own.isNotEmpty()) return own
        return expanding(
            cls,
            emptyList(),
        ) { supertypes(ty).flatMap { members(it, name) } }
    }

    /** The type of the last operand of [e]. */
    private fun lastOperandTy(e: PsiElement): TsTy {
        val last = operands(e).lastOrNull()
        return exprTy(last)
    }

    private fun literal(
        token: PsiElement?,
        place: PsiElement,
    ): TsTy {
        return when (token?.node?.elementType) {
            T.STRING,
            T.TEMPLATE_FULL -> global("String", place)
            T.NUMBER -> global("Number", place)
            T.REGEX -> global("RegExp", place)
            T.kw("true"),
            T.kw("false") -> global("Boolean", place)
            else -> TsTy.Unknown
        }
    }

    /** `{ [K in keyof T]: … }` (Partial, Readonly, Required…): members of `T`. */
    private fun mapped(
        node: TsElement,
        env: Map<PsiElement, TsTy>,
    ): TsTy {
        val constraint = node
            .child(E.TYPE_PARAMETER)
            ?.let { types(it).firstOrNull() }
            ?: return TsTy.Unknown
        if (constraint.node.elementType != E.TYPE_OPERATOR || constraint.firstChild?.text != "keyof") {
            return TsTy.Unknown
        }
        return firstTypeTy(constraint, env)
    }

    private fun member(
        t: TsTy,
        name: String?,
    ): TsTy {
        return name
            ?.let { members(t, it).firstOrNull() }
            ?.let { memberTy(it.element, it.receiver) }
            ?: TsTy.Unknown
    }

    // a project file can merge into a library class (`declare global`): edits invalidate library classes too
    private fun merged(cls: TsClass): List<TsClass> {
        return CachedValuesManager.getCachedValue(
            cls,
            MERGED,
        ) {
            val merged = computeMerged(cls)
            val environments = TsEnvironments
                .getInstance(cls.project)
                .modificationTracker
            CachedValueProvider.Result.create(
                merged,
                PsiModificationTracker.MODIFICATION_COUNT,
                environments,
            )
        }
    }

    /** Properties and methods of a class or interface body, by name (lib interfaces have hundreds of them). */
    private fun namedMembers(d: TsClass): Map<String, List<TsNamedDecl>> {
        return LiteCache.cached(
            d,
            MEMBERS,
            TsLibraryOracle,
        ) {
            d
                .members
                .filter { it.node.elementType in TsNamedDecl.MEMBERS }
                .filterIsInstance<TsNamedDecl>()
                .filter { it.name != null }
                .groupBy { it.name.orEmpty() }
        }
    }

    private fun namespacesNamed(d: PsiElement): List<PsiElement> {
        val name = (d as? TsNamedDecl)?.name ?: return emptyList()
        return d
            .parent
            ?.let { TsScopes.declarations(it)[name] }
            .orEmpty()
            .filter { it.node.elementType == E.NAMESPACE_DECLARATION }
    }

    private fun newTy(n: TsElement): TsTy {
        val callee = operands(n)
            .firstOrNull { it.node.elementType != E.TYPE_ARGUMENT_LIST && it.node.elementType != E.ARGUMENT_LIST }
            ?: return TsTy.Unknown
        val args = n
            .child(E.TYPE_ARGUMENT_LIST)
            ?.let { types(it) }
            .orEmpty()
            .map { tyOf(it, emptyMap()) }
        // `new Date()`: the lib declares `interface Date` next to `declare var Date: DateConstructor`
        if (callee is TsReferenceExpr && callee.qualifier == null) {
            TsResolver
                .resolveName(
                    callee.referencedName ?: "",
                    callee,
                    Space.TYPE,
                )
                .firstOrNull { it is TsClass }
                ?.let { return TsTy.Inst(it, args) }
        }
        return when (val ct = exprTy(callee)) {
            is TsTy.Static -> (ct.decl as? TsClass)?.let { TsTy.Inst(it, args) } ?: TsTy.Unknown
            is TsTy.Inst,
            is TsTy.Obj -> signatureMember(ct, E.CONSTRUCT_SIGNATURE)?.let { returnTy(it, n) } ?: TsTy.Unknown

            // ES5: `new F()` where `F` is a plain function
            is TsTy.Fn -> ct.sig.takeIf {
                it.node.elementType in ES5_CONSTRUCTORS
            }?.let { TsTy.Inst(it, args) } ?: TsTy.Unknown
            else -> TsTy.Unknown
        }
    }

    private fun objectMembers(
        ty: TsTy.Obj,
        name: String,
    ): List<TsMember> {
        val out = mutableListOf<TsMember>()
        for (m in ty.node.children) {
            when (m.node.elementType) {
                E.PROPERTY,
                E.METHOD,
                E.PROPERTY_ASSIGNMENT,
                E.SHORTHAND_PROPERTY -> if ((m as TsNamedDecl).name == name) out += TsMember(m, ty)
                E.SPREAD -> {
                    val spreadTy = firstOperandTy(m)
                    out += members(spreadTy, name)
                }
            }
        }
        return out
    }

    private fun operands(e: PsiElement): List<PsiElement> {
        return e
            .children
            .filter { it is TsElement }
    }

    private fun overload(
        sig: PsiElement,
        argc: Int,
    ): PsiElement {
        val name = (sig as? TsFunction)?.name ?: return sig
        val siblings = sig
            .parent
            ?.children
            ?.filter { it.node.elementType == sig.node.elementType && (it as TsNamedDecl).name == name }
            .orEmpty()
        if (siblings.size < 2) return sig
        return siblings.firstOrNull { s ->
            val ps = (s as TsFunction).parameters
            val required = ps.count { p -> !p.hasToken(T.QUEST) && !p.hasToken(T.EQ) && !p.hasToken(T.ELLIPSIS) }
            argc >= required && (argc <= ps.size || ps.any { it.hasToken(T.ELLIPSIS) })
        } ?: sig
    }

    private fun owner(e: PsiElement): PsiElement? {
        return PsiTreeUtil.findFirstParent(e, true) { it is TsClass }
    }

    private fun ownMembers(
        d: TsClass,
        name: String,
        static: Boolean,
    ): List<PsiElement> {
        val named = namedMembers(d)
        val declared = named[name]
            .orEmpty()
            .filter { it.isStatic == static }
        if (declared.isNotEmpty() || static || d.isInterface) return declared
        val ctor = named["constructor"]
            .orEmpty()
            .firstNotNullOfOrNull { m -> (m as? TsFunction)?.takeIf { it.isConstructor } }
            ?: return emptyList()
        // constructor(private readonly x: T): parameter properties
        ctor
            .parameters
            .firstOrNull { p -> p.name == name && PARAMETER_PROPERTY.any { p.hasModifier(it) } }
            ?.let { return listOf(it) }
        // JavaScript: `this.x = …` in the constructor
        return thisAssignment(ctor.body, name)
    }

    /** The parameter that takes argument [index] of [sig]: past the end, a rest parameter. */
    private fun parameterAt(
        sig: PsiElement,
        index: Int,
    ): TsNamedDecl? {
        val parameters = (sig as? TsElement)
            ?.parameters
            .orEmpty()
        return parameters.getOrNull(index) ?: parameters.lastOrNull()?.takeIf { it.hasToken(T.ELLIPSIS) }
    }

    private fun parameterTy(p: TsNamedDecl): TsTy {
        return p
            .typeNode
            ?.let { tyOf(it, emptyMap()) }
            ?: p.initializer?.let { exprTy(it) }
            ?: contextualParameterTy(p)
    }

    /** The expression whose type [e] needs first: `a` for `a.b`, `a()`, `a[0]`, `a!` and `(a)`. */
    private fun receiver(e: PsiElement): PsiElement? {
        return when (e.node.elementType) {
            E.CALL_EXPRESSION,
            E.INDEX_EXPRESSION,
            E.NON_NULL_EXPRESSION,
            E.PAREN_EXPRESSION -> operands(e).firstOrNull()
            E.REFERENCE -> (e as TsReferenceExpr).qualifier
            else -> null
        }
    }

    /**
     * The value [r] names: unqualified, the union of what it resolves to (`function f` + `namespace f` merge their
     * members).
     */
    private fun referenceTy(r: TsReferenceExpr): TsTy {
        val q = r.qualifier
        if (q == null) {
            val merged = TsResolver
                .resolve(r)
                .map { declTy(it) }
            return union(merged)
        }
        val qualifierTy = exprTy(q)
        return member(qualifierTy, r.referencedName ?: "")
    }

    /** `return` statements below [e], in order, without those of nested functions. */
    private fun returnsOf(e: PsiElement): Sequence<PsiElement> {
        return e
            .children
            .asSequence()
            .flatMap { c ->
                when (c.node.elementType) {
                    E.RETURN_STATEMENT -> sequenceOf(c)
                    in E.FUNCTIONS -> emptySequence()
                    else -> returnsOf(c)
                }
            }
    }

    private fun returnTy(
        fn: TsTy.Fn,
        call: PsiElement?,
    ): TsTy {
        val sig = fn.sig
        val annotation = when (sig.node.elementType) {
            E.FUNCTION_TYPE,
            E.CONSTRUCTOR_TYPE -> types(sig).lastOrNull()
            else -> (sig as? TsElement)?.typeNode
        }
        if (annotation != null) return tyOf(annotation, fn.env)
        val f = sig as? TsFunction ?: return TsTy.Unknown
        val body = f.body ?: return TsTy.Unknown
        val inferred = if (body.node.elementType == E.BLOCK) firstReturn(body) else exprTy(body)
        if (!f.hasModifier("async")) return inferred
        return global("Promise", sig, listOf(inferred))
    }

    /** What calling [ty] at [call] runs: overload picked by argument count, type arguments bound. */
    private fun signature(
        ty: TsTy,
        call: TsElement,
    ): TsTy.Fn? {
        val fn = callable(ty) ?: return null
        val argc = call
            .child(E.ARGUMENT_LIST)
            ?.let { operands(it).size }
            ?: 0
        val sig = overload(fn.sig, argc)
        val env = callEnv(fn, sig, call)
        return TsTy.Fn(sig, env, fn.self)
    }

    private fun signatureMember(
        ty: TsTy,
        kind: IElementType,
    ): TsTy.Fn? {
        val body = when (ty) {
            is TsTy.Inst -> (ty.decl as? TsClass)?.body
            is TsTy.Obj -> ty.node
            else -> null
        } ?: return null
        return body
            .children
            .firstOrNull { it.node.elementType == kind }
            ?.let {
                val env = envOf(ty)
                TsTy.Fn(it, env)
            }
    }

    private fun staticMembers(
        ty: TsTy.Static,
        name: String,
    ): List<TsMember> {
        val d = ty.decl
        return when {
            d is TsClass -> {
                val own = ownMembers(d, name, static = true).map { TsMember(it, ty) }
                val inherited = expanding(
                    d,
                    emptyList(),
                ) { supertypes(TsTy.Inst(d)).filterIsInstance<TsTy.Inst>().flatMap { staticMembers(
                    TsTy.Static(it.decl),
                    name,
                ) } }
                val namespaced = namespacesNamed(d)
                    .flatMap { ns -> TsModules.exports(ns, name).map { TsMember(it, TsTy.Static(ns)) } }
                own + inherited + namespaced
            }
            d.node.elementType == E.ENUM_DECLARATION -> {
                d
                    .children
                    .filter { it.node.elementType == E.ENUM_MEMBER && (it as TsNamedDecl).name == name }
                    .map { TsMember(it, ty) }
            }
            d.node.elementType == E.NAMESPACE_DECLARATION -> {
                (listOf(d) + namespacesNamed(d))
                    .distinct()
                    .flatMap { ns -> TsModules.exports(ns, name).map { TsMember(it, TsTy.Static(ns)) } }
            }
            else -> TsModules.exports(d, name).map { TsMember(it, ty) }
        }
    }

    /** The first `this.[name] = …` below [root]: its target is the declaration of the member. */
    private fun thisAssignment(
        root: PsiElement?,
        name: String,
    ): List<TsReferenceExpr> {
        return PsiTreeUtil
            .findChildrenOfType(root, TsReferenceExpr::class.java)
            .filter { r ->
                r.referencedName == name
                    && r.qualifier?.node?.elementType == E.THIS_EXPRESSION
                    && r.parent?.node?.elementType == E.ASSIGNMENT_EXPRESSION
                    && r.parent.firstChild == r
            }
            .take(1)
    }

    private fun thisTy(e: PsiElement): TsTy {
        var p = e.parent
        while (p != null && p !is PsiFile) {
            val t = p.node.elementType
            if (t == E.METHOD || t == E.PROPERTY || t == E.STATIC_BLOCK) {
                val holder = p.parent
                if (holder?.node?.elementType == E.OBJECT_LITERAL) return TsTy.Obj(holder, emptyMap())
                val cls = holder?.parent as? TsClass ?: return TsTy.Unknown
                if (t == E.STATIC_BLOCK || (p as? TsNamedDecl)?.isStatic == true) return TsTy.Static(cls)
                return TsTy.Inst(cls)
            }
            if (t == E.FUNCTION_DECLARATION || t == E.FUNCTION_EXPRESSION) return TsTy.Unknown
            p = p.parent
        }
        return TsTy.Unknown
    }

    private fun typeOfDecl(
        target: PsiElement,
        args: List<TsTy>,
        env: Map<PsiElement, TsTy>,
    ): TsTy {
        return when (target.node.elementType) {
            E.CLASS_DECLARATION,
            E.CLASS_EXPRESSION,
            E.INTERFACE_DECLARATION,
            E.ENUM_DECLARATION -> TsTy.Inst(target, args)
            E.ENUM_MEMBER -> TsTy.Inst(target.parent)
            E.NAMESPACE_DECLARATION,
            E.AMBIENT_MODULE -> TsTy.Static(target)
            E.TYPE_ALIAS -> {
                expanding(
                    target,
                    TsTy.Unknown,
                ) {
                    val alias = target as TsElement
                    val aliased = types(alias).lastOrNull()
                    val bound = env + bind(alias.typeParameters, args, env)
                    tyOf(aliased, bound)
                }
            }
            E.TYPE_PARAMETER -> {
                env[target]
                    ?: expanding(
                        target,
                        TsTy.Unknown,
                    ) {
                        (target as TsElement)
                            .let { tp -> types(tp).firstOrNull()?.takeIf { tp.hasToken(T.kw("extends")) } }
                            ?.let { tyOf(it, env) }
                            ?: TsTy.Unknown
                    }
            }
            else -> if (target is PsiFile) TsTy.Static(target) else TsTy.Unknown
        }
    }

    /** One of [tps] named directly by [t] (or by a member of the union [t]). */
    private fun typeParameterIn(
        t: PsiElement,
        tps: List<TsNamedDecl>,
    ): PsiElement? {
        return when (t.node.elementType) {
            E.TYPE_REFERENCE -> {
                ((t as TsElement).child(E.REFERENCE) as? TsReferenceExpr)
                    ?.takeIf { it.qualifier == null }
                    ?.let { r -> tps.firstOrNull { it.name == r.referencedName } }
            }
            E.UNION_TYPE,
            E.PAREN_TYPE -> types(t).firstNotNullOfOrNull { typeParameterIn(it, tps) }
            else -> null
        }
    }

    private fun typeReference(
        node: TsElement,
        env: Map<PsiElement, TsTy>,
    ): TsTy {
        val ref = node.child(E.REFERENCE) as? TsReferenceExpr ?: return TsTy.Unknown
        val args = node
            .child(E.TYPE_ARGUMENT_LIST)
            ?.let { types(it) }
            .orEmpty()
            .map { tyOf(it, env) }
        if (ref.qualifier == null)
            PRIMITIVES[ref.referencedName]?.let { return global(it, node) }
        val target = TsResolver
            .resolve(ref)
            .firstOrNull()
            ?: return TsTy.Unknown
        return typeOfDecl(target, args, env)
    }

    private fun types(node: PsiElement): List<PsiElement> {
        return node
            .children
            .filter { it.node.elementType in E.TYPES }
    }

    private fun variableTy(v: TsElement): TsTy {
        return v
            .typeNode
            ?.let { tyOf(it, emptyMap()) }
            ?: forOfElement(v)
            ?: v.initializer?.let { exprTy(it) }
            ?: TsTy.Unknown
    }

    /** The target of an assignment: `a.b` of `a.b = …`. */
    private data class Assigned(
        val qualifier: String?,
        val name: String?,
    )
}

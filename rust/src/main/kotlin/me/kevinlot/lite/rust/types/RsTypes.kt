package me.kevinlot.lite.rust.types

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.cargo.CargoProjects
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RS_EXPRS
import me.kevinlot.lite.rust.psi.RS_PATS
import me.kevinlot.lite.rust.psi.RS_STMTS
import me.kevinlot.lite.rust.psi.RS_TYPES
import me.kevinlot.lite.rust.psi.RsFieldLookup
import me.kevinlot.lite.rust.psi.RsMethodCall
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPatBinding
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.ancestor
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.children
import me.kevinlot.lite.rust.psi.descendant
import me.kevinlot.lite.rust.psi.descendants
import me.kevinlot.lite.rust.psi.elementType
import me.kevinlot.lite.rust.psi.isAny
import me.kevinlot.lite.rust.psi.selfParameter
import me.kevinlot.lite.rust.psi.traitPath
import me.kevinlot.lite.rust.resolve.ModuleTree
import me.kevinlot.lite.rust.resolve.NameResolver
import me.kevinlot.lite.rust.resolve.Ns
import me.kevinlot.lite.rust.resolve.RsImplIndex
import me.kevinlot.lite.rust.resolve.RsItemNameIndex

/** A deliberately small type model: enough to find fields and methods of an expression. */
sealed class Ty {
    /** The number of types in this one, itself included: to match two types reads them all. */
    open val size: Long = 1

    /** struct / enum / union with generic arguments */
    data class Adt(
        val item: RsNamedElement,
        val args: List<Ty>,
    ) : Ty() {
        override val size = 1 + args.sumOf { it.size }
    }

    /** `dyn` / `impl` of traits (`TRAIT_ITEM`). */
    data class Dyn(
        val traits: List<PsiElement>,
    ) : Ty()

    /** A type parameter (`TYPE_PARAMETER`). */
    data class Param(
        val param: PsiElement,
    ) : Ty()

    data class Prim(
        val name: String,
    ) : Ty()

    data class Ref(
        val inner: Ty,
    ) : Ty() {
        override val size = 1 + inner.size
    }

    data class Slice(
        val elem: Ty,
    ) : Ty() {
        override val size = 1 + elem.size
    }

    data class Tuple(
        val items: List<Ty>,
    ) : Ty() {
        override val size = 1 + items.sumOf { it.size }
    }

    data object Unknown : Ty()
}

/** Type parameter substitution plus the meaning of `Self`. */
data class Subst(
    val map: Map<PsiElement, Ty> = emptyMap(),
    val self: Ty? = null,
) {
    operator fun get(p: PsiElement): Ty? {
        return map[p]
    }

    operator fun plus(o: Subst): Subst {
        return Subst(map + o.map, o.self ?: self)
    }
}

object RsTypes {
    private const val MAX_DEREF = 6
    private const val MAX_SIZE = 10_000

    private val PRIMITIVES = setOf(
        "i8",
        "i16",
        "i32",
        "i64",
        "i128",
        "isize",
        "u8",
        "u16",
        "u32",
        "u64",
        "u128",
        "usize",
        "f32",
        "f64",
        "bool",
        "char",
        "str",
    )

    private val ALIAS_GUARD = RecursionGuard(maxRuns = 1_000)

    private val TYPE_KEY = Key.create<CachedValue<Ty>>("lite.rs.exprType")

    /** `<ty as Trait>::Name` looked up in the matching impl block. */
    fun assocType(
        ty: Ty.Adt,
        traitName: String?,
        name: String,
    ): Ty? {
        for (impl in NameResolver.implsOf(ty.item)) {
            if (traitName != null && impl.traitPath?.identifier?.text != traitName) continue
            val alias = impl
                .child(E.MEMBERS)
                ?.children
                .orEmpty()
                .firstOrNull { it.isA(E.TYPE_ALIAS) && (it as RsNamedElement).name == name }
                ?: continue
            val subst = unifyImpl(impl, ty)
            val t = ALIAS_GUARD.run(Ty.Unknown) { typeOfChild(alias, subst) }
            if (t != Ty.Unknown) return t
        }
        return null
    }

    fun bindingType(binding: RsPatBinding): Ty {
        val decl = binding
            .parent
            ?.takeIf { it.isA(E.PAT_IDENT) }
            ?.parent
        if (decl == null) return destructured(binding)
        return when (decl.elementType) {
            E.FOR_EXPR -> {
                val iterable = inferTypeOfChild(decl)
                iterItem(iterable)
            }
            E.LET_DECL -> decl.child(RS_TYPES)?.let { typeOf(it) } ?: inferTypeOfChild(decl)
            E.VALUE_PARAMETER -> typeOfChild(decl)
            else -> destructured(binding)
        }
    }

    /** The traits a type parameter is bound by: `T: Trait` and `where T: Trait`. */
    fun boundTraits(param: PsiElement): List<PsiElement> {
        val bounds = polybounds(param).toMutableList()
        val owner = param.parent?.parent
        owner
            ?.children(E.WHERE_CLAUSE)
            .orEmpty()
            .flatMap { it.children(E.WHERE_PRED) }
            .filter { pred ->
                val path = pred
                    .child(RS_TYPES)
                    ?.takeIf { it.isA(E.PATH_TYPE) }
                    ?.child(E.PATH)
                path?.text == (param as RsNamedElement).name
            }
            .forEach { bounds += polybounds(it) }
        return traitsOf(bounds)
    }

    fun derefChain(ty: Ty): List<Ty> {
        val out = mutableListOf<Ty>()
        var cur: Ty? = ty
        while (cur != null && cur != Ty.Unknown && out.size < MAX_DEREF && cur !in out) {
            out += cur
            cur = deref(cur)
        }
        return out
    }

    /** The type of an expression (one of [RS_EXPRS]). */
    fun inferType(expr: PsiElement?): Ty {
        expr ?: return Ty.Unknown
        return ModuleTree.cachedNonRecursive(
            expr,
            TYPE_KEY,
            Ty.Unknown,
        ) { infer(expr) }
    }

    fun methodCandidates(
        receiver: Ty,
        name: String,
        place: PsiElement,
    ): List<MethodHit> {
        for (ty in derefChain(receiver)) {
            val hits = methodsOn(ty, name, place)
            if (hits.isNotEmpty()) return hits
        }
        return emptyList()
    }

    fun resolveField(lookup: RsFieldLookup): List<PsiElement> {
        val dot = lookup
            .parent
            ?.takeIf { it.isA(E.DOT_EXPR) }
            ?: return emptyList()
        val name = lookup.nameElement?.text ?: return emptyList()
        val receiver = inferTypeOfChild(dot)
        return derefChain(receiver)
            .filterIsInstance<Ty.Adt>()
            .firstNotNullOfOrNull { ty ->
                NameResolver
                    .fieldsOf(ty.item)
                    .filter { NameResolver.fieldName(it) == name }
                    .takeIf { it.isNotEmpty() }
            }
            .orEmpty()
    }

    fun resolveMethod(call: RsMethodCall): List<PsiElement> {
        val dot = call
            .parent
            ?.takeIf { it.isA(E.DOT_EXPR) }
            ?: return emptyList()
        val name = call.nameElement?.text ?: return emptyList()
        val receiver = inferTypeOfChild(dot)
        methodCandidates(receiver, name, call)
            .takeIf { it.isNotEmpty() }
            ?.let { return it.map { m -> m.fn } }
        // Unknown receiver: fall back on every method with that name (Ctrl+Click shows a chooser).
        if (receiver == Ty.Unknown || receiver is Ty.Param) {
            return RsItemNameIndex
                .find(call, name)
                .filter { it.isA(E.FUNCTION) && it.selfParameter != null }
                .take(20)
        }
        return emptyList()
    }

    /** `trait A: B` */
    fun superTraits(trait: PsiElement): List<PsiElement> {
        val bounds = polybounds(trait)
        return traitsOf(bounds)
    }

    /**
     * The type that [ref] (one of [RS_TYPES]) writes. `P<T, T>` through some aliases doubles at each one: a type that
     * is too large is unknown.
     */
    fun typeOf(
        ref: PsiElement?,
        subst: Subst = Subst(),
    ): Ty {
        ref ?: return Ty.Unknown
        val ty = when (ref.elementType) {
            E.ARRAY_TYPE -> {
                val elem = typeOfChild(ref, subst)
                Ty.Slice(elem)
            }
            E.PAREN_TYPE -> typeOfChild(ref, subst)
            E.PATH_TYPE -> (ref.child(E.PATH) as RsPath?)?.let { pathType(it, subst) } ?: Ty.Unknown
            E.REF_LIKE_TYPE -> {
                val inner = typeOfChild(ref, subst)
                Ty.Ref(inner)
            }
            E.TRAIT_TYPE -> {
                val bounds = ref.children(E.POLYBOUND)
                val traits = traitsOf(bounds)
                Ty.Dyn(traits)
            }
            E.TUPLE_TYPE -> {
                val items = ref
                    .children(RS_TYPES)
                    .map { typeOf(it, subst) }
                Ty.Tuple(items)
            }
            E.UNIT_TYPE -> Ty.Tuple(emptyList())
            else -> Ty.Unknown
        }
        return ty.takeIf { it.size <= MAX_SIZE } ?: Ty.Unknown
    }

    /** Items a type reference names (struct, enum, trait, alias, type parameter). */
    fun typeTargets(ref: PsiElement?): List<PsiElement> {
        if (ref == null) return emptyList()
        return when (ref.elementType) {
            E.PATH_TYPE -> (ref.child(E.PATH) as RsPath?)?.let { NameResolver.resolvePath(it) }.orEmpty()
            E.REF_LIKE_TYPE,
            E.PAREN_TYPE -> typeTargetsOfChild(ref)
            else -> emptyList()
        }
    }

    /** Items the type child (one of [RS_TYPES]) of [owner] names. */
    fun typeTargetsOfChild(owner: PsiElement?): List<PsiElement> {
        val ref = owner?.child(RS_TYPES)
        return typeTargets(ref)
    }

    /** Matches `impl<T> Foo<T>` against `Foo<i32>`: T -> i32, Self -> Foo<i32>. */
    fun unifyImpl(
        impl: PsiElement,
        actual: Ty,
    ): Subst {
        val map = HashMap<PsiElement, Ty>()
        val pattern = typeOfChild(impl)
        unify(pattern, actual, map)
        return Subst(map, actual)
    }

    private fun adtSubst(ty: Ty.Adt): Subst {
        val params = ty
            .item
            .takeIf { it.isA(E.STRUCT_ITEM) || it.isA(E.ENUM_ITEM) }
            ?.child(E.TYPE_PARAMETER_LIST)
            ?.children(E.TYPE_PARAMETER)
            .orEmpty()
        val map = params
            .zip(ty.args)
            .toMap()
        return Subst(map, ty)
    }

    /** The value of the block of [expr]: its last statement, when it is an expression without `;`. */
    private fun blockType(expr: PsiElement): Ty {
        return expr
            .child(E.BLOCK)
            ?.children
            ?.lastOrNull { it.isAny(RS_STMTS) }
            ?.takeIf { it.isA(E.EXPR_STMT) && it.lastChild?.text != ";" }
            ?.let { inferTypeOfChild(it) }
            ?: Ty.Unknown
    }

    private fun callType(call: PsiElement): Ty {
        val callee = call.child(RS_EXPRS)?.takeIf { it.isA(E.PATH_EXPR) }?.child(E.PATH) as RsPath? ?: return Ty.Unknown
        val target = NameResolver
            .resolvePath(callee)
            .firstOrNull()
            ?: return Ty.Unknown
        return when (target.elementType) {
            E.ENUM_VARIANT -> variantOrItemType(target, callee)
            E.FUNCTION -> {
                val owner = callee
                    .qualifier
                    ?.let { q -> NameResolver.resolvePath(q).firstOrNull() }
                val self = owner
                    ?.takeIf { it.isA(E.STRUCT_ITEM) || it.isA(E.ENUM_ITEM) }
                    ?.let {
                        val args = typeArguments(callee.qualifier)
                        Ty.Adt(it as RsNamedElement, args)
                    }
                val implSubst = target
                    .parent
                    ?.parent
                    ?.takeIf { it.isA(E.IMPL_ITEM) }
                    ?.let { impl -> self?.let { unifyImpl(impl, it) } ?: Subst(self = typeOfChild(impl)) }
                val subst = implSubst ?: Subst(self = self)
                returnType(target, subst)
            }
            E.STRUCT_ITEM -> Ty.Adt(target as RsNamedElement, emptyList())
            else -> Ty.Unknown
        }
    }

    private fun deref(ty: Ty): Ty? {
        return when (ty) {
            is Ty.Ref -> ty.inner
            is Ty.Adt -> assocType(ty, "Deref", "Target")
            else -> null
        }
    }

    /** `#[derive(Clone, Debug)]`: the impls are macro-generated, so look at the trait itself. */
    private fun derivedTraitMethods(
        ty: Ty.Adt,
        name: String,
    ): List<MethodHit> {
        val derived = ty
            .item
            .children(E.OUTER_ATTR)
            .mapNotNull { it.descendant(E.META_ITEM) }
            .filter { it.firstChild?.text == "derive" }
            .flatMap { it.descendants(E.PATH).filterIsInstance<RsPath>() }
        return derived
            .flatMap { NameResolver.resolvePath(it) }
            .filter { it.isA(E.TRAIT_ITEM) }
            .flatMap { traitFns(it, name, Subst(self = ty)) }
    }

    /** `let (a, b) = …`, `if let Some(x) = …` and `for x in …` with simple patterns. */
    private fun destructured(binding: RsPatBinding): Ty {
        val ident = binding
            .parent
            ?.takeIf { it.isA(E.PAT_IDENT) }
            ?: return Ty.Unknown
        val container = ident.parent
        if (!container.isA(E.PAT_TUPLE_STRUCT)) return Ty.Unknown
        val scrutinee = scrutineeType(container) ?: return Ty.Unknown
        val variant = (container.child(E.PATH) as RsPath?)?.identifier?.text
        val adt = derefChain(scrutinee)
            .filterIsInstance<Ty.Adt>()
            .firstOrNull()
            ?: return Ty.Unknown
        val idx = container
            .children(RS_PATS)
            .indexOf(ident)
        val v = adt
            .item
            .takeIf { it.isA(E.ENUM_ITEM) }
            ?.child(E.ENUM_BODY)
            ?.children(E.ENUM_VARIANT)
            ?.firstOrNull { (it as RsNamedElement).name == variant }
        val field = v
            ?.child(E.TUPLE_FIELDS)
            ?.children(E.TUPLE_FIELD_DECL)
            ?.getOrNull(idx)
            ?: return Ty.Unknown
        val subst = adtSubst(adt)
        return typeOfChild(field, subst)
    }

    private fun dotType(dot: PsiElement): Ty {
        val receiver = inferTypeOfChild(dot)
        (dot.child(E.METHOD_CALL) as RsMethodCall?)?.let { call ->
            val name = call.nameElement?.text ?: return Ty.Unknown
            val hit = methodCandidates(receiver, name, dot).firstOrNull() ?: return Ty.Unknown
            return returnType(hit.fn, hit.subst)
        }
        (dot.child(E.FIELD_LOOKUP) as RsFieldLookup?)?.let { lookup ->
            val name = lookup.nameElement?.text ?: return Ty.Unknown
            for (t in derefChain(receiver)) {
                when (t) {
                    is Ty.Adt -> {
                        NameResolver
                            .fieldsOf(t.item)
                            .firstOrNull { NameResolver.fieldName(it) == name }
                            ?.let { f ->
                                val subst = adtSubst(t)
                                return typeOfChild(f, subst)
                            }
                    }
                    is Ty.Tuple ->
                        name.toIntOrNull()?.let { return t.items.getOrNull(it) ?: Ty.Unknown }
                    else -> {}
                }
            }
        }
        return Ty.Unknown
    }

    private fun functionsNamed(
        owner: PsiElement,
        name: String,
    ): List<PsiElement> {
        return owner
            .child(E.MEMBERS)
            ?.children
            .orEmpty()
            .filter { it.isA(E.FUNCTION) && (it as RsNamedElement).name == name }
    }

    private fun implFns(
        impl: PsiElement,
        name: String,
        subst: Subst,
    ): List<MethodHit> {
        return functionsNamed(impl, name).map { MethodHit(it, subst) }
    }

    private fun implItemsFor(
        ty: Ty.Adt,
        name: String,
    ): List<MethodHit> {
        return NameResolver
            .implsOf(ty.item)
            .flatMap { impl ->
                val subst = unifyImpl(impl, ty)
                implFns(impl, name, subst).ifEmpty { traitOf(impl)?.let { traitFns(it, name, subst) }.orEmpty() }
            }
    }

    private fun indexType(ty: Ty): Ty {
        for (t in derefChain(ty)) {
            when (t) {
                is Ty.Slice -> return t.elem
                is Ty.Adt -> {
                    when (t.item.name) {
                        "HashMap",
                        "BTreeMap" -> return t.args.getOrNull(1) ?: Ty.Unknown
                        "Vec",
                        "VecDeque" -> return t.args.firstOrNull() ?: Ty.Unknown
                    }
                }
                else -> {}
            }
        }
        return Ty.Unknown
    }

    private fun infer(expr: PsiElement): Ty {
        return when (expr.elementType) {
            E.ARRAY_EXPR -> {
                val elem = inferTypeOfChild(expr)
                Ty.Slice(elem)
            }
            E.BLOCK_EXPR,
            E.IF_EXPR -> blockType(expr)
            E.CALL_EXPR -> callType(expr)
            E.CAST_EXPR -> typeOfChild(expr)
            E.DOT_EXPR -> dotType(expr)
            E.INDEX_EXPR -> {
                val indexed = inferTypeOfChild(expr)
                indexType(indexed)
            }
            E.LIT_EXPR -> literalType(expr)
            E.MACRO_EXPR -> macroType(expr)
            E.MATCH_EXPR -> {
                val firstArm = expr
                    .child(E.MATCH_BODY)
                    ?.child(E.MATCH_ARM)
                inferTypeOfChild(firstArm)
            }
            E.PAREN_EXPR -> inferTypeOfChild(expr)
            E.PATH_EXPR -> (expr.child(E.PATH) as RsPath?)?.let { valueType(it) } ?: Ty.Unknown
            E.STRUCT_LITERAL -> {
                (expr.child(E.PATH) as RsPath?)?.let { path ->
                    NameResolver
                        .resolvePath(path)
                        .firstOrNull()
                        ?.let { variantOrItemType(it, path) }
                } ?: Ty.Unknown
            }
            E.TRY_EXPR -> {
                val tried = inferTypeOfChild(expr)
                unwrapTry(tried)
            }
            E.TUPLE_EXPR -> {
                val items = expr
                    .children(RS_EXPRS)
                    .map { inferType(it) }
                Ty.Tuple(items)
            }
            E.UNARY_EXPR -> {
                val operand = inferTypeOfChild(expr)
                when {
                    expr.child(T.AND) != null -> Ty.Ref(operand)
                    expr.child(T.STAR) != null -> deref(operand) ?: Ty.Unknown
                    else -> operand
                }
            }
            E.UNIT_EXPR -> Ty.Tuple(emptyList())
            else -> Ty.Unknown
        }
    }

    /** The type of the expression child (one of [RS_EXPRS]) of [owner]. */
    private fun inferTypeOfChild(owner: PsiElement?): Ty {
        val expr = owner?.child(RS_EXPRS)
        return inferType(expr)
    }

    private fun itemType(
        target: PsiElement,
        args: List<Ty>,
    ): Ty {
        return when (target.elementType) {
            E.STRUCT_ITEM,
            E.ENUM_ITEM -> Ty.Adt(target as RsNamedElement, args)
            E.TRAIT_ITEM -> Ty.Dyn(listOf(target))
            else -> Ty.Unknown
        }
    }

    private fun iterItem(ty: Ty): Ty {
        fun item(elem: Ty): Ty {
            if (ty is Ty.Ref) return Ty.Ref(elem)
            return elem
        }
        for (t in derefChain(ty)) {
            when (t) {
                is Ty.Slice -> return item(t.elem)
                is Ty.Adt -> {
                    assocType(t, "Iterator", "Item")?.let { return it }
                    assocType(t, "IntoIterator", "Item")?.let { return it }
                    if (t.item.name == "Vec") {
                        val elem = t
                            .args
                            .firstOrNull()
                            ?: Ty.Unknown
                        return item(elem)
                    }
                }
                else -> {}
            }
        }
        return Ty.Unknown
    }

    private fun literalType(expr: PsiElement): Ty {
        val text = expr.text
        val float = expr.child(T.FLOAT) != null
        return when {
            expr.child(T.STRING) != null -> Ty.Ref(Ty.Prim("str"))
            expr.child(T.INTEGER) != null -> {
                val name = PRIMITIVES.firstOrNull { text.endsWith(it) && it != "str" } ?: "i32"
                Ty.Prim(name)
            }
            float && text.endsWith("f32") -> Ty.Prim("f32")
            float -> Ty.Prim("f64")
            expr.child(T.BOOLEAN) != null -> Ty.Prim("bool")
            expr.child(T.CHARACTER) != null -> Ty.Prim("char")
            else -> Ty.Unknown
        }
    }

    /** The type of a macro expression [expr]: `vec!` and `format!`. */
    private fun macroType(expr: PsiElement): Ty {
        val call = expr.child(E.MACRO_CALL) ?: return Ty.Unknown
        return when ((call.child(E.PATH) as RsPath?)?.identifier?.text) {
            "format" -> stdAdt(call, "String", emptyList())
            "vec" -> {
                val argument = call.child(E.VEC_MACRO_ARGUMENT)
                val elem = inferTypeOfChild(argument)
                stdAdt(call, "Vec", listOf(elem))
            }
            else -> Ty.Unknown
        }
    }

    private fun methodsOn(
        ty: Ty,
        name: String,
        place: PsiElement,
    ): List<MethodHit> {
        return when (ty) {
            is Ty.Adt -> implItemsFor(ty, name) + derivedTraitMethods(ty, name)
            is Ty.Param -> boundTraits(ty.param).flatMap { traitFns(it, name, Subst(self = ty)) }
            is Ty.Dyn -> ty.traits.flatMap { traitFns(it, name, Subst(self = ty)) }
            is Ty.Prim,
            is Ty.Slice -> primitiveImpls(ty, place).flatMap { impl -> implFns(impl, name, Subst(self = ty)) }
            else -> emptyList()
        }
    }

    private fun pathType(
        path: RsPath,
        subst: Subst,
    ): Ty {
        val name = path.identifier?.text
        // `Self::Item`
        val q = path.qualifier
        if (q != null && q.child(T.kw("Self")) != null && name != null) {
            val self = subst.self
            if (self is Ty.Adt)
                assocType(self, null, name)?.let { return it }
            return Ty.Unknown
        }
        if (path.child(T.kw("Self")) != null && q == null) {
            return subst.self
                ?: NameResolver.selfType(path).firstOrNull()?.let { itemType(it, emptyList()) }
                ?: Ty.Unknown
        }
        val args = typeArguments(path, subst)
        val target = NameResolver
            .resolvePath(path)
            .firstOrNull()
        // A single-segment primitive name wins over a module of the same name (`mod str` in alloc).
        if (
            q == null
            && name != null
            && name in PRIMITIVES
            && (target == null || ModuleTree.isModule(target) || target.isA(E.MOD_DECL_ITEM))
        ) {
            return Ty.Prim(name)
        }
        if (target == null) return Ty.Unknown
        if (target.isA(E.TYPE_PARAMETER)) return subst[target] ?: Ty.Param(target)
        if (target.isA(E.TYPE_ALIAS)) {
            val params = target
                .child(E.TYPE_PARAMETER_LIST)
                ?.children(E.TYPE_PARAMETER)
                .orEmpty()
            val bound = params
                .zip(args)
                .toMap()
            val aliasSubst = subst + Subst(bound)
            return ALIAS_GUARD.run(
                Ty.Unknown,
            ) { typeOfChild(target, aliasSubst) }
        }
        return itemType(target, args)
    }

    /** The bounds of [owner]'s `TYPE_PARAM_BOUNDS` (`T: A + B`, `trait B: A`, `where T: A`). */
    private fun polybounds(owner: PsiElement): List<PsiElement> {
        return owner
            .child(E.TYPE_PARAM_BOUNDS)
            ?.children(E.POLYBOUND)
            .orEmpty()
    }

    private fun primitiveImpls(
        ty: Ty,
        place: PsiElement,
    ): List<PsiElement> {
        val key = when (ty) {
            is Ty.Prim -> ty.name
            is Ty.Slice -> "[]"
            else -> return emptyList()
        }
        return RsImplIndex.find(key, CargoProjects.scopeOf(place))
    }

    /** The return type of the function [fn]. */
    private fun returnType(
        fn: PsiElement,
        subst: Subst,
    ): Ty {
        val ret = fn.child(E.RET_TYPE)
        return typeOfChild(ret, subst)
    }

    private fun scrutineeType(pat: PsiElement): Ty? {
        var p: PsiElement? = pat.parent
        while (p != null && p.isAny(RS_PATS)) p = p.parent
        if (p == null) return null
        return when (p.elementType) {
            E.LET_EXPR,
            E.LET_DECL -> inferTypeOfChild(p)
            E.MATCH_ARM -> {
                val match = p
                    .parent
                    ?.takeIf { it.isA(E.MACRO_CALL) }
                    ?: p
                        .parent
                        ?.parent
                        ?.takeIf { it.isA(E.MATCH_EXPR) }
                inferTypeOfChild(match)
            }
            else -> null
        }
    }

    private fun selfParamType(self: PsiElement): Ty {
        val impl = self.ancestor(E.IMPL_ITEM)
        val base = if (impl != null) {
            typeOfChild(impl)
        } else {
            self
                .ancestor(E.TRAIT_ITEM)
                ?.let { Ty.Dyn(listOf(it)) }
                ?: Ty.Unknown
        }
        self
            .child(RS_TYPES)
            ?.let { return typeOf(it, Subst(self = base)) }
        if (self.child(T.AND) != null) return Ty.Ref(base)
        return base
    }

    private fun stdAdt(
        anchor: PsiElement,
        name: String,
        args: List<Ty>,
    ): Ty {
        val item = NameResolver.lexical(name, setOf(Ns.TYPES), anchor).firstOrNull() as? RsNamedElement
            ?: return Ty.Unknown
        if (!item.isA(E.STRUCT_ITEM) && !item.isA(E.ENUM_ITEM)) return Ty.Unknown
        return Ty.Adt(item, args)
    }

    private fun traitFns(
        trait: PsiElement,
        name: String,
        subst: Subst,
        seen: MutableSet<PsiElement> = HashSet(),
    ): List<MethodHit> {
        if (!seen.add(trait)) return emptyList()
        val own = functionsNamed(trait, name)
        if (own.isNotEmpty()) return own.map { MethodHit(it, subst) }
        return superTraits(trait).flatMap { traitFns(it, name, subst, seen) }
    }

    private fun traitOf(impl: PsiElement): PsiElement? {
        return impl
            .traitPath
            ?.let { NameResolver.resolvePath(it) }
            ?.firstOrNull { it.isA(E.TRAIT_ITEM) }
    }

    /** The traits that `Trait` bounds (`T: A + B`, `dyn A + B`) name. */
    private fun traitsOf(polybounds: List<PsiElement>): List<PsiElement> {
        return polybounds
            .mapNotNull { it.child(E.BOUND)?.traitPath }
            .flatMap { NameResolver.resolvePath(it) }
            .filter { it.isA(E.TRAIT_ITEM) }
    }

    private fun typeArguments(
        path: RsPath?,
        subst: Subst = Subst(),
    ): List<Ty> {
        return path
            ?.child(E.TYPE_ARGUMENT_LIST)
            ?.children(RS_TYPES)
            .orEmpty()
            .map { typeOf(it, subst) }
    }

    /** The type of the type child (one of [RS_TYPES]) of [owner]. */
    private fun typeOfChild(
        owner: PsiElement?,
        subst: Subst = Subst(),
    ): Ty {
        val ref = owner?.child(RS_TYPES)
        return typeOf(ref, subst)
    }

    private fun unify(
        pattern: Ty,
        actual: Ty,
        map: MutableMap<PsiElement, Ty>,
    ) {
        when {
            pattern is Ty.Param -> if (actual != Ty.Unknown) map.putIfAbsent(pattern.param, actual)
            pattern is Ty.Adt && actual is Ty.Adt -> pattern.args.zip(actual.args).forEach { (p, a) ->
                unify(p, a, map)
            }
            pattern is Ty.Ref && actual is Ty.Ref -> unify(pattern.inner, actual.inner, map)
            pattern is Ty.Slice && actual is Ty.Slice -> unify(pattern.elem, actual.elem, map)
            pattern is Ty.Tuple && actual is Ty.Tuple -> pattern.items.zip(actual.items).forEach { (p, a) -> unify(
                p,
                a,
                map,
            ) }
        }
    }

    private fun unwrapTry(ty: Ty): Ty {
        val adt = ty as? Ty.Adt ?: return Ty.Unknown
        if (adt.item.name != "Option" && adt.item.name != "Result") return Ty.Unknown
        return adt
            .args
            .firstOrNull()
            ?: Ty.Unknown
    }

    /** Type of the value [path] denotes (binding, fn item, const, unit struct/variant). */
    private fun valueType(path: RsPath): Ty {
        val target = NameResolver
            .resolvePath(path)
            .firstOrNull()
        if (target == null) return Ty.Unknown
        return when (target.elementType) {
            E.CONSTANT -> typeOfChild(target)
            E.PAT_BINDING -> bindingType(target as RsPatBinding)
            E.SELF_PARAMETER -> selfParamType(target)
            E.STRUCT_ITEM,
            E.ENUM_VARIANT -> variantOrItemType(target, path)
            else -> Ty.Unknown
        }
    }

    private fun variantOrItemType(
        target: PsiElement,
        path: RsPath,
    ): Ty {
        return when (target.elementType) {
            E.ENUM_VARIANT -> (target.ancestor(E.ENUM_ITEM) as RsNamedElement?)
                ?.let { Ty.Adt(it, emptyList()) }
                ?: Ty.Unknown
            E.STRUCT_ITEM -> {
                val args = typeArguments(path)
                Ty.Adt(target as RsNamedElement, args)
            }
            E.TYPE_ALIAS -> typeOfChild(target)
            else -> Ty.Unknown
        }
    }

    /** [fn] is a `FUNCTION`. */
    data class MethodHit(
        val fn: PsiElement,
        val subst: Subst,
    )
}

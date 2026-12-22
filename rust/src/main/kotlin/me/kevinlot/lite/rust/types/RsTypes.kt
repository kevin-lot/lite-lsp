package me.kevinlot.lite.rust.types

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.psi.RS_EXPRS
import me.kevinlot.lite.rust.psi.RS_PATS
import me.kevinlot.lite.rust.psi.RS_STMTS
import me.kevinlot.lite.rust.psi.RS_TYPES
import me.kevinlot.lite.rust.psi.RsElementTypes as T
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
    /** struct / enum / union with generic arguments */
    data class Adt(
        val item: RsNamedElement,
        val args: List<Ty>,
    ) : Ty()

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
    ) : Ty()

    data class Slice(
        val elem: Ty,
    ) : Ty()

    data class Tuple(
        val items: List<Ty>,
    ) : Ty()

    data object Unknown : Ty()
}

/** Type parameter substitution plus the meaning of `Self`. */
data class Subst(
    val map: Map<PsiElement, Ty> = emptyMap(),
    val self: Ty? = null,
) {
    operator fun get(p: PsiElement): Ty? = map[p]

    operator fun plus(o: Subst) = Subst(map + o.map, o.self ?: self)
}

object RsTypes {
    private const val MAX_DEREF = 6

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

    private val ALIAS_GUARD = RecursionGuard()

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
                .child(T.MEMBERS)
                ?.children
                .orEmpty()
                .firstOrNull { it.isA(T.TYPE_ALIAS) && (it as RsNamedElement).name == name }
                ?: continue
            val subst = unifyImpl(impl, ty)
            val t = typeOfChild(alias, subst)
            if (t != Ty.Unknown) return t
        }
        return null
    }

    fun bindingType(binding: RsPatBinding): Ty {
        val decl = binding
            .parent
            ?.takeIf { it.isA(T.PAT_IDENT) }
            ?.parent
        return when (decl?.elementType) {
            T.LET_DECL -> decl.child(RS_TYPES)?.let { typeOf(it) } ?: inferTypeOfChild(decl)
            T.VALUE_PARAMETER -> typeOfChild(decl)
            T.FOR_EXPR -> {
                val iterable = inferTypeOfChild(decl)
                iterItem(iterable)
            }
            else -> destructured(binding)
        }
    }

    /** The traits a type parameter is bound by: `T: Trait` and `where T: Trait`. */
    fun boundTraits(param: PsiElement): List<PsiElement> {
        val bounds = polybounds(param).toMutableList()
        val owner = param.parent?.parent
        owner
            ?.children(T.WHERE_CLAUSE)
            .orEmpty()
            .flatMap { it.children(T.WHERE_PRED) }
            .filter { pred -> pred.child(RS_TYPES)?.takeIf { it.isA(T.PATH_TYPE) }?.child(T.PATH)?.text == (param as RsNamedElement).name }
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
        return ModuleTree.cachedNonRecursive(expr, TYPE_KEY, Ty.Unknown) { infer(expr) }
    }

    fun methodCandidates(
        receiver: Ty,
        name: String,
        project: Project,
    ): List<MethodHit> {
        for (ty in derefChain(receiver)) {
            val hits = methodsOn(ty, name, project)
            if (hits.isNotEmpty()) return hits
        }
        return emptyList()
    }

    fun resolveField(lookup: RsFieldLookup): List<PsiElement> {
        val dot = lookup
            .parent
            ?.takeIf { it.isA(T.DOT_EXPR) }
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
            ?.takeIf { it.isA(T.DOT_EXPR) }
            ?: return emptyList()
        val name = call.nameElement?.text ?: return emptyList()
        val receiver = inferTypeOfChild(dot)
        methodCandidates(receiver, name, call.project)
            .takeIf { it.isNotEmpty() }
            ?.let { return it.map { m -> m.fn } }
        // Unknown receiver: fall back on every method with that name (Ctrl+Click shows a chooser).
        if (receiver == Ty.Unknown || receiver is Ty.Param) {
            return RsItemNameIndex
                .find(call, name)
                .filter { it.isA(T.FUNCTION) && it.selfParameter != null }
                .take(20)
        }
        return emptyList()
    }

    /** The type a type reference (one of [RS_TYPES]) denotes. */
    fun typeOf(
        ref: PsiElement?,
        subst: Subst = Subst(),
    ): Ty {
        ref ?: return Ty.Unknown
        return when (ref.elementType) {
            T.PATH_TYPE -> (ref.child(T.PATH) as RsPath?)?.let { pathType(it, subst) } ?: Ty.Unknown
            T.REF_LIKE_TYPE -> {
                val inner = typeOfChild(ref, subst)
                Ty.Ref(inner)
            }
            T.PAREN_TYPE -> typeOfChild(ref, subst)
            T.TUPLE_TYPE -> {
                val items = ref
                    .children(RS_TYPES)
                    .map { typeOf(it, subst) }
                Ty.Tuple(items)
            }
            T.UNIT_TYPE -> Ty.Tuple(emptyList())
            T.ARRAY_TYPE -> {
                val elem = typeOfChild(ref, subst)
                Ty.Slice(elem)
            }
            T.TRAIT_TYPE -> {
                val bounds = ref.children(T.POLYBOUND)
                val traits = traitsOf(bounds)
                Ty.Dyn(traits)
            }
            else -> Ty.Unknown
        }
    }

    /** Items a type reference names (struct, enum, trait, alias, type parameter). */
    fun typeTargets(ref: PsiElement?): List<PsiElement> {
        return when (ref?.elementType) {
            T.PATH_TYPE -> (ref.child(T.PATH) as RsPath?)?.let { NameResolver.resolvePath(it) }.orEmpty()
            T.REF_LIKE_TYPE,
            T.PAREN_TYPE -> typeTargetsOfChild(ref)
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
            .takeIf { it.isA(T.STRUCT_ITEM) || it.isA(T.ENUM_ITEM) }
            ?.child(T.TYPE_PARAMETER_LIST)
            ?.children(T.TYPE_PARAMETER)
            .orEmpty()
        val map = params
            .zip(ty.args)
            .toMap()
        return Subst(map, ty)
    }

    /** The value of the block of [expr]: its last statement, when it is an expression without `;`. */
    private fun blockType(expr: PsiElement): Ty {
        return expr
            .child(T.BLOCK)
            ?.children
            ?.lastOrNull { it.isAny(RS_STMTS) }
            ?.takeIf { it.isA(T.EXPR_STMT) && it.lastChild?.text != ";" }
            ?.let { inferTypeOfChild(it) }
            ?: Ty.Unknown
    }

    private fun callType(call: PsiElement): Ty {
        val callee = call.child(RS_EXPRS)?.takeIf { it.isA(T.PATH_EXPR) }?.child(T.PATH) as RsPath? ?: return Ty.Unknown
        val target = NameResolver
            .resolvePath(callee)
            .firstOrNull()
            ?: return Ty.Unknown
        return when (target.elementType) {
            T.FUNCTION -> {
                val owner = callee
                    .qualifier
                    ?.let { q -> NameResolver.resolvePath(q).firstOrNull() }
                val self = owner
                    ?.takeIf { it.isA(T.STRUCT_ITEM) || it.isA(T.ENUM_ITEM) }
                    ?.let {
                        val args = typeArguments(callee.qualifier)
                        Ty.Adt(it as RsNamedElement, args)
                    }
                val implSubst = target
                    .parent
                    ?.parent
                    ?.takeIf { it.isA(T.IMPL_ITEM) }
                    ?.let { impl -> self?.let { unifyImpl(impl, it) } ?: Subst(self = typeOfChild(impl)) }
                val subst = implSubst ?: Subst(self = self)
                returnType(target, subst)
            }
            T.STRUCT_ITEM -> Ty.Adt(target as RsNamedElement, emptyList())
            T.ENUM_VARIANT -> variantOrItemType(target, callee)
            else -> Ty.Unknown
        }
    }

    private fun deref(ty: Ty): Ty? = when (ty) {
        is Ty.Ref -> ty.inner
        is Ty.Adt -> assocType(ty, "Deref", "Target")
        else -> null
    }

    /** `#[derive(Clone, Debug)]`: the impls are macro-generated, so look at the trait itself. */
    private fun derivedTraitMethods(
        ty: Ty.Adt,
        name: String,
    ): List<MethodHit> {
        val derived = ty
            .item
            .children(T.OUTER_ATTR)
            .mapNotNull { it.descendant(T.META_ITEM) }
            .filter { it.firstChild?.text == "derive" }
            .flatMap { it.descendants(T.PATH).filterIsInstance<RsPath>() }
        return derived
            .flatMap { NameResolver.resolvePath(it) }
            .filter { it.isA(T.TRAIT_ITEM) }
            .flatMap { traitFns(it, name, Subst(self = ty)) }
    }

    /** `let (a, b) = …`, `if let Some(x) = …` and `for x in …` with simple patterns. */
    private fun destructured(binding: RsPatBinding): Ty {
        val ident = binding
            .parent
            ?.takeIf { it.isA(T.PAT_IDENT) }
            ?: return Ty.Unknown
        val container = ident.parent
        if (!container.isA(T.PAT_TUPLE_STRUCT)) return Ty.Unknown
        val scrutinee = scrutineeType(container) ?: return Ty.Unknown
        val variant = (container.child(T.PATH) as RsPath?)?.identifier?.text
        val adt = derefChain(scrutinee)
            .filterIsInstance<Ty.Adt>()
            .firstOrNull()
            ?: return Ty.Unknown
        val idx = container
            .children(RS_PATS)
            .indexOf(ident)
        val v = adt
            .item
            .takeIf { it.isA(T.ENUM_ITEM) }
            ?.child(T.ENUM_BODY)
            ?.children(T.ENUM_VARIANT)
            ?.firstOrNull { (it as RsNamedElement).name == variant }
        val field = v
            ?.child(T.TUPLE_FIELDS)
            ?.children(T.TUPLE_FIELD_DECL)
            ?.getOrNull(idx)
            ?: return Ty.Unknown
        val subst = adtSubst(adt)
        return typeOfChild(field, subst)
    }

    private fun dotType(dot: PsiElement): Ty {
        val receiver = inferTypeOfChild(dot)
        (dot.child(T.METHOD_CALL) as RsMethodCall?)?.let { call ->
            val name = call.nameElement?.text ?: return Ty.Unknown
            val hit = methodCandidates(receiver, name, dot.project).firstOrNull() ?: return Ty.Unknown
            return returnType(hit.fn, hit.subst)
        }
        (dot.child(T.FIELD_LOOKUP) as RsFieldLookup?)?.let { lookup ->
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
    ): List<PsiElement> = owner.child(T.MEMBERS)?.children.orEmpty().filter { it.isA(T.FUNCTION) && (it as RsNamedElement).name == name }

    private fun implFns(
        impl: PsiElement,
        name: String,
        subst: Subst,
    ): List<MethodHit> = functionsNamed(impl, name).map { MethodHit(it, subst) }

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
                        "Vec",
                        "VecDeque" -> return t.args.firstOrNull() ?: Ty.Unknown
                        "HashMap",
                        "BTreeMap" -> return t.args.getOrNull(1) ?: Ty.Unknown
                    }
                }
                else -> {}
            }
        }
        return Ty.Unknown
    }

    private fun infer(expr: PsiElement): Ty {
        return when (expr.elementType) {
            T.LIT_EXPR -> literalType(expr)
            T.PATH_EXPR -> (expr.child(T.PATH) as RsPath?)?.let { valueType(it) } ?: Ty.Unknown
            T.PAREN_EXPR -> inferTypeOfChild(expr)
            T.UNARY_EXPR -> {
                val operand = inferTypeOfChild(expr)
                when {
                    expr.child(T.AND) != null -> Ty.Ref(operand)
                    expr.child(T.MUL) != null -> deref(operand) ?: Ty.Unknown
                    else -> operand
                }
            }
            T.STRUCT_LITERAL -> {
                (expr.child(T.PATH) as RsPath?)?.let { path ->
                    NameResolver
                        .resolvePath(path)
                        .firstOrNull()
                        ?.let { variantOrItemType(it, path) }
                } ?: Ty.Unknown
            }
            T.CALL_EXPR -> callType(expr)
            T.DOT_EXPR -> dotType(expr)
            T.TRY_EXPR -> {
                val tried = inferTypeOfChild(expr)
                unwrapTry(tried)
            }
            T.CAST_EXPR -> typeOfChild(expr)
            T.TUPLE_EXPR -> {
                val items = expr
                    .children(RS_EXPRS)
                    .map { inferType(it) }
                Ty.Tuple(items)
            }
            T.UNIT_EXPR -> Ty.Tuple(emptyList())
            T.ARRAY_EXPR -> {
                val elem = inferTypeOfChild(expr)
                Ty.Slice(elem)
            }
            T.INDEX_EXPR -> {
                val indexed = inferTypeOfChild(expr)
                indexType(indexed)
            }
            T.BLOCK_EXPR,
            T.IF_EXPR -> blockType(expr)
            T.MATCH_EXPR -> {
                val firstArm = expr
                    .child(T.MATCH_BODY)
                    ?.child(T.MATCH_ARM)
                inferTypeOfChild(firstArm)
            }
            T.MACRO_EXPR -> macroType(expr)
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
            T.STRUCT_ITEM,
            T.ENUM_ITEM -> Ty.Adt(target as RsNamedElement, args)
            T.TRAIT_ITEM -> Ty.Dyn(listOf(target))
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
        val float = expr.child(T.FLOAT_LITERAL) != null
        return when {
            expr.child(T.STRING_LITERAL) != null || expr.child(T.RAW_STRING_LITERAL) != null -> Ty.Ref(Ty.Prim("str"))
            expr.child(T.INTEGER_LITERAL) != null -> {
                val name = PRIMITIVES.firstOrNull { text.endsWith(it) && it != "str" } ?: "i32"
                Ty.Prim(name)
            }
            float && text.endsWith("f32") -> Ty.Prim("f32")
            float -> Ty.Prim("f64")
            expr.child(T.BOOL_LITERAL) != null -> Ty.Prim("bool")
            expr.child(T.CHAR_LITERAL) != null -> Ty.Prim("char")
            else -> Ty.Unknown
        }
    }

    /** The type of a macro expression [expr]: `vec!` and `format!`. */
    private fun macroType(expr: PsiElement): Ty {
        val call = expr.child(T.MACRO_CALL) ?: return Ty.Unknown
        return when ((call.child(T.PATH) as RsPath?)?.identifier?.text) {
            "vec" -> {
                val argument = call.child(T.VEC_MACRO_ARGUMENT)
                val elem = inferTypeOfChild(argument)
                stdAdt(call, "Vec", listOf(elem))
            }
            "format" -> stdAdt(call, "String", emptyList())
            else -> Ty.Unknown
        }
    }

    private fun methodsOn(
        ty: Ty,
        name: String,
        project: Project,
    ): List<MethodHit> {
        return when (ty) {
            is Ty.Adt -> implItemsFor(ty, name) + derivedTraitMethods(ty, name)
            is Ty.Param -> boundTraits(ty.param).flatMap { traitFns(it, name, Subst(self = ty)) }
            is Ty.Dyn -> ty.traits.flatMap { traitFns(it, name, Subst(self = ty)) }
            is Ty.Prim,
            is Ty.Slice -> primitiveImpls(ty, project).flatMap { impl -> implFns(impl, name, Subst(self = ty)) }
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
        if (q != null && q.child(T.CSELF) != null && name != null) {
            val self = subst.self
            if (self is Ty.Adt)
                assocType(self, null, name)?.let { return it }
            return Ty.Unknown
        }
        if (path.child(T.CSELF) != null && q == null) {
            return subst.self ?: NameResolver.selfType(path).firstOrNull()?.let { itemType(it, emptyList()) } ?: Ty.Unknown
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
            && (target == null || ModuleTree.isModule(target) || target.isA(T.MOD_DECL_ITEM))
        ) {
            return Ty.Prim(name)
        }
        if (target == null) return Ty.Unknown
        if (target.isA(T.TYPE_PARAMETER)) return subst[target] ?: Ty.Param(target)
        if (target.isA(T.TYPE_ALIAS)) {
            val params = target
                .child(T.TYPE_PARAMETER_LIST)
                ?.children(T.TYPE_PARAMETER)
                .orEmpty()
            val bound = params
                .zip(args)
                .toMap()
            val aliasSubst = subst + Subst(bound)
            return ALIAS_GUARD.run(Ty.Unknown) { typeOfChild(target, aliasSubst) }
        }
        return itemType(target, args)
    }

    /** The bounds of [owner]'s `TYPE_PARAM_BOUNDS` (`T: A + B`, `trait B: A`, `where T: A`). */
    private fun polybounds(owner: PsiElement): List<PsiElement> = owner.child(T.TYPE_PARAM_BOUNDS)?.children(T.POLYBOUND).orEmpty()

    private fun primitiveImpls(
        ty: Ty,
        project: Project,
    ): List<PsiElement> {
        val key = when (ty) {
            is Ty.Prim -> ty.name
            is Ty.Slice -> "[]"
            else -> return emptyList()
        }
        return RsImplIndex.find(project, key)
    }

    /** The return type of the function [fn]. */
    private fun returnType(
        fn: PsiElement,
        subst: Subst,
    ): Ty {
        val ret = fn.child(T.RET_TYPE)
        return typeOfChild(ret, subst)
    }

    private fun scrutineeType(pat: PsiElement): Ty? {
        var p: PsiElement? = pat.parent
        while (p != null && p.isAny(RS_PATS)) p = p.parent
        return when (p?.elementType) {
            T.LET_EXPR,
            T.LET_DECL -> inferTypeOfChild(p)
            T.MATCH_ARM -> {
                val match = p
                    .parent
                    ?.parent
                    ?.takeIf { it.isA(T.MATCH_EXPR) }
                inferTypeOfChild(match)
            }
            else -> null
        }
    }

    private fun selfParamType(self: PsiElement): Ty {
        val impl = self.ancestor(T.IMPL_ITEM)
        val base = if (impl != null) typeOfChild(impl) else self.ancestor(T.TRAIT_ITEM)?.let { Ty.Dyn(listOf(it)) } ?: Ty.Unknown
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
        val item = NameResolver.lexical(name, setOf(Ns.TYPES), anchor).firstOrNull() as? RsNamedElement ?: return Ty.Unknown
        if (!item.isA(T.STRUCT_ITEM) && !item.isA(T.ENUM_ITEM)) return Ty.Unknown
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
        // Supertraits: `trait A: B`
        val bounds = polybounds(trait)
        return traitsOf(bounds).flatMap { traitFns(it, name, subst, seen) }
    }

    private fun traitOf(impl: PsiElement): PsiElement? {
        return impl
            .traitPath
            ?.let { NameResolver.resolvePath(it) }
            ?.firstOrNull { it.isA(T.TRAIT_ITEM) }
    }

    /** The traits that `Trait` bounds (`T: A + B`, `dyn A + B`) name. */
    private fun traitsOf(polybounds: List<PsiElement>): List<PsiElement> {
        return polybounds
            .mapNotNull { it.child(T.BOUND)?.traitPath }
            .flatMap { NameResolver.resolvePath(it) }
            .filter { it.isA(T.TRAIT_ITEM) }
    }

    private fun typeArguments(
        path: RsPath?,
        subst: Subst = Subst(),
    ): List<Ty> = path?.child(T.TYPE_ARGUMENT_LIST)?.children(RS_TYPES).orEmpty().map { typeOf(it, subst) }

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
            pattern is Ty.Adt && actual is Ty.Adt -> pattern.args.zip(actual.args).forEach { (p, a) -> unify(p, a, map) }
            pattern is Ty.Ref && actual is Ty.Ref -> unify(pattern.inner, actual.inner, map)
            pattern is Ty.Slice && actual is Ty.Slice -> unify(pattern.elem, actual.elem, map)
            pattern is Ty.Tuple && actual is Ty.Tuple -> pattern.items.zip(actual.items).forEach { (p, a) -> unify(p, a, map) }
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
        return when (target?.elementType) {
            T.PAT_BINDING -> bindingType(target as RsPatBinding)
            T.SELF_PARAMETER -> selfParamType(target)
            T.CONSTANT -> typeOfChild(target)
            T.STRUCT_ITEM,
            T.ENUM_VARIANT -> variantOrItemType(target, path)
            else -> Ty.Unknown
        }
    }

    private fun variantOrItemType(
        target: PsiElement,
        path: RsPath,
    ): Ty {
        return when (target.elementType) {
            T.ENUM_VARIANT -> (target.ancestor(T.ENUM_ITEM) as RsNamedElement?)?.let { Ty.Adt(it, emptyList()) } ?: Ty.Unknown
            T.STRUCT_ITEM -> {
                val args = typeArguments(path)
                Ty.Adt(target as RsNamedElement, args)
            }
            T.TYPE_ALIAS -> typeOfChild(target)
            else -> Ty.Unknown
        }
    }

    /** [fn] is a `FUNCTION`. */
    data class MethodHit(
        val fn: PsiElement,
        val subst: Subst,
    )
}

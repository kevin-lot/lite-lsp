package me.kevinlot.lite.typescript.resolve

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.LiteChain
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.typescript.lexer.TsTokens as T
import me.kevinlot.lite.typescript.parser.TsElementTypes as E
import me.kevinlot.lite.typescript.psi.TsClass
import me.kevinlot.lite.typescript.psi.TsElement
import me.kevinlot.lite.typescript.psi.TsFunction
import me.kevinlot.lite.typescript.psi.TsModuleSpecifier
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import me.kevinlot.lite.typescript.psi.TsReferenceExpr
import me.kevinlot.lite.typescript.psi.TsShorthandProperty

/** Reads the types that the code writes, and those of its expressions and declarations. */
object TsTypes {
    private const val MAX_SELF_EXPANSIONS = 3

    /** The elements of an array literal that give its type. */
    private const val SAMPLE = 8

    private val ARRAYS = setOf("Array", "ReadonlyArray")
    private val CHAIN = LiteChain(::receiver)
    private val EXPANSION_GUARD = RecursionGuard(maxRuns = 1_000)
    private val GUARD = RecursionGuard()
    private val EXPR = Key.create<CachedValue<TsType>>("lite.ts.exprTy")
    private val DECL = Key.create<CachedValue<TsType>>("lite.ts.declTy")
    private val MERGED = Key.create<CachedValue<List<TsClass>>>("lite.ts.merged")
    private val EXPANDING = ThreadLocal.withInitial { HashMap<PsiElement, Int>() }
    private val OWNERS_OF_THIS = setOf(
        E.FUNCTION_DECLARATION,
        E.FUNCTION_EXPRESSION,
        E.METHOD,
        E.PROPERTY,
        E.STATIC_BLOCK,
    )
    private val PRIMITIVES = mapOf(
        "bigint" to "BigInt",
        "boolean" to "Boolean",
        "number" to "Number",
        "object" to "Object",
        "string" to "String",
        "symbol" to "Symbol",
    )

    /** Each one of [parameters] with its argument, else its default, else the type that it extends in [scope]. */
    fun completed(
        parameters: List<TsNamedDecl>,
        arguments: List<TsType>,
        scope: TypeBindings<TsType> = TypeBindings(),
    ): TypeBindings<TsType> {
        return parameters
            .withIndex()
            .fold(
                TypeBindings(),
            ) { found, (index, parameter) ->
                val default = types(parameter)
                    .lastOrNull()
                    ?.takeIf { parameter.hasToken(T.EQ) }
                    ?: constraint(parameter)
                val type = arguments
                    .getOrNull(index)
                    ?.takeIf { it.isKnown }
                    ?: default?.let { resolve(it, scope + found) }?.takeIf { it.isKnown }
                    ?: TsType.Param(parameter, isFree = true)
                found + TypeBindings.of(listOf(parameter), listOf(type))
            }
    }

    /** `Shape` in `<T extends Shape>`. */
    fun constraint(parameter: PsiElement): PsiElement? {
        return types(parameter)
            .firstOrNull()
            ?.takeIf { (parameter as TsElement).hasToken(T.kw("extends")) }
    }

    /** Where a member is really declared: `{ helper }` is the variable/function `helper`. */
    fun declarationOf(member: PsiElement): PsiElement {
        return (member as? TsShorthandProperty)
            ?.reference
            ?.resolve()
            ?: member
    }

    /** The type of the value that [declaration] names. */
    fun declared(declaration: PsiElement?): TsType {
        declaration ?: return TsType.Unknown
        return GUARD.run(
            TsType.Unknown,
        ) { LiteCache.cachedNonRecursive(
            declaration,
            DECL,
            TsLibraryOracle,
            TsType.Unknown,
        ) { computeDeclared(declaration) } }
    }

    /** An instance of the type [name] of the library. */
    fun global(
        name: String,
        place: PsiElement,
        arguments: List<TsType> = emptyList(),
    ): TsType {
        return TsGlobals
            .type(name, place)
            ?.let { TsType.sized(TsType.Cls(it, arguments)) }
            ?: TsType.Unknown
    }

    /** `T` in the body `{ [key: string]: T }`, and in `{ [K in …]: T }`. A name is no key of `[index: number]`. */
    fun indexType(
        body: PsiElement,
        key: String?,
    ): PsiElement? {
        if (body.isA(E.MAPPED_TYPE)) return (body as TsElement).typeNode
        return body
            .children
            .filter { it.isA(E.INDEX_SIGNATURE) }
            .map { it as TsElement }
            .firstOrNull { signature ->
                val written = (signature.child(E.PARAMETER) as? TsElement)
                    ?.typeNode
                    ?.text
                written != "number" || key == null || key.toIntOrNull() != null
            }
            ?.typeNode
    }

    // a project file can merge into a library class (`declare global`): edits invalidate library classes too
    fun merged(cls: TsClass): List<TsClass> {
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

    fun of(expression: PsiElement?): TsType {
        expression ?: return TsType.Unknown
        return CHAIN.read(expression, ::cached)
    }

    /** The type of [member], read on a type that gives [bindings] to its type parameters and to `this`. */
    fun ofMember(
        member: PsiElement,
        bindings: TypeBindings<TsType>,
    ): TsType {
        return when (member.node.elementType) {
            E.ENUM_MEMBER -> TsType.Cls(member.parent)
            E.METHOD -> {
                val method = member as TsFunction
                val function = TsType.Function.of(member, bindings)
                when {
                    method.isGetter -> function.result
                    method.hasModifier("set") -> function.parameter(0)
                    else -> function
                }
            }
            E.PARAMETER,
            E.PROPERTY -> {
                (member as TsElement)
                    .typeNode
                    ?.let { resolve(it, bindings) }
                    ?: of(member.initializer).bind(bindings)
            }
            E.PROPERTY_ASSIGNMENT -> of(operands(member).lastOrNull()).bind(bindings)
            E.SHORTHAND_PROPERTY -> declared((member as TsShorthandProperty).reference?.resolve())
            else -> declared(member)
        }
    }

    /** The type of the value that a destructuring [pattern], or a name in one, takes. */
    fun ofPattern(pattern: PsiElement): TsType {
        val holder = pattern.parent ?: return TsType.Unknown
        val before = generateSequence(pattern.prevSibling) { it.prevSibling }
        val isRest = before
            .takeWhile { !it.isA(T.COMMA) }
            .any { it.isA(T.ELLIPSIS) }
        return when (holder.node.elementType) {
            E.ARRAY_PATTERN -> {
                val index = before.count { it.isA(T.COMMA) }
                val array = ofPattern(holder)
                if (isRest) array.from(index) else array.at(index.toString())
            }
            E.OBJECT_PATTERN -> {
                val name = (pattern as? TsNamedDecl)
                    ?.name
                    .orEmpty()
                if (isRest) ofPattern(holder) else ofPattern(holder).property(name)
            }
            E.PARAMETER,
            E.VARIABLE -> declared(holder)
            E.PATTERN_PROPERTY -> {
                val key = (holder as TsElement)
                    .child(E.PROPERTY_KEY)
                    ?.text
                    ?: return TsType.Unknown
                ofPattern(holder.parent).property(TsNamedDecl.unquote(key))
            }
            else -> TsType.Unknown
        }
    }

    fun operands(e: PsiElement): List<PsiElement> {
        return e
            .children
            .filter { it is TsElement }
    }

    /** The type that [node] writes, with what [bindings] has for the type parameters and for `this`. */
    fun resolve(
        node: PsiElement?,
        bindings: TypeBindings<TsType> = TypeBindings(),
    ): TsType {
        node ?: return TsType.Unknown
        val type = GUARD.run(
            TsType.Unknown,
        ) { computeWritten(node, bindings) }
        return TsType.sized(type)
    }

    /** What [function] returns when its code does not write it. */
    fun returned(function: TsFunction): TsType {
        val body = function.body ?: return TsType.Unknown
        val returned = if (body.isA(E.BLOCK)) firstReturn(body) else of(body)
        if (!function.hasModifier("async")) return returned
        return global(
            "Promise",
            function,
            listOf(returned.awaited()),
        )
    }

    fun superclass(cls: TsClass): PsiElement? {
        val name = cls
            .extendsClause
            ?.let(::operands)
            ?.firstOrNull { it is TsReferenceExpr } as? TsReferenceExpr
            ?: return null
        return TsResolver
            .resolve(name)
            .firstOrNull { it is TsClass }
            ?: name.referencedName?.let { text ->
                TsResolver
                    .resolveName(text, name, Space.TYPE)
                    .firstOrNull { it is TsClass }
            }
    }

    /** What `extends` and `implements` of this declaration name. */
    fun supertypes(
        cls: TsClass,
        bindings: TypeBindings<TsType>,
    ): List<TsType> {
        val implemented = written(cls.child(E.IMPLEMENTS_CLAUSE), bindings)
        if (cls.isInterface) return written(cls.extendsClause, bindings) + implemented
        val base = superclass(cls) ?: return implemented
        val arguments = (cls.extendsClause as? TsElement)?.child(E.TYPE_ARGUMENT_LIST)
        return listOf(TsType.Cls(
            base,
            written(arguments, bindings),
        )) + implemented
    }

    fun types(node: PsiElement): List<PsiElement> {
        return node
            .children
            .filter { it.node.elementType in E.TYPES }
    }

    private fun cached(e: PsiElement): TsType {
        return GUARD.run(
            TsType.Unknown,
        ) { LiteCache.cachedNonRecursive(
            e,
            EXPR,
            TsLibraryOracle,
            TsType.Unknown,
        ) { compute(e) } }
    }

    private fun call(call: TsElement): TsType {
        // require("x")
        (call.child(E.ARGUMENT_LIST) as? TsElement)
            ?.child(E.MODULE_SPECIFIER)
            ?.let { return module(it) }
        return TsCalls
            .called(call)
            ?.result
            ?: TsType.Unknown
    }

    private fun compute(e: PsiElement): TsType {
        return when (e.node.elementType) {
            E.ARRAY_LITERAL -> {
                val items = operands(e)
                    .take(SAMPLE)
                    .map { if (it.isA(E.SPREAD)) firstOperand(it).elementType() ?: TsType.Unknown else of(it) }
                global("Array", e, listOf(TsType.union(items)))
            }
            E.ARROW_FUNCTION,
            E.FUNCTION_EXPRESSION -> TsType.Function.of(e)
            // `as const` and `satisfies A` keep the type of the value
            E.AS_EXPRESSION,
            E.TYPE_ASSERTION -> {
                types(e)
                    .firstOrNull()
                    ?.takeIf { !(e as TsElement).hasModifier("satisfies") }
                    ?.let { resolve(it) }
                    ?: firstOperand(e)
            }
            E.ASSIGNMENT_EXPRESSION -> of(operands(e).lastOrNull())
            E.AWAIT_EXPRESSION -> firstOperand(e).awaited()
            E.BINARY_EXPRESSION -> {
                val operator = e
                    .node
                    .findChildByType(T.OPERATOR)
                    ?.text
                when (operator) {
                    "&&" -> of(operands(e).lastOrNull())
                    "??",
                    "||" -> TsType.union(operands(e).map(::of))
                    else -> TsType.Unknown
                }
            }
            E.CALL_EXPRESSION -> call(e as TsElement)
            E.CLASS_EXPRESSION -> TsType.Static(e)
            E.CONDITIONAL_EXPRESSION -> TsType.union(operands(e).drop(1).map(::of))
            E.IMPORT_CALL -> {
                val module = (e as TsElement)
                    .child(E.MODULE_SPECIFIER)
                    ?.let(::module)
                    ?: return TsType.Unknown
                if (module.isKnown) global("Promise", e, listOf(module)) else module
            }
            E.INDEX_EXPRESSION -> firstOperand(e).at(keyOf(operands(e).getOrNull(1)))
            E.INSTANTIATION_EXPRESSION,
            E.NON_NULL_EXPRESSION,
            E.PAREN_EXPRESSION -> firstOperand(e)
            E.LITERAL -> literal(e)
            E.NEW_EXPRESSION -> created(e as TsElement)
            E.OBJECT_LITERAL -> TsType.Obj(e)
            E.REFERENCE -> reference(e as TsReferenceExpr)
            E.SUPER_EXPRESSION -> ofThis(e).supertypes().firstOrNull() ?: TsType.Unknown
            E.TEMPLATE_EXPRESSION -> global("String", e)
            E.THIS_EXPRESSION -> ofThis(e)
            else -> TsType.Unknown
        }
    }

    private fun computeDeclared(d: PsiElement): TsType {
        if (d is TsHostDecl) return d.hostType()
        return when (d.node.elementType) {
            E.AMBIENT_MODULE,
            E.CLASS_DECLARATION,
            E.CLASS_EXPRESSION,
            E.ENUM_DECLARATION,
            E.NAMESPACE_DECLARATION -> TsType.Static(d)
            E.ARROW_FUNCTION,
            E.FUNCTION_DECLARATION,
            E.FUNCTION_EXPRESSION -> TsType.Function.of(d)
            E.BINDING -> {
                ofPattern(d)
                    .takeIf { it.isKnown }
                    ?: of((d as TsElement).initializer)
            }
            E.ENUM_MEMBER,
            E.METHOD,
            E.PROPERTY,
            E.PROPERTY_ASSIGNMENT,
            E.SHORTHAND_PROPERTY -> ofMember(d, TypeBindings())
            E.IMPORT_DEFAULT,
            E.IMPORT_EQUALS,
            E.IMPORT_NAMESPACE,
            E.IMPORT_SPECIFIER -> declared(TsResolver.follow(d).firstOrNull())
            // `module.exports = { … }`: the module required elsewhere is that object
            E.OBJECT_LITERAL -> TsType.Obj(d)
            E.PARAMETER -> parameter(d as TsNamedDecl)
            E.REFERENCE -> {
                val assignment = d
                    .parent
                    ?.takeIf { it.isA(E.ASSIGNMENT_EXPRESSION) }
                of(assignment?.let(::operands)?.lastOrNull())
            }
            E.VARIABLE -> variable(d as TsElement)
            else -> if (d is PsiFile) TsType.Static(d) else TsType.Unknown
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
            || container.parent.isA(E.GLOBAL_DECLARATION)
        val global = if (isGlobal) TsGlobals.lookup(name, cls, Space.TYPE).filterIsInstance<TsClass>() else emptyList()
        return (listOf(cls) + local + global).distinct()
    }

    private fun computeWritten(
        node: PsiElement,
        bindings: TypeBindings<TsType>,
    ): TsType {
        val types = types(node)
        val first = types.firstOrNull()
        return when (node.node.elementType) {
            E.ARRAY_TYPE -> global(
                "Array",
                node,
                listOf(resolve(first, bindings)),
            )
            E.CONDITIONAL_TYPE -> TsType.union(types.drop(2).map { resolve(it, bindings) })
            E.CONSTRUCTOR_TYPE,
            E.FUNCTION_TYPE -> TsType.Function.of(node, bindings)
            E.IMPORT_TYPE -> imported(node as TsElement, bindings)
            E.INDEXED_ACCESS_TYPE -> indexedAccess(types, bindings)
            E.INTERSECTION_TYPE,
            E.UNION_TYPE -> TsType.union(types.map { resolve(it, bindings) })
            E.LITERAL_TYPE -> literal(node)
            E.MAPPED_TYPE -> mapped(node as TsElement, bindings)
            E.OBJECT_TYPE -> TsType.Obj(node, bindings)
            E.PAREN_TYPE -> resolve(first, bindings)
            E.TEMPLATE_TYPE -> global("String", node)
            E.THIS_TYPE -> owner(node)?.let { bindings[it] ?: instance(it) } ?: TsType.Unknown
            E.TUPLE_TYPE -> tuple(node, bindings)
            E.TYPE_OPERATOR -> if (isKeyOf(node)) global("String", node) else resolve(first, bindings)
            E.TYPE_PREDICATE -> global("Boolean", node)
            E.TYPE_REFERENCE -> named(node as TsElement, bindings)
            E.TYPEOF_TYPE -> (node as TsElement).child(E.REFERENCE)?.let(::of) ?: resolve(first, bindings)
            else -> TsType.Unknown
        }
    }

    private fun created(e: TsElement): TsType {
        val type = TsCalls
            .called(e)
            ?.result
            ?: TsType.Unknown
        val callee = operands(e).firstOrNull() as? TsReferenceExpr
        val name = callee
            ?.takeIf { !type.isKnown && it.qualifier == null }
            ?.referencedName
            ?: return type
        // the library can declare `interface Date` with a variable whose type does not tell it
        return TsResolver
            .resolveName(name, callee, Space.TYPE)
            .firstOrNull { it is TsClass }
            ?.let { TsType.Cls(
                it,
                written(
                    e.child(E.TYPE_ARGUMENT_LIST),
                    TypeBindings(),
                ),
            ) }
            ?: type
    }

    /** A recursive alias comes back to [decl]: past a few rounds the work only grows (exponentially). */
    private inline fun expanding(
        decl: PsiElement,
        block: () -> TsType,
    ): TsType {
        val rounds = EXPANDING.get()
        if ((rounds[decl] ?: 0) >= MAX_SELF_EXPANSIONS) return TsType.Unknown
        rounds.merge(decl, 1, Int::plus)
        try {
            return EXPANSION_GUARD.run(TsType.Unknown, block)
        } finally {
            rounds.computeIfPresent(
                decl,
            ) { _, n -> (n - 1).takeIf { it > 0 } }
        }
    }

    private fun firstOperand(e: PsiElement): TsType {
        val first = operands(e).firstOrNull()
        return of(first)
    }

    private fun firstReturn(block: PsiElement): TsType {
        return returnsOf(block)
            .mapNotNull { operands(it).firstOrNull() }
            .map(::of)
            .firstOrNull { it.isKnown }
            ?: TsType.Unknown
    }

    private fun imported(
        node: TsElement,
        bindings: TypeBindings<TsType>,
    ): TsType {
        val modules = (node.child(E.MODULE_SPECIFIER) as? TsModuleSpecifier)
            ?.let(TsModules::targets)
            .orEmpty()
        val names = node
            .node
            .getChildren(null)
            .dropWhile { it.elementType != T.RPAR }
            .filter { it.elementType == T.IDENTIFIER }
            .map { it.text }
        val target = names
            .fold<String, List<PsiElement>>(
                modules,
            ) { found, name -> found.flatMap { TsModules.exports(it, name) } }
            .firstOrNull()
            ?: return TsType.Unknown
        return ofTarget(
            target,
            written(
                node.child(E.TYPE_ARGUMENT_LIST),
                bindings,
            ),
            bindings,
        )
    }

    private fun indexedAccess(
        types: List<PsiElement>,
        bindings: TypeBindings<TsType>,
    ): TsType {
        val index = types.getOrNull(1) ?: return TsType.Unknown
        // `T[K]` in `{ [K in keyof T]: … }`: the binding of `K` is the value there
        val key = (index as? TsElement)
            ?.child(E.REFERENCE)
            ?.let { TsResolver.resolve(it as TsReferenceExpr) }
            ?.firstOrNull()
            ?.takeIf { it.isA(E.TYPE_PARAMETER) && it.parent.isA(E.MAPPED_TYPE) }
        return key?.let { bindings[it] } ?: resolve(types[0], bindings).at(keyOf(index))
    }

    private fun instance(decl: PsiElement): TsType {
        val parameters = (decl as? TsElement)
            ?.typeParameters
            .orEmpty()
        return TsType.Cls(
            decl,
            parameters.map { TsType.Param(it) },
        )
    }

    private fun isKeyOf(type: PsiElement): Boolean {
        return type.isA(E.TYPE_OPERATOR) && type.firstChild?.text == "keyof"
    }

    /** `x` for the literal `'x'`, in an expression or in a type. */
    private fun keyOf(index: PsiElement?): String? {
        return index
            ?.takeIf { it.isA(E.LITERAL) || it.isA(E.LITERAL_TYPE) }
            ?.firstChild
            ?.takeIf { it.isA(T.NUMBER) || it.isA(T.STRING) }
            ?.let { TsNamedDecl.unquote(it.text) }
    }

    private fun literal(e: PsiElement): TsType {
        return when (e.firstChild?.node?.elementType) {
            T.NUMBER -> global("Number", e)
            T.REGEX -> global("RegExp", e)
            T.STRING,
            T.TEMPLATE_FULL -> global("String", e)
            T.kw("false"),
            T.kw("true") -> global("Boolean", e)
            else -> TsType.Unknown
        }
    }

    /** `for (const x of xs)`: element of `xs`; `for (const k in o)`: a string. */
    private fun looped(v: PsiElement): TsType? {
        val loop = v
            .parent
            ?.takeIf { it.isA(E.VAR_STATEMENT) }
            ?.parent
            ?.takeIf { it.isA(E.FOR_STATEMENT) }
            ?: return null
        val nodes = loop
            .node
            .getChildren(null)
        val of = nodes.indexOfFirst { it.elementType == T.SOFT_KEYWORD && it.text == "of" }
        if (of >= 0) {
            val iterable = nodes
                .drop(of + 1)
                .firstNotNullOfOrNull { it.psi as? TsElement }
            val element = of(iterable).elementType() ?: TsType.Unknown
            return if (nodes.any { it.elementType == T.kw("await") }) element.awaited() else element
        }
        if (nodes.any { it.elementType == T.kw("in") }) return global("String", v)
        return null
    }

    /**
     * `{ [K in keyof T]: … }` has the members of `T` (Partial, Readonly, Pick…), and its value for each element of an
     * array. With other keys, only the value is known.
     */
    private fun mapped(
        node: TsElement,
        bindings: TypeBindings<TsType>,
    ): TsType {
        val parameter = node.child(E.TYPE_PARAMETER) ?: return TsType.Unknown
        val keys = types(parameter).firstOrNull()
        val bound = (keys as? TsElement)
            ?.child(E.REFERENCE)
            ?.let { TsResolver.resolve(it as TsReferenceExpr) }
            ?.firstOrNull()
            ?.takeIf { it.isA(E.TYPE_PARAMETER) }
            ?.let(::constraint)
        val source = listOfNotNull(keys, bound)
            .firstOrNull(::isKeyOf)
            ?.let { resolve(types(it).firstOrNull(), bindings) }
            ?: TsType.Unknown

        fun value(element: TsType): TsType {
            return resolve(
                node.typeNode,
                bindings + TypeBindings.of(listOf(parameter), listOf(element)),
            )
        }
        val element = source.elementType()
        return when {
            !source.isKnown -> TsType.Obj(node, bindings)
            source is TsType.Tuple -> source.copy(
                items = source.items.map(::value),
                rest = source.rest?.let(::value),
            )
            source is TsType.Cls && source.name in ARRAYS && element != null ->
                global("Array", node, listOf(value(element)))
            else -> source
        }
    }

    private fun module(specifier: PsiElement): TsType {
        return (specifier as? TsModuleSpecifier)
            ?.let(TsModules::targets)
            ?.firstOrNull()
            ?.let { TsType.Static(it) }
            ?: TsType.Unknown
    }

    private fun named(
        node: TsElement,
        bindings: TypeBindings<TsType>,
    ): TsType {
        val name = node.child(E.REFERENCE) as? TsReferenceExpr ?: return TsType.Unknown
        if (name.qualifier == null) PRIMITIVES[name.referencedName]?.let { return global(it, node) }
        val target = TsResolver
            .resolve(name)
            .firstOrNull()
            ?: return TsType.Unknown
        val arguments = written(
            node.child(E.TYPE_ARGUMENT_LIST),
            bindings,
        )
        // the library writes it with `infer`, that Lite does not read
        if (name.text == "Awaited" && target.isA(E.TYPE_ALIAS)) {
            return arguments
                .firstOrNull()
                ?.awaited()
                ?: TsType.Unknown
        }
        return ofTarget(target, arguments, bindings)
    }

    /** The type that the declaration [target] names. */
    private fun ofTarget(
        target: PsiElement,
        arguments: List<TsType>,
        bindings: TypeBindings<TsType>,
    ): TsType {
        return when (target.node.elementType) {
            E.AMBIENT_MODULE,
            E.NAMESPACE_DECLARATION -> TsType.Static(target)
            E.CLASS_DECLARATION,
            E.CLASS_EXPRESSION,
            E.ENUM_DECLARATION,
            E.INTERFACE_DECLARATION -> TsType.Cls(target, arguments)
            E.ENUM_MEMBER -> TsType.Cls(target.parent)
            E.TYPE_ALIAS -> expanding(
                target,
            ) {
                val alias = target as TsElement
                resolve(
                    types(alias).lastOrNull(),
                    completed(alias.typeParameters, arguments),
                )
            }
            E.TYPE_PARAMETER -> bindings[target] ?: TsType.Param(target)
            else -> if (target is PsiFile) TsType.Static(target) else TsType.Unknown
        }
    }

    private fun ofThis(e: PsiElement): TsType {
        val member = PsiTreeUtil.findFirstParent(
            e,
            true,
        ) { it.node?.elementType in OWNERS_OF_THIS }
        val holder = member?.parent ?: return TsType.Unknown
        if (TsMembers.isEs5Class(member)) return TsType.Unknown
        if (holder.isA(E.OBJECT_LITERAL)) return TsType.Obj(holder)
        val cls = holder.parent as? TsClass ?: return TsType.Unknown
        if (member.isA(E.STATIC_BLOCK) || (member as? TsNamedDecl)?.isStatic == true) return TsType.Static(cls)
        return instance(cls)
    }

    private fun owner(e: PsiElement): PsiElement? {
        return PsiTreeUtil.findFirstParent(e, true) { it is TsClass }
    }

    /** A parameter without a type has the one that the place of its function expects: `xs.map(x => x.name)`. */
    private fun parameter(p: TsNamedDecl): TsType {
        p
            .typeNode
            ?.let { return resolve(it) }
        p
            .initializer
            ?.let { return of(it) }
        val function = p.parent?.parent as? TsFunction ?: return TsType.Unknown
        val index = function
            .parameters
            .indexOf(p)
        val signature = TsCalls
            .expected(function)
            .signature(TsCallKind.CALL)
            ?: return TsType.Unknown
        return if (p.isRest) signature.parametersFrom(index) else signature.parameter(index)
    }

    /** The expression whose type [e] needs first: `a` for `a.b`, `a()`, `a[0]`, `a!` and `(a)`. */
    private fun receiver(e: PsiElement): PsiElement? {
        return when (e.node.elementType) {
            E.CALL_EXPRESSION,
            E.INDEX_EXPRESSION,
            E.INSTANTIATION_EXPRESSION,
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
    private fun reference(r: TsReferenceExpr): TsType {
        val qualifier = r.qualifier
            ?: return TsType.union(TsResolver.resolve(r).map(::declared))
        return of(qualifier).property(r.referencedName.orEmpty())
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

    /** `[A, name: B, ...C[]]` */
    private fun tuple(
        node: PsiElement,
        bindings: TypeBindings<TsType>,
    ): TsType {
        val (rests, items) = types(node).partition { type ->
            generateSequence(type.prevSibling) { it.prevSibling }
                .takeWhile { !it.isA(T.COMMA) }
                .any { it.isA(T.ELLIPSIS) }
        }
        val rest = rests
            .firstOrNull()
            ?.let { resolve(it, bindings).elementType() }
        return TsType.Tuple(
            node,
            items.map { resolve(it, bindings) },
            rest,
        )
    }

    private fun variable(v: TsElement): TsType {
        return v
            .typeNode
            ?.let { resolve(it) }
            ?: looped(v)
            ?: of(v.initializer)
    }

    /** The types that [list] writes. */
    private fun written(
        list: PsiElement?,
        bindings: TypeBindings<TsType>,
    ): List<TsType> {
        return list
            ?.let(::types)
            .orEmpty()
            .map { resolve(it, bindings) }
    }
}

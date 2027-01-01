package me.kevinlot.lite.rust.types

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import me.kevinlot.lite.core.LiteChain
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RS_EXPRS
import me.kevinlot.lite.rust.psi.RS_STMTS
import me.kevinlot.lite.rust.psi.RS_TYPES
import me.kevinlot.lite.rust.psi.RsFieldLookup
import me.kevinlot.lite.rust.psi.RsMethodCall
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPatBinding
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.RsStructLiteralField
import me.kevinlot.lite.rust.psi.ancestor
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.children
import me.kevinlot.lite.rust.psi.elementType
import me.kevinlot.lite.rust.psi.isAny
import me.kevinlot.lite.rust.psi.selfParameter
import me.kevinlot.lite.rust.psi.traitPath
import me.kevinlot.lite.rust.resolve.ModuleTree
import me.kevinlot.lite.rust.resolve.NameResolver
import me.kevinlot.lite.rust.resolve.Ns
import me.kevinlot.lite.rust.resolve.RsBounds
import me.kevinlot.lite.rust.resolve.RsItemNameIndex

/** Reads the type of the code: of a type that it writes, and of an expression. */
object RsTypes {
    private const val MAX_GUESSES = 20

    private val ALIAS_GUARD = RecursionGuard(maxRuns = 1_000)
    private val CHAIN = LiteChain { it.child(RS_EXPRS).takeIf { _ -> it.isAny(LINKS) } }
    private val DEFAULT_GUARD = RecursionGuard(maxDepth = 8, maxRuns = 1_000)
    private val GENERICS = TokenSet.create(E.CONST_PARAMETER, E.TYPE_PARAMETER)
    private val LINKS = TokenSet.create(
        E.CALL_EXPR,
        E.CAST_EXPR,
        E.DOT_EXPR,
        E.EXPR,
        E.INDEX_EXPR,
        E.PAREN_EXPR,
        E.TRY_EXPR,
        E.UNARY_EXPR,
    )
    private val OPERATORS = mapOf(
        "%" to "Rem",
        "&" to "BitAnd",
        "*" to "Mul",
        "+" to "Add",
        "-" to "Sub",
        "/" to "Div",
        "^" to "BitXor",
        "|" to "BitOr",
    )
    private val PRIMITIVES = setOf(
        "bool",
        "char",
        "f128",
        "f16",
        "f32",
        "f64",
        "i128",
        "i16",
        "i32",
        "i64",
        "i8",
        "isize",
        "str",
        "u128",
        "u16",
        "u32",
        "u64",
        "u8",
        "usize",
    )
    private val PROJECTION_GUARD = RecursionGuard(maxDepth = 48, maxRuns = 5_000)
    private val RANGES = mapOf<IElementType, String>(
        T.op("..") to "Range",
        T.op("..=") to "RangeInclusive",
    )
    private val TYPE_KEY = Key.create<CachedValue<RsType>>("lite.rs.exprType")
    private val UNIT = RsType.Tuple(emptyList())
    private val WRITTEN_KEY = Key.create<CachedValue<RsType>>("lite.rs.writtenType")

    /**
     * What `<A, B>` after the name [node] gives to the type parameters of [owner]. A constant has a place too, and the
     * `N` of `Grid<N, A>` looks like a type.
     */
    fun arguments(
        owner: PsiElement,
        node: PsiElement,
        given: TypeBindings<RsType> = TypeBindings(),
    ): List<RsType> {
        val parameters = owner
            .child(E.TYPE_PARAMETER_LIST)
            ?.children(GENERICS)
            .orEmpty()
        return node
            .child(E.TYPE_ARGUMENT_LIST)
            ?.children(TokenSet.orSet(RS_EXPRS, RS_TYPES))
            .orEmpty()
            .zip(parameters)
            .filter { (_, parameter) -> parameter.isA(E.TYPE_PARAMETER) }
            .map { (argument, _) -> written(argument, given) }
    }

    /** What [owner], a type parameter, a trait or an associated type, must have. */
    fun bounds(
        owner: PsiElement,
        given: TypeBindings<RsType> = TypeBindings(),
    ): List<RsType> {
        return RsBounds
            .of(owner)
            .mapNotNull { bound(it, given) }
    }

    /** The struct, enum or union [item], with what [given] has for its type parameters. */
    fun item(
        item: RsNamedElement,
        given: TypeBindings<RsType>,
    ): RsType {
        return RsType.limited(RsType.Adt(
            item,
            parameters(item).map { given[it] ?: RsType.Param(it) },
        ))
    }

    /** The struct, or the enum of the variant, that a value of [target] has as its type. */
    fun itemOf(target: PsiElement): RsNamedElement? {
        return when (target.elementType) {
            E.ENUM_ITEM,
            E.STRUCT_ITEM -> target as RsNamedElement
            E.ENUM_VARIANT -> target.ancestor(E.ENUM_ITEM) as RsNamedElement?
            else -> null
        }
    }

    /** The type that [path] names, or the one of the variant or the struct that it names as a value. */
    fun named(path: RsPath): RsType {
        val target = NameResolver
            .resolvePath(path)
            .firstOrNull()
        if (target.isA(E.ENUM_VARIANT)) {
            val item = itemOf(target ?: return RsType.Unknown) ?: return RsType.Unknown
            // `Option::<A>::None`, or `None::<A>`
            val arguments = listOfNotNull(path, path.qualifier)
                .map { arguments(item, it) }
                .firstOrNull { it.isNotEmpty() }
                .orEmpty()
            val qualified = path
                .qualifier
                ?.takeIf { arguments.isEmpty() }
                ?.let { ofPath(it, TypeBindings()) } as? RsType.Adt
            return qualified?.takeIf { it.item == item } ?: adt(item, arguments, isWritten = false)
        }
        return ofPath(path, TypeBindings())
    }

    /** The type of [expression], one of [RS_EXPRS]. */
    fun of(expression: PsiElement?): RsType {
        expression ?: return RsType.Unknown
        return CHAIN.read(
            expression,
        ) { each -> ModuleTree.cachedNonRecursive(
            each,
            TYPE_KEY,
            RsType.Unknown,
        ) { RsType.limited(infer(each)) } }
    }

    /** The type of the expression child (one of [RS_EXPRS]) of [owner]. */
    fun ofChild(owner: PsiElement?): RsType {
        return of(owner?.child(RS_EXPRS))
    }

    /** The type parameters that [owner] declares. */
    fun parameters(owner: PsiElement): List<PsiElement> {
        return owner
            .child(E.TYPE_PARAMETER_LIST)
            ?.children(E.TYPE_PARAMETER)
            .orEmpty()
    }

    /** `A` of `A::b` and of `<A as B>::c`; null when it is not a type. */
    fun qualifier(path: RsPath): RsType? {
        path
            .child(E.TYPE_QUAL)
            ?.let { return writtenIn(it) }
        return path
            .qualifier
            ?.let { ofPath(it, TypeBindings()) }
            ?.takeIf { it.isKnown }
    }

    fun resolveField(lookup: RsFieldLookup): List<PsiElement> {
        val name = lookup.nameElement?.text ?: return emptyList()
        val receiver = ofChild(lookup.parent?.takeIf { it.isA(E.DOT_EXPR) })
        return receiver
            .derefs
            .filterIsInstance<RsType.Adt>()
            .firstNotNullOfOrNull { type ->
                NameResolver
                    .fieldsOf(type.item)
                    .filter { NameResolver.fieldName(it) == name }
                    .takeIf { it.isNotEmpty() }
            }
            .orEmpty()
    }

    fun resolveMethod(call: RsMethodCall): List<PsiElement> {
        val name = call.nameElement?.text ?: return emptyList()
        val receiver = ofChild(call.parent?.takeIf { it.isA(E.DOT_EXPR) })
        val found = RsCalls.methods(receiver, name, call)
        if (found.isNotEmpty()) return found
            .map { it.declaration }
            .distinct()
        // Unknown receiver: every method with that name (Ctrl+Click shows a chooser). For a known one, the code of a
        // macro has the `impl` of a trait: the methods of the traits.
        val last = receiver
            .derefs
            .last()
        return RsItemNameIndex
            .find(call, name)
            .filter { it.isA(E.FUNCTION) && it.selfParameter != null }
            .filter { !last.isKnown || last is RsType.Param || it.parent?.parent.isA(E.TRAIT_ITEM) }
            .take(MAX_GUESSES)
    }

    /** The type of `self`, `&self` or `self: A`, where [given] can have the type `Self`. */
    fun self(
        parameter: PsiElement,
        given: TypeBindings<RsType> = TypeBindings(),
    ): RsType {
        if (parameter.child(RS_TYPES) != null) return writtenIn(parameter, given)
        val type = selfType(parameter, given)
        return if (parameter.child(T.AND) == null) type else RsType.Ref(type)
    }

    /** The trait that [path] names for the type [self], with its arguments. A missing one has its default. */
    fun trait(
        path: RsPath,
        given: TypeBindings<RsType>,
        self: RsType = RsType.Unknown,
    ): RsType.Trait? {
        val item = NameResolver
            .resolvePath(path)
            .firstOrNull { it.isA(E.TRAIT_ITEM) }
            ?: return null
        val list = path.child(E.TYPE_ARGUMENT_LIST)
        val arguments = TypeBindings.of(
            parameters(item),
            arguments(item, path, given),
        )
        // `Sub` is `Sub<Self>`
        val all = filled(
            parameters(item),
            arguments + TypeBindings(mapOf(item to self)),
        ).known()
        val aliases = list
            ?.children(E.ASSOC_TYPE_BINDING)
            .orEmpty()
            .mapNotNull { binding ->
                val name = (binding.child(E.PATH) as RsPath?)?.referenceName ?: return@mapNotNull null
                alias(item, name)?.let { it to boundTo(binding, given) }
            }
            .toMap()
        return RsType.Trait(
            item,
            TypeBindings(all.types - item) + arguments + TypeBindings(aliases),
        )
    }

    /** The type that [node], one of [RS_TYPES], writes. */
    fun written(
        node: PsiElement?,
        given: TypeBindings<RsType> = TypeBindings(),
    ): RsType {
        node ?: return RsType.Unknown
        if (given.types.isNotEmpty()) return RsType.limited(read(node, given))
        return ModuleTree.cachedNonRecursive(
            node,
            WRITTEN_KEY,
            RsType.Unknown,
        ) { RsType.limited(read(node, given)) }
    }

    /** The type that the type child (one of [RS_TYPES]) of [owner] writes. */
    fun writtenIn(
        owner: PsiElement?,
        given: TypeBindings<RsType> = TypeBindings(),
    ): RsType {
        return written(owner?.child(RS_TYPES), given)
    }

    /** [item] with its [arguments]. A missing one has its default in a type that the code writes. */
    private fun adt(
        item: RsNamedElement,
        arguments: List<RsType>,
        isWritten: Boolean,
    ): RsType {
        val parameters = parameters(item)
        val given = TypeBindings.of(parameters, arguments)
        val all = if (isWritten) filled(parameters, given) else given
        return RsType.Adt(
            item,
            parameters.map { all[it] ?: RsType.Unknown },
        )
    }

    /** The associated type [name] that [trait] or one of its supertraits declares. */
    private fun alias(
        trait: PsiElement,
        name: String,
    ): PsiElement? {
        val seen = mutableSetOf(trait)
        var traits = listOf(trait)
        while (traits.isNotEmpty()) {
            traits
                .firstNotNullOfOrNull { RsType.Trait(it, TypeBindings()).alias(name) }
                ?.let { return it }
            traits = traits
                .flatMap(RsBounds::traits)
                .filter(seen::add)
        }
        return null
    }

    /** What an operator gives: a `bool`, a range, or the `Output` of the trait of the operator. */
    private fun binary(
        expression: PsiElement,
        operator: PsiElement,
    ): RsType {
        val operands = expression.children(RS_EXPRS)
        val isDouble = operator
            .nextSibling
            ?.elementType == operator.elementType
        return when (operator.elementType) {
            T.op("!="),
            T.op("==") -> RsType.Prim("bool")
            T.op(".."),
            T.op("..=") -> range(expression, operator)
            T.AND,
            T.OR -> if (isDouble) RsType.Prim("bool") else operation(operator.text, operands)
            T.GT,
            T.LT -> if (isDouble) of(operands.firstOrNull()) else RsType.Prim("bool")
            else -> if (operator.text in OPERATORS) operation(operator.text, operands) else UNIT
        }
    }

    /** The value of a block: its last expression, when it has no `;`. */
    private fun block(block: PsiElement?): RsType {
        block ?: return RsType.Unknown
        val last = block
            .children
            .lastOrNull { it.isAny(RS_STMTS) }
            ?: return UNIT
        if (!last.isA(E.EXPR_STMT)) return UNIT
        val type = ofChild(last)
        val isValue = last.lastChild?.elementType != T.SEMI
        return if (isValue || type == RsType.Never) type else UNIT
    }

    private fun bound(
        bound: PsiElement,
        given: TypeBindings<RsType>,
    ): RsType? {
        val path = bound.traitPath ?: return null
        val parameters = path.child(E.VALUE_PARAMETER_LIST) ?: return trait(path, given)
        return function(
            parameters,
            path.child(E.RET_TYPE),
            given,
        )
    }

    /** `A` of `Item = A`, or `impl A` for `Item: A`. */
    private fun boundTo(
        binding: PsiElement,
        given: TypeBindings<RsType>,
    ): RsType {
        if (binding.child(RS_TYPES) != null) return writtenIn(binding, given)
        val bounds = RsBounds
            .ofType(binding)
            .mapNotNull { bound(it, given) }
        return if (bounds.isEmpty()) RsType.Unknown else RsType.Traits(bounds)
    }

    /** The type that [branches] have: one can tell `A` of `Result<A, B>`, and another one `B`. */
    private fun branches(branches: Sequence<RsType>): RsType {
        var found: RsType = RsType.Never
        for (type in branches) {
            found = found.completedBy(type)
            if (found.isComplete && found != RsType.Never) break
        }
        return RsType.limited(found)
    }

    private fun closure(closure: PsiElement): RsType {
        val parameters = closure
            .child(E.VALUE_PARAMETER_LIST)
            ?.children(E.VALUE_PARAMETER)
            .orEmpty()
            .map(RsPatterns::parameter)
        val written = closure.child(E.RET_TYPE)
        return RsType.Function(
            parameters,
            if (written == null) returned(closure, ofChild(closure)) else writtenIn(written),
        )
    }

    /** The type of the elements between the brackets of [list]. */
    private fun elements(list: PsiElement?): RsType {
        val values = list
            ?.children(RS_EXPRS)
            .orEmpty()
        // the `2` of `[a; 2]` is not an element
        if (values.isEmpty() || list?.child(T.SEMI) != null) return of(values.firstOrNull())
        return branches(values.asSequence().map(::of))
    }

    /** [given], with the default of each one of [parameters] that it does not have. One can name the ones before. */
    private fun filled(
        parameters: List<PsiElement>,
        given: TypeBindings<RsType>,
    ): TypeBindings<RsType> {
        return parameters
            .filter { given[it] == null && it.child(RS_TYPES) != null }
            .fold(
                given,
            ) { known, parameter ->
                val default = DEFAULT_GUARD.run(
                    RsType.Unknown,
                ) { writtenIn(parameter, known) }
                known + TypeBindings(mapOf(parameter to default))
            }
    }

    private fun function(
        parameters: PsiElement,
        result: PsiElement?,
        given: TypeBindings<RsType>,
    ): RsType {
        return RsType.Function(
            parameters
                .children(E.VALUE_PARAMETER)
                .map { writtenIn(it, given) },
            result?.let { writtenIn(it, given) } ?: UNIT,
        )
    }

    private fun index(expression: PsiElement): RsType {
        val (indexed, index) = expression
            .children(RS_EXPRS)
            .takeIf { it.size == 2 }
            ?: return RsType.Unknown
        val isRange = RANGES.keys.any { index.child(it) != null } || (of(index) as? RsType.Adt)
            ?.item
            ?.name
            ?.startsWith("Range") == true
        return of(indexed)
            .derefs
            .firstNotNullOfOrNull { type ->
                when {
                    type is RsType.Slice -> if (isRange) type else type.element
                    type is RsType.Prim && type.name == "str" -> type
                    else -> output(type, "Index", index)?.takeIf { it.isKnown }
                }
            }
            ?: RsType.Unknown
    }

    private fun infer(expression: PsiElement): RsType {
        return when (expression.elementType) {
            E.ARRAY_EXPR -> RsType.Slice(elements(expression))
            E.BLOCK_EXPR -> {
                val label = expression
                    .child(T.LIFETIME)
                    ?.text
                // a `break` without the label is for a loop around
                val breaks = jumps(
                    expression.takeIf { label != null },
                    T.kw("break"),
                    label,
                    isInner = true,
                )
                val type = branches(sequenceOf(block(expression.child(E.BLOCK))) + breaks.map(::ofChild))
                val word = expression
                    .child(T.SOFT_KEYWORD)
                    ?.text
                when (word) {
                    "async" -> RsType.Future(returned(expression, type))
                    null -> type
                    else -> RsType.Unknown
                }
            }
            E.CALL_EXPR -> RsCalls.result(expression)
            E.CAST_EXPR -> writtenIn(expression)
            E.DOT_EXPR -> member(expression)
            E.EXPR -> other(expression)
            E.FOR_EXPR,
            E.UNIT_EXPR,
            E.WHILE_EXPR -> UNIT
            E.IF_EXPR -> {
                val blocks = expression.children(TokenSet.create(E.BLOCK, E.IF_EXPR))
                branches(blocks.asSequence().map { if (it.isA(E.BLOCK)) block(it) else of(it) })
            }
            E.INDEX_EXPR -> index(expression)
            E.LAMBDA_EXPR -> closure(expression)
            E.LET_EXPR -> RsType.Prim("bool")
            E.LIT_EXPR -> literal(expression)
            E.MACRO_EXPR -> macro(expression)
            E.MATCH_EXPR -> {
                val arms = expression
                    .child(E.MATCH_BODY)
                    ?.children(E.MATCH_ARM)
                    .orEmpty()
                branches(arms.asSequence().map(::ofChild))
            }
            E.PAREN_EXPR -> ofChild(expression)
            E.PATH_EXPR -> (expression.child(E.PATH) as RsPath?)?.let(::value) ?: RsType.Unknown
            E.STRUCT_LITERAL -> struct(expression)
            E.TRY_EXPR -> tried(ofChild(expression))
            E.TUPLE_EXPR -> RsType.Tuple(expression.children(RS_EXPRS).map(::of))
            E.UNARY_EXPR -> {
                val operand = ofChild(expression)
                when (expression.firstChild?.elementType) {
                    T.AND -> RsType.Ref(operand)
                    T.STAR -> operand.dereferenced() ?: RsType.Unknown
                    else -> operand
                }
            }
            else -> RsType.Unknown
        }
    }

    /**
     * The `break` or `return` ([keyword]) in [node], without the ones of a closure, a function or an `async` block in
     * it. A `break` in an inner loop must have the [label].
     */
    private fun jumps(
        node: PsiElement?,
        keyword: IElementType,
        label: String? = null,
        isInner: Boolean = false,
    ): Sequence<PsiElement> {
        return node
            ?.children
            .orEmpty()
            .asSequence()
            .flatMap { child ->
                val isLoop = child.isA(E.FOR_EXPR) || child.isA(E.WHILE_EXPR) || child.child(T.kw("loop")) != null
                val isAsync = child
                    .takeIf { it.isA(E.BLOCK_EXPR) }
                    ?.child(T.SOFT_KEYWORD)
                    ?.text == "async"
                when {
                    child.isA(E.EXPR) && child.firstChild.isA(keyword) -> {
                        val target = child
                            .child(T.LIFETIME)
                            ?.text
                        val isWanted = when {
                            keyword == T.kw("return") -> true
                            target == null -> !isInner
                            else -> target == label
                        }
                        if (isWanted) sequenceOf(child) else emptySequence()
                    }
                    child.isA(E.FUNCTION) || child.isA(E.LAMBDA_EXPR) || isAsync -> emptySequence()
                    else -> jumps(child, keyword, label, isInner || isLoop)
                }
            }
    }

    private fun literal(literal: PsiElement): RsType {
        val text = literal.text
        // the `f32` of `0x1f32` is a part of the number
        val suffix = PRIMITIVES.firstOrNull {
            it != "str" && text.endsWith(it) && !(text.startsWith("0x") && it.startsWith("f"))
        }
        return when (literal.firstChild?.elementType) {
            T.BOOLEAN -> RsType.Prim("bool")
            T.BYTE -> RsType.Prim("u8")
            T.BYTE_STRING -> if (text.startsWith("b")) RsType.Ref(RsType.Slice(RsType.Prim("u8"))) else RsType.Unknown
            T.CHARACTER -> RsType.Prim("char")
            T.FLOAT -> RsType.Prim(suffix ?: "f64")
            T.INTEGER -> RsType.Prim(suffix ?: "i32")
            T.STRING -> RsType.Ref(RsType.Prim("str"))
            else -> RsType.Unknown
        }
    }

    private fun macro(expression: PsiElement): RsType {
        val call = expression.child(E.MACRO_CALL) ?: return RsType.Unknown
        return when ((call.child(E.PATH) as RsPath?)?.referenceName) {
            "format" -> std("String", call)
            "matches" -> RsType.Prim("bool")
            "panic",
            "todo",
            "unimplemented",
            "unreachable" -> RsType.Never
            "vec" -> std(
                "Vec",
                call,
                elements(call.child(E.VEC_MACRO_ARGUMENT)),
            )
            else -> RsType.Unknown
        }
    }

    /** `a.b`, `a.0`, `a.b()` or `a.await` */
    private fun member(expression: PsiElement): RsType {
        val receiver = ofChild(expression)
        (expression.child(E.METHOD_CALL) as RsMethodCall?)
            ?.let { return RsCalls.result(it, receiver) }
        val name = (expression.child(E.FIELD_LOOKUP) as RsFieldLookup?)
            ?.nameElement
            ?.text
            ?: return RsType.Unknown
        if (name == "await") return receiver.associated("Future", "Output")
            ?: receiver.associated("IntoFuture", "Output")
            ?: RsType.Unknown
        return receiver
            .derefs
            .firstNotNullOfOrNull { type ->
                if (type is RsType.Tuple) return@firstNotNullOfOrNull name
                    .toIntOrNull()
                    ?.let(type.items::getOrNull)
                type
                    .field(name)
                    ?.let { writtenIn(it.declaration, it.bindings) }
            }
            ?: RsType.Unknown
    }

    private fun ofPath(
        path: RsPath,
        given: TypeBindings<RsType>,
    ): RsType {
        val name = path.referenceName ?: return RsType.Unknown
        if (path.child(T.kw("Self")) != null) return selfType(path, given)
        val targets = NameResolver.resolvePath(path)
        val target = targets.firstOrNull()
        val qualifier = path.qualifier
        // A name of one segment is a primitive type before a module with this name (`mod str` in alloc).
        val isPrimitive = qualifier == null
            && name in PRIMITIVES
            && (target == null || ModuleTree.isModule(target) || target.isA(E.MOD_DECL_ITEM))
        if (isPrimitive) return RsType.Prim(name)
        val isAssociated = target?.isA(E.TYPE_ALIAS) == true && target.parent.isA(E.MEMBERS)
        if (isAssociated || qualifier?.child(T.kw("Self")) != null) return PROJECTION_GUARD.run(
            RsType.Unknown,
        ) { projection(path, targets, given) }
        return when (target?.elementType) {
            E.ENUM_ITEM,
            E.STRUCT_ITEM -> adt(
                target as RsNamedElement,
                arguments(target, path, given),
                isWritten = path.parent.isA(E.PATH_TYPE),
            )
            E.TRAIT_ITEM -> trait(path, given)?.let { RsType.Traits(listOf(it)) } ?: RsType.Unknown
            E.TYPE_ALIAS -> {
                val parameters = parameters(target)
                val arguments = TypeBindings.of(
                    parameters,
                    arguments(target, path, given),
                )
                ALIAS_GUARD.run(
                    RsType.Unknown,
                ) { writtenIn(
                    target,
                    RsCalls.closed(
                        parameters,
                        filled(parameters, arguments),
                    ),
                ) }
            }
            E.TYPE_PARAMETER -> given[target] ?: RsType.Param(target)
            else -> RsType.Unknown
        }
    }

    /** `a + b`, by the trait of the operator. The code of a macro implements it for the numbers. */
    private fun operation(
        operator: String,
        operands: List<PsiElement>,
    ): RsType {
        val types = operands.map(::of)
        val numbers = types.map { type ->
            generateSequence(type) { (it as? RsType.Ref)?.inner }
                .last()
                .takeIf { it is RsType.Prim && it.name != "str" }
        }
        if (numbers.size == 2 && numbers.all { it != null }) {
            // `1 + a`: the other operand gives the type of a number without one
            return numbers
                .withIndex()
                .firstOrNull { !operands[it.index].isA(E.LIT_EXPR) }
                ?.value
                ?: numbers.firstNotNullOf { it }
        }
        return output(
            types.firstOrNull() ?: return RsType.Unknown,
            OPERATORS.getValue(operator),
            operands.getOrNull(1),
        ) ?: RsType.Unknown
    }

    /** What has the common node `EXPR`: an operator, a jump or a `loop`. */
    private fun other(expression: PsiElement): RsType {
        val tokens = generateSequence(expression.firstChild) { it.nextSibling }
        val label = expression
            .child(T.LIFETIME)
            ?.text
        val first = tokens.firstOrNull { !it.isA(T.LIFETIME) && !it.isA(T.COLON) && it.text.isNotBlank() }
        return when (first?.elementType) {
            T.kw("break"),
            T.kw("continue"),
            T.kw("return") -> RsType.Never
            T.kw("loop") -> {
                val values = jumps(
                    expression.child(E.BLOCK),
                    T.kw("break"),
                    label,
                )
                branches(values.map { if (it.child(RS_EXPRS) == null) UNIT else ofChild(it) })
            }
            else -> {
                val operator = tokens.firstOrNull { it.elementType in T.OPERATOR_SET } ?: return RsType.Unknown
                binary(expression, operator)
            }
        }
    }

    /** The `Output` of the operator [trait] of [type] with [operand]; null when the code does not tell it. */
    private fun output(
        type: RsType,
        trait: String,
        operand: PsiElement?,
    ): RsType? {
        val given = type
            .impls(operand ?: return type.associated(trait, "Output"))
            .filter { it.traitName == trait }
            .mapNotNull { it.traitFor(type) }
        if (given.isEmpty()) return type.associated(trait, "Output")
        val actual = of(operand)
        // the `2` of `a * 2` can be each number
        val isNumber = operand.isA(E.LIT_EXPR) && actual is RsType.Prim
        // `Instant - Instant` and `Instant - Duration` have two results; a `&String` can be the `&str` of the trait
        return given
            .filter { each ->
                val wanted = parameters(each.item)
                    .firstOrNull()
                    ?.let { each.bindings[it] }
                wanted == null || wanted.admits(actual) || (isNumber && wanted is RsType.Prim)
            }
            .ifEmpty { given }
            .mapNotNull { it.value("Output") }
            .distinct()
            .singleOrNull()
    }

    /** `A::Item`, `Self::Item` or `<A as B>::Item`, where [path] can name each one of [targets]. */
    private fun projection(
        path: RsPath,
        targets: List<PsiElement>,
        given: TypeBindings<RsType>,
    ): RsType {
        val name = path.referenceName ?: return RsType.Unknown
        val isSelf = path
            .qualifier
            ?.child(T.kw("Self")) != null
        val around = path
            .takeIf { isSelf }
            ?.ancestor(E.IMPL_ITEM, E.TRAIT_ITEM)
        if (around.isA(E.IMPL_ITEM)) around
            ?.let { NameResolver.traitMembers(it, name) }
            ?.firstOrNull { it.isA(E.TYPE_ALIAS) }
            ?.let { return writtenIn(it, given) }
        val type = path
            .child(E.TYPE_QUAL)
            ?.let { writtenIn(it, given) }
            ?: path.qualifier?.let { ofPath(it, given) }
            ?: return RsType.Unknown
        val aliases = targets + listOfNotNull(around
            ?.takeIf { it.isA(E.TRAIT_ITEM) }
            ?.let { alias(it, name) })
        return aliases
            .filter { it.isA(E.TYPE_ALIAS) }
            .firstNotNullOfOrNull { alias ->
                val owner = alias.parent?.parent ?: return@firstNotNullOfOrNull null
                if (owner.isA(E.IMPL_ITEM)) return@firstNotNullOfOrNull RsImpl(owner)
                    .takeIf { it.self.admits(type) }
                    ?.associated(name, type)
                    ?.takeIf { it.isKnown }
                given[alias]
                    ?: type.implemented(wanted(path, owner, given))?.bindings?.get(alias)
                    ?: RsType.Param(alias).takeIf { type is RsType.Param }
            }
            ?: RsType.Unknown
    }

    private fun range(
        expression: PsiElement,
        operator: PsiElement,
    ): RsType {
        val limits = expression.children(RS_EXPRS)
        val isOpenStart = limits
            .firstOrNull()
            ?.let { it.textOffset > operator.textOffset } != false
        val name = when {
            limits.isEmpty() -> "RangeFull"
            isOpenStart -> if (operator.isA(T.op("..="))) "RangeToInclusive" else "RangeTo"
            limits.size == 1 -> "RangeFrom"
            else -> RANGES.getValue(operator.elementType ?: T.op(".."))
        }
        // `0..a`: the other limit gives the type of a number without one
        val limit = limits.firstOrNull { !it.isA(E.LIT_EXPR) } ?: limits.firstOrNull()
        return ModuleTree
            .crateRoot(expression)
            ?.let { ModuleTree.externCrate(it, "core") }
            ?.let { NameResolver.moduleScope(it, "ops", setOf(Ns.TYPES)) }
            .orEmpty()
            .flatMap { NameResolver.moduleScope(it, name, setOf(Ns.TYPES)) }
            .firstNotNullOfOrNull { itemOf(it) }
            ?.let { adt(it, listOf(of(limit)), isWritten = false) }
            ?: RsType.Unknown
    }

    private fun read(
        node: PsiElement,
        given: TypeBindings<RsType>,
    ): RsType {
        return when (node.elementType) {
            E.ARRAY_TYPE -> RsType.Slice(writtenIn(node, given))
            E.PAREN_TYPE -> writtenIn(node, given)
            E.PATH_TYPE -> (node.child(E.PATH) as RsPath?)?.let { ofPath(it, given) } ?: RsType.Unknown
            E.REF_LIKE_TYPE -> RsType.Ref(writtenIn(node, given))
            E.TRAIT_TYPE -> RsType.Traits(RsBounds.ofType(node).mapNotNull { bound(it, given) })
            E.TUPLE_TYPE -> RsType.Tuple(node.children(RS_TYPES).map { written(it, given) })
            E.TYPE -> {
                val parameters = node.child(E.VALUE_PARAMETER_LIST)
                when {
                    parameters != null -> function(
                        parameters,
                        node.child(E.RET_TYPE),
                        given,
                    )
                    node.firstChild.isA(T.EXCLAMATION) -> RsType.Never
                    else -> RsType.Unknown
                }
            }
            E.UNIT_TYPE -> UNIT
            else -> RsType.Unknown
        }
    }

    /** What [node], a closure or an `async` block, gives: its [value], or the one of a `return` in it. */
    private fun returned(
        node: PsiElement,
        value: RsType,
    ): RsType {
        return branches(sequenceOf(value) + jumps(node, T.kw("return")).map(::ofChild))
    }

    /** `Self` at [place]: [given] has it in a trait, as what the trait itself stands for. */
    private fun selfType(
        place: PsiElement,
        given: TypeBindings<RsType>,
    ): RsType {
        val owner = place.ancestor(
            E.ENUM_ITEM,
            E.IMPL_ITEM,
            E.STRUCT_ITEM,
            E.TRAIT_ITEM,
        ) ?: return RsType.Unknown
        return when (owner.elementType) {
            E.IMPL_ITEM -> writtenIn(owner, given)
            E.TRAIT_ITEM -> given[owner] ?: RsType.Param(owner)
            else -> item(owner as RsNamedElement, given)
        }
    }

    /** The value of `a` in `A { a }`. */
    private fun shorthand(field: RsStructLiteralField): RsType {
        val name = field.nameElement?.text ?: return RsType.Unknown
        return NameResolver
            .lexical(name, setOf(Ns.VALUES), field)
            .firstOrNull()
            ?.let { valueOf(it, null) }
            ?: RsType.Unknown
    }

    /** The type [name] of the standard library, which the code at [place] has without an import. */
    private fun std(
        name: String,
        place: PsiElement,
        vararg arguments: RsType,
    ): RsType {
        return NameResolver
            .lexical(name, setOf(Ns.TYPES), place)
            .firstNotNullOfOrNull { itemOf(it) }
            ?.let { adt(
                it,
                arguments.toList(),
                isWritten = false,
            ) }
            ?: RsType.Unknown
    }

    /** `A { b: c }`: the fields give the type arguments that the path does not have. */
    private fun struct(literal: PsiElement): RsType {
        val path = literal.child(E.PATH) as RsPath? ?: return RsType.Unknown
        val type = named(path) as? RsType.Adt ?: return RsType.Unknown
        if (type.isComplete) return type
        val parameters = parameters(type.item)
        val found = literal
            .children(E.STRUCT_LITERAL_FIELD)
            .filterIsInstance<RsStructLiteralField>()
            .fold(
                type.bindings.known(),
            ) { found, field ->
                val declaration = NameResolver
                    .resolveStructLiteralField(field)
                    .firstOrNull()
                val value = field
                    .child(RS_EXPRS)
                    ?.let(::of)
                    ?: shorthand(field)
                writtenIn(declaration, found).match(value) + found
            }
        return item(
            type.item,
            RsCalls.closed(parameters, found),
        )
    }

    /** What `?` gives: `A` of `Option<A>` or of `Result<A, B>`. */
    private fun tried(type: RsType): RsType {
        val adt = type as? RsType.Adt ?: return RsType.Unknown
        if (adt.item.name != "Option" && adt.item.name != "Result") return adt.associated(
            "Try",
            "Output",
        ) ?: RsType.Unknown
        return adt
            .arguments
            .firstOrNull()
            ?: RsType.Unknown
    }

    /** The type of the value that [path] names. */
    private fun value(path: RsPath): RsType {
        return NameResolver
            .resolvePath(path)
            .firstOrNull()
            ?.let { valueOf(it, path) }
            ?: RsType.Unknown
    }

    private fun valueOf(
        target: PsiElement,
        path: RsPath?,
    ): RsType {
        return when (target.elementType) {
            E.CONSTANT,
            E.CONST_PARAMETER -> writtenIn(target)
            E.ENUM_VARIANT,
            E.FUNCTION,
            E.STRUCT_ITEM -> {
                path ?: return RsType.Unknown
                RsCalls
                    .signature(path)
                    ?.function()
                    ?: named(path).takeIf { it is RsType.Adt }
                    ?: RsType.Unknown
            }
            E.PAT_BINDING -> RsPatterns.of(target as RsPatBinding)
            E.SELF_PARAMETER -> self(target)
            else -> RsType.Unknown
        }
    }

    /** The [trait] that the associated type [path] comes from: `B<C>` for `A::Item` of `A: B<C>`. */
    private fun wanted(
        path: RsPath,
        trait: PsiElement,
        given: TypeBindings<RsType>,
    ): RsType.Trait {
        val written = path
            .child(E.TYPE_QUAL)
            ?.traitPath
            ?.let { trait(it, given) }
        val parameter = path
            .qualifier
            ?.let(NameResolver::resolvePath)
            ?.firstOrNull { it.isA(E.TYPE_PARAMETER) }
        return written
            ?: parameter
                ?.let { bounds(it, given) }
                ?.firstNotNullOfOrNull { bound -> (bound as? RsType.Trait)?.takeIf { it.item == trait } }
            ?: RsType.Trait(trait, TypeBindings())
    }
}

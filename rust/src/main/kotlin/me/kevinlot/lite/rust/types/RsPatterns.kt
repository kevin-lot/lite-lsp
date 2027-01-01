package me.kevinlot.lite.rust.types

import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RS_EXPRS
import me.kevinlot.lite.rust.psi.RS_PATS
import me.kevinlot.lite.rust.psi.RS_TYPES
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPatBinding
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.children
import me.kevinlot.lite.rust.psi.elementType
import me.kevinlot.lite.rust.resolve.NameResolver

/** Patterns: the type of each name that `let`, `match`, `for` or a parameter declares. */
object RsPatterns {
    private val GUARD = RecursionGuard()

    /** The type of the name [binding]. */
    fun of(binding: RsPatBinding): RsType {
        val holder = binding.parent ?: return RsType.Unknown
        val type = if (holder.isA(E.PAT_STRUCT)) {
            field(holder, binding.name.orEmpty())
        } else {
            matched(holder)
        }
        val isRef = binding
            .bindingMode
            ?.child(T.kw("ref")) != null
        return if (isRef) RsType.Ref(type) else type
    }

    /** The type of [parameter]: the written one, else the one that the place of its closure gives. */
    fun parameter(parameter: PsiElement): RsType {
        if (parameter.child(RS_TYPES) != null) return RsTypes.writtenIn(parameter)
        val list = parameter.parent ?: return RsType.Unknown
        val closure = list
            .parent
            ?.takeIf { it.isA(E.LAMBDA_EXPR) }
            ?: return RsType.Unknown
        val index = list
            .children(E.VALUE_PARAMETER)
            .indexOf(parameter)
        return RsCalls
            .expected(closure)
            .derefs
            .firstNotNullOfOrNull { it.function() }
            ?.parameters
            ?.getOrNull(index)
            ?: RsType.Unknown
    }

    /** What the alternatives, the brackets or the `&` of [pattern] give to [part], a pattern in it. */
    private fun bracketed(
        pattern: PsiElement,
        part: PsiElement,
    ): RsType {
        val type = matched(pattern)
        val parts = pattern.children(RS_PATS)
        return when (pattern.firstChild?.elementType) {
            T.AND -> type.dereferenced() ?: RsType.Unknown
            T.LBRACK -> {
                val element = inside(
                    type,
                ) { it.derefs.firstNotNullOfOrNull { each -> each as? RsType.Slice }?.element }
                if (isRest(part)) type else element
            }
            T.LPAREN -> {
                // `(a)` is `a`, and `(a,)` a tuple
                if (parts.size == 1 && pattern.child(T.COMMA) == null) return type
                inside(
                    type,
                ) { (it as? RsType.Tuple)?.items?.let { items -> position(parts, part, items) } }
            }
            T.kw("box") -> type.dereferenced() ?: RsType.Unknown
            else -> type
        }
    }

    /** The type of the field [name] of the struct or variant that [pattern] names. */
    private fun field(
        pattern: PsiElement,
        name: String,
    ): RsType {
        return fields(
            pattern,
        ) { fields -> fields.firstOrNull { NameResolver.fieldName(it) == name } }
    }

    /** The type of the field that [choose] gives, in the type that the code matches with [pattern]. */
    private fun fields(
        pattern: PsiElement,
        choose: (List<PsiElement>) -> PsiElement?,
    ): RsType {
        val target = (pattern.child(E.PATH) as RsPath?)
            ?.let { NameResolver.resolvePath(it) }
            ?.firstOrNull()
            ?: return RsType.Unknown
        val named = (RsTypes.itemOf(target) ?: target) as? RsNamedElement
        return inside(
            matched(pattern),
        ) { type ->
            val adt = type
                .derefs
                .firstNotNullOfOrNull { (it as? RsType.Adt)?.takeIf { adt -> adt.item == named } }
            val given = adt
                ?.bindings
                ?: RsCalls.closed(
                    named?.let(RsTypes::parameters).orEmpty(),
                    TypeBindings(),
                )
            choose(NameResolver.fieldsOf(target))?.let { RsTypes.writtenIn(it, given) }
        }
    }

    /** What [read] finds in [type]. Through a reference, the names of a pattern are references too. */
    private fun inside(
        type: RsType,
        read: (RsType) -> RsType?,
    ): RsType {
        val target = type
            .derefs
            .firstOrNull { it !is RsType.Ref }
            ?: RsType.Unknown
        val found = read(target) ?: return RsType.Unknown
        return if (type is RsType.Ref) RsType.Ref(found) else found
    }

    /** `..`, or `a @ ..` */
    private fun isRest(pattern: PsiElement): Boolean {
        val inner = if (pattern.isA(E.PAT_IDENT)) pattern.child(RS_PATS) else pattern
        return inner?.text == ".."
    }

    /** The type of what the code compares with [pattern]. */
    private fun matched(pattern: PsiElement): RsType {
        val holder = pattern.parent ?: return RsType.Unknown
        return GUARD.run(
            RsType.Unknown,
        ) {
            when (holder.elementType) {
                E.FOR_EXPR -> RsTypes.ofChild(holder).elementType() ?: RsType.Unknown
                E.LET_DECL -> {
                    val written = RsTypes.writtenIn(holder)
                    if (written.isComplete) return@run written
                    RsTypes
                        .ofChild(holder)
                        .takeIf { it.isKnown }
                        ?: written
                }
                E.LET_EXPR -> RsTypes.ofChild(holder)
                E.MATCH_ARM -> {
                    val match = holder
                        .parent
                        ?.takeIf { it.isA(E.MACRO_CALL) }
                        ?: holder.parent?.parent
                    RsTypes.of(match?.child(RS_EXPRS))
                }
                E.PAT -> bracketed(holder, pattern)
                E.PAT_IDENT -> matched(holder)
                E.PAT_STRUCT -> {
                    val name = generateSequence(pattern.prevSibling) { it.prevSibling }
                        .firstOrNull { it.isA(T.IDENT) || it.isA(T.INTEGER) }
                    field(holder, name?.text.orEmpty())
                }
                E.PAT_TUPLE_STRUCT -> {
                    val parts = holder.children(RS_PATS)
                    fields(holder) { position(parts, pattern, it) }
                }
                E.VALUE_PARAMETER -> parameter(holder)
                else -> RsType.Unknown
            }
        }
    }

    /** The one of [values] that [part], one of [parts], takes: a `..` before it takes all the others. */
    private fun <T> position(
        parts: List<PsiElement>,
        part: PsiElement,
        values: List<T>,
    ): T? {
        val index = parts.indexOf(part)
        val rest = parts.indexOfFirst(::isRest)
        if (rest in 0..<index) return values.getOrNull(values.size - (parts.size - index))
        return values.getOrNull(index)
    }
}

package me.kevinlot.lite.dart

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TypeHierarchy
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

/** Records and patterns: the fields of a record, and the type of the value a pattern is matched against. */
object DartPatterns {
    /** The name of each field of [record], `$1` for its first positional one. */
    fun fieldNames(record: DartType.Record): List<String> {
        val fields = record.node.childrenOf(E.RECORD_FIELD) + record.node.childrenOf(E.RECORD_TYPE_FIELD)
        val (named, positional) = fields.partition { it.child(T.COLON) != null }
        val typed = record
            .node
            .childrenOf(E.RECORD_TYPE_NAMED_FIELD)
            .mapNotNull { it.lastChild?.text }
        return positional.indices.map { "$${it + 1}" } + named.mapNotNull { it.firstChild?.text } + typed
    }

    /**
     * The type of the value [pattern] is matched against: the value of the declaration, loop, `switch` or `case` it is
     * in.
     */
    fun matched(pattern: PsiElement): DartType {
        val holder = pattern.parent ?: return DartType.Unknown
        val type = when (holder.elementType) {
            E.FOR_IN_PART -> DartTypes.of(holder.lastChild).elementType()
            E.IF_ELEMENT,
            E.IF_STATEMENT -> {
                val condition = holder
                    .children
                    .firstOrNull()
                DartTypes.of(condition)
            }
            E.LIST_PATTERN_ELEMENT -> holder.parent?.let(::matched)?.elementType()
            E.MAP_PATTERN_ENTRY -> holder.parent?.let(::matched)?.asMap()?.arguments?.getOrNull(1)
            E.PATTERN -> matched(holder)
            E.PATTERN_FIELD -> target(holder)?.let { (member, owner) -> DartTypes.declared(member, owner) }
            E.PATTERN_VARIABLE_DECLARATION -> DartTypes.of(holder.lastChild)
            E.SWITCH_CASE,
            E.SWITCH_EXPRESSION_CASE -> {
                val subject = holder
                    .parent
                    ?.children
                    ?.firstOrNull()
                DartTypes.of(subject)
            }
            else -> null
        }
        return type ?: DartType.Unknown
    }

    /** The field [name] of [record], `$1` being its first positional one: its name, else its type or its value. */
    fun recordField(
        record: DartType.Record,
        name: String,
    ): PsiElement? {
        val node = record.node
        val index = name
            .removePrefix("$")
            .toIntOrNull()
            ?.takeIf { name.startsWith("$") }
        if (node.isA(E.RECORD_TYPE)) {
            if (index != null) return node.childrenOf(E.RECORD_TYPE_FIELD).getOrNull(index - 1)?.child(E.TYPE)
            return node
                .childrenOf(E.RECORD_TYPE_NAMED_FIELD)
                .map { it.lastChild }
                .firstOrNull { it?.text == name }
        }
        if (!node.isA(E.RECORD)) return null
        val (named, positional) = node.childrenOf(E.RECORD_FIELD).partition { it.child(T.COLON) != null }
        if (index != null) return positional.getOrNull(index - 1)?.lastChild
        return named
            .map { it.firstChild }
            .firstOrNull { it?.text == name }
    }

    /**
     * What [field] of a record or object pattern reads: `n: var x` and `:n` read `n`, a bare `var x` the next
     * positional field.
     */
    fun target(field: PsiElement): DartMember? {
        val container = field.parent ?: return null
        val named = field.child(T.COLON) != null
        val bound = PsiTreeUtil
            .findChildrenOfType(field, DartName::class.java)
            .firstOrNull { !it.isLabel }
        val name = ((field.firstChild as? DartRef) ?: bound)
            ?.text
            .takeIf { named }
        if (container.isA(E.OBJECT_PATTERN)) {
            return objectType(container)?.let { type -> DartResolver.members(type, name ?: return null).firstOrNull() }
        }
        val record = matched(container) as? DartType.Record ?: return null
        val key = name
            ?: "$${container.childrenOf(E.PATTERN_FIELD).filter { it.child(T.COLON) == null }.indexOf(field) + 1}"
        return recordField(record, key)?.let { DartMember(it, record) }
    }

    /**
     * `Circle(:radius)` matched against a `Shape`: a `Circle`, with the type arguments the value gives when it is one
     * already.
     */
    private fun objectType(pattern: PsiElement): DartType? {
        val named = DartResolver
            .resolveFirst(pattern.firstChild)
            ?.parent
        val declaration = named?.takeIf { it.elementType in DartResolver.CLASSES } ?: return null
        return TypeHierarchy(matched(pattern))
            .types
            .firstOrNull { it.declaration == declaration }
            ?: DartType.Cls(
                declaration,
                DartTypes.arguments(pattern.child(E.TYPE_ARGUMENTS)),
            )
    }
}

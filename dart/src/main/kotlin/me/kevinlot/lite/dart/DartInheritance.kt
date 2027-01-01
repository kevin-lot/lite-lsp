package me.kevinlot.lite.dart

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

class DartImplementationSearcher : LiteImplementationSearcher(
    DartInheritance,
)

class DartOverrideRenameProcessor : LiteOverrideRenameProcessor(
    DartInheritance,
)

/**
 * Supertypes and overrides, both ways: an overriding member to what it overrides, a type or a member to its
 * implementations.
 */
object DartInheritance : LiteHierarchy(
    DartLibraryOracle,
) {
    val CLAUSES = setOf(
        E.INTERFACES,
        E.MIXINS,
        E.MIXIN_APPLICATION,
        E.ON_MIXINS,
        E.SUPERCLASS,
    )
    private val FIELDS = setOf(
        E.VAR_ACCESS_DECLARATION,
        E.VAR_DECLARATION_LIST_PART,
    )

    /** The type whose `extends`, `with`, `implements` or `on` names [user] (not as a type argument of a supertype). */
    override fun inheritorsAt(
        user: PsiElement,
        type: PsiElement,
    ): List<PsiElement> {
        val written = PsiTreeUtil.findFirstParent(user) { it.isA(E.TYPE) } ?: return emptyList()
        val clause = written
            .parent
            ?.takeIf { it.elementType in CLAUSES }
        return listOfNotNull(nameOf(PsiTreeUtil.findFirstParent(
            clause,
        ) { it.elementType in DartResolver.CLASSES }))
    }

    override fun isType(element: PsiElement): Boolean {
        return element is DartName && element.declaration.elementType in DartResolver.CLASSES
    }

    override fun members(
        type: PsiElement,
        member: PsiElement,
    ): List<DartName> {
        if (type !is DartName) return emptyList()
        return DartResolver
            .declaredMembers(type.declaration)
            .filter { ownerOf(it) != null }
    }

    override fun overrides(
        member: PsiElement,
        base: PsiElement,
    ): Boolean {
        if (member !is DartName || base !is DartName) return false
        return member.text == base.text && sameKind(member, base) && sameLibrary(member, base)
    }

    /**
     * The name of the class, mixin, enum or extension type [member] is an instance member of; none for a constructor or
     * a static member.
     */
    override fun ownerOf(member: PsiElement): DartName? {
        if (member !is DartName) return null
        val declaration = member.declaration
        val holder = when (declaration.elementType) {
            E.GETTER_DECLARATION,
            E.METHOD_DECLARATION,
            E.SETTER_DECLARATION -> declaration.parent
            in FIELDS -> declaration.parent?.parent
            else -> null
        }
        val owner = holder
            ?.takeIf { it.isA(E.CLASS_BODY) }
            ?.parent
        if (owner?.elementType !in DartResolver.CLASSES || head(member).child(T.kw("static")) != null) return null
        return nameOf(owner)?.takeIf { it.text != member.text }
    }

    override fun supertypes(type: PsiElement): List<PsiElement> {
        if (type !is DartName) return emptyList()
        return DartType
            .Cls(type.declaration)
            .supertypes()
            .mapNotNull { nameOf(it.declaration) }
    }

    /** The accessor declared beside [member] under its name: the setter of a getter, the getter of a setter. */
    override fun twins(member: PsiElement): List<PsiElement> {
        if (member !is DartName || isMethod(member)) return emptyList()
        val owner = ownerOf(member) ?: return emptyList()
        return members(owner, member).filter { it != member && it.text == member.text && !isMethod(it) }
    }

    /** The node bearing the modifiers of [member]: `a` and `b` of `static final a = 1, b = 2;` share them. */
    private fun head(member: DartName): PsiElement {
        val declaration = member.declaration
        return declaration
            .parent
            ?.child(E.VAR_ACCESS_DECLARATION)
            ?.takeIf { declaration.isA(E.VAR_DECLARATION_LIST_PART) }
            ?: declaration
    }

    private fun isMethod(member: DartName): Boolean {
        return member
            .declaration
            .isA(E.METHOD_DECLARATION)
    }

    private fun nameOf(type: PsiElement?): DartName? {
        return type?.child(E.COMPONENT_NAME) as? DartName
    }

    private fun reads(member: DartName): Boolean {
        return member.declaration.isA(E.GETTER_DECLARATION) || member.declaration.elementType in FIELDS
    }

    /**
     * A method overrides a method (`-a` and `a - b` share a name); a getter or a field what is read, a setter or a
     * non-final field what is written.
     */
    private fun sameKind(
        member: DartName,
        other: DartName,
    ): Boolean {
        val unary = member.text == "-"
            && DartCalls.parameters(member.declaration).size != DartCalls.parameters(other.declaration).size
        if (isMethod(member) || isMethod(other)) return isMethod(member) && isMethod(other) && !unary
        return (reads(member) && reads(other)) || (writes(member) && writes(other))
    }

    /** A name starting with `_` stays inside its library: the same name in another one is another member. */
    private fun sameLibrary(
        member: DartName,
        other: DartName,
    ): Boolean {
        if (!member.text.startsWith("_")) return true
        val libraries = listOf(member, other)
            .map { name -> (name.containingFile as? DartFile)?.let { DartLibraries.library(it).first() } }
        return libraries.first() == libraries.last()
    }

    private fun writes(member: DartName): Boolean {
        if (member.declaration.isA(E.SETTER_DECLARATION)) return true
        val head = head(member)
        return member.declaration.elementType in FIELDS
            && head.child(T.kw("const")) == null
            && head.child(T.kw("final")) == null
    }
}

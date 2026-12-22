package me.kevinlot.lite.dart

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.search.SearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.upstream.DartTokenTypes as T

class DartImplementationSearcher : LiteImplementationSearcher(
    DartInheritance,
)

/** The name of an overriding member points to the member it overrides: usages and rename of the base reach it. */
class DartOverrideReference(
    element: DartName,
) : LiteReference<DartName>(
    element,
    { element.nameIdentifier },
) {
    /** The override of an override is a use of the member at the top of the chain too. */
    override fun isReferenceTo(element: PsiElement): Boolean = element in DartInheritance.ancestors(this.element)

    override fun renameIdentifier(
        nameToken: PsiElement,
        newName: String,
    ): PsiElement? = DartPsi.identifier(element, newName)

    override fun resolveTargets(): List<PsiElement> = DartInheritance.overridden(element)
}

/** A getter and its setter are one name: the whole chain is renamed with both. */
class DartOverrideRenameProcessor : LiteOverrideRenameProcessor(
    DartInheritance,
) {
    override fun prepareRenaming(
        element: PsiElement,
        newName: String,
        allRenames: MutableMap<PsiElement, String>,
    ) {
        val name = element as? DartName ?: return
        val pair = listOf(name) + DartInheritance.twins(name)
        val chain = pair
            .flatMap { listOf(it) + DartInheritance.overriders(it, it.useScope) }
            .flatMap { listOf(it) + DartInheritance.twins(it) }
        chain
            .distinct()
            .filter { it != element }
            .forEach { allRenames[it] = newName }
    }
}

/** Supertypes and overrides, both ways: an overriding member to what it overrides, a type or a member to its implementations. */
object DartInheritance : LiteHierarchy {
    private val CLAUSES = setOf(T.INTERFACES, T.MIXINS, T.ON_MIXINS)
    private val FIELDS = setOf(T.VAR_ACCESS_DECLARATION, T.VAR_DECLARATION_LIST_PART)
    private val OVERRIDDEN = Key.create<CachedValue<List<DartName>>>("lite.dart.overridden")

    /** Every member [member] overrides, up to the top of its chain. */
    fun ancestors(member: DartName): Set<PsiElement> {
        val seen = LinkedHashSet<PsiElement>()
        val direct = overridden(member)
        val queue = ArrayDeque<PsiElement>(direct)
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            if (seen.add(next)) queue += overridden(next)
        }
        return seen
    }

    override fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<DartName> {
        if (type !is DartName || type.declaration.elementType !in DartResolver.CLASSES) return emptyList()
        return subtypes(type, scope)
    }

    override fun isMember(element: PsiElement): Boolean = element is DartName && ownerOf(element) != null

    override fun overridden(member: PsiElement): List<DartName> {
        if (member !is DartName) return emptyList()
        return CachedValuesManager.getCachedValue(
            member,
            OVERRIDDEN,
        ) {
            val found = ownerOf(member)
                ?.let { inherited(DartType(it), member, hashSetOf(it)) }
                .orEmpty()
                .distinct()
            CachedValueProvider.Result.create(found, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    override fun overriders(
        member: PsiElement,
        scope: SearchScope,
    ): List<DartName> {
        if (member !is DartName) return emptyList()
        val owner = ownerOf(member)?.child(T.COMPONENT_NAME) as? DartName ?: return emptyList()
        return subtypes(owner, scope).flatMap { declared(it.declaration, member) }
    }

    /** The class, mixin, enum or extension type [member] is an instance member of; none for a constructor or a static member. */
    fun ownerOf(member: DartName): PsiElement? {
        val declaration = member.declaration
        val holder = when (declaration.elementType) {
            T.GETTER_DECLARATION,
            T.METHOD_DECLARATION,
            T.SETTER_DECLARATION -> declaration.parent
            in FIELDS -> declaration.parent?.parent
            else -> null
        }
        val owner = holder
            ?.takeIf { it.isA(T.CLASS_MEMBERS) }
            ?.parent
            ?.let { body -> body.parent.takeIf { body.isA(T.CLASS_BODY) } ?: body }
        if (owner?.elementType !in DartResolver.CLASSES || head(member).child(T.STATIC) != null) return null
        return owner?.takeIf { it.child(T.COMPONENT_NAME)?.text != member.text }
    }

    /** The accessor declared beside [member] under its name: the setter of a getter, the getter of a setter. */
    fun twins(member: DartName): List<DartName> {
        val owner = ownerOf(member)?.takeIf { !isMethod(member) } ?: return emptyList()
        return DartResolver
            .declaredMembers(owner)
            .filter { it != member && it.text == member.text && !isMethod(it) && ownerOf(it) != null }
    }

    private fun declared(
        owner: PsiElement,
        member: DartName,
    ): List<DartName> {
        return DartResolver
            .declaredMembers(owner)
            .filter { it.text == member.text && ownerOf(it) != null && sameKind(member, it) && sameLibrary(member, it) }
    }

    /** The node bearing the modifiers of [member]: `a` and `b` of `static final a = 1, b = 2;` share them. */
    private fun head(member: DartName): PsiElement {
        val declaration = member.declaration
        return declaration
            .parent
            ?.child(T.VAR_ACCESS_DECLARATION)
            ?.takeIf { declaration.isA(T.VAR_DECLARATION_LIST_PART) }
            ?: declaration
    }

    private fun inherited(
        type: DartType,
        member: DartName,
        seen: MutableSet<PsiElement>,
    ): List<DartName> {
        return DartTypes
            .supertypes(type)
            .filter { seen.add(it.declaration) }
            .flatMap { parent -> declared(parent.declaration, member).ifEmpty { inherited(parent, member, seen) } }
    }

    /** The type whose `extends`, `with`, `implements` or `on` names [ref] as a supertype (not as a type argument of one). */
    private fun inheritorAt(ref: PsiElement): DartName? {
        val type = PsiTreeUtil.findFirstParent(ref) { it.isA(T.TYPE) } ?: return null
        val clause = type
            .parent
            ?.takeIf { it.isA(T.MIXIN_APPLICATION) || it.isA(T.SUPERCLASS) }
            ?: type.parent?.parent?.takeIf { it.elementType in CLAUSES }
        return PsiTreeUtil.findFirstParent(clause) { it.elementType in DartResolver.CLASSES }?.child(T.COMPONENT_NAME) as? DartName
    }

    private fun isMethod(member: DartName): Boolean = member.declaration.isA(T.METHOD_DECLARATION)

    private fun reads(member: DartName): Boolean = member.declaration.isA(T.GETTER_DECLARATION) || member.declaration.elementType in FIELDS

    /**
     * A method overrides a method (`-a` and `a - b` share a name); a getter or a field what is read, a setter or a non-final field what is
     * written.
     */
    private fun sameKind(
        member: DartName,
        other: DartName,
    ): Boolean {
        val unary = member.text == "-" && DartCalls.parameters(member.declaration).size != DartCalls.parameters(other.declaration).size
        if (isMethod(member) || isMethod(other)) return isMethod(member) && isMethod(other) && !unary
        return (reads(member) && reads(other)) || (writes(member) && writes(other))
    }

    /** A name starting with `_` stays inside its library: the same name in another one is another member. */
    private fun sameLibrary(
        member: DartName,
        other: DartName,
    ): Boolean {
        if (!member.text.startsWith("_")) return true
        val libraries = listOf(member, other).map { name -> (name.containingFile as? DartFile)?.let { DartLibraries.library(it).first() } }
        return libraries.first() == libraries.last()
    }

    private fun subtypes(
        type: DartName,
        scope: SearchScope,
    ): List<DartName> {
        val found = LinkedHashSet<DartName>()
        val queue = ArrayDeque(listOf(type))
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            val direct = ReferencesSearch
                .search(next, scope)
                .findAll()
                .mapNotNull { inheritorAt(it.element) }
            queue += direct.filter(found::add)
        }
        return found.toList()
    }

    private fun writes(member: DartName): Boolean {
        if (member.declaration.isA(T.SETTER_DECLARATION)) return true
        val head = head(member)
        return member.declaration.elementType in FIELDS && head.child(T.CONST) == null && head.child(T.FINAL) == null
    }
}

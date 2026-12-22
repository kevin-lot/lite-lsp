package me.kevinlot.lite.kotlin.resolve

import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiField
import com.intellij.psi.PsiMember
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.search.SearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.kotlin.psi.KtClass
import me.kevinlot.lite.kotlin.psi.KtElement
import me.kevinlot.lite.kotlin.psi.KtFunction
import me.kevinlot.lite.kotlin.psi.KtNamedDeclaration
import me.kevinlot.lite.kotlin.psi.KtObjectDeclaration
import me.kevinlot.lite.kotlin.psi.KtParameter
import me.kevinlot.lite.kotlin.psi.KtProperty
import me.kevinlot.lite.kotlin.psi.KtPsiFactory
import me.kevinlot.lite.kotlin.types.KtTy
import me.kevinlot.lite.kotlin.types.KtTypes
import me.kevinlot.lite.kotlin.upstream.lexer.KtTokens
import me.kevinlot.lite.kotlin.upstream.parser.KtNodeTypes as N

class KtImplementationSearcher : LiteImplementationSearcher(
    KtInheritance,
)

/** The name of an `override` member points to the member it overrides: usages and rename of the base reach it. */
class KtOverrideReference(
    element: KtNamedDeclaration,
) : LiteReference<KtNamedDeclaration>(
    element,
    { element.nameIdentifier },
) {
    override fun renameIdentifier(
        nameToken: PsiElement,
        newName: String,
    ): PsiElement = KtPsiFactory(element.project).createIdentifier(newName)

    override fun resolveTargets(): List<PsiElement> = KtInheritance.overridden(element)
}

class KtOverrideRenameProcessor : LiteOverrideRenameProcessor(
    KtInheritance,
)

/** Supertypes and overrides, both ways: an `override` to what it overrides, a type or member to its implementations. */
object KtInheritance : LiteHierarchy {
    /** Kotlin classes and objects that extend [type], Kotlin or Java. */
    override fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<KtNamedDeclaration> {
        if (type !is KtClass && type !is PsiClass) return emptyList()
        return subtypes(type, scope)
    }

    override fun isMember(element: PsiElement): Boolean {
        return element is KtNamedDeclaration && element !is KtClass && element !is KtObjectDeclaration && ownerOf(element) != null
    }

    override fun overridden(member: PsiElement): List<PsiElement> {
        if (member !is KtNamedDeclaration || !member.hasModifier(KtTokens.OVERRIDE_KEYWORD)) return emptyList()
        return inherited(ownerOf(member), member, HashSet()).distinct()
    }

    override fun overriders(
        member: PsiElement,
        scope: SearchScope,
    ): List<KtNamedDeclaration> {
        if (member !is KtFunction && member !is KtProperty && member !is KtParameter && member !is PsiMethod) return emptyList()
        val name = (member as? PsiNamedElement)?.name ?: return emptyList()
        val owner = ownerOf(member) ?: return emptyList()
        val names = listOf(name) + accessorProperty(member)
        return subtypes(owner, scope)
            .flatMap(::members)
            .filter { it.name in names && it.hasModifier(KtTokens.OVERRIDE_KEYWORD) && sameKind(it, member) && arity(it) == arity(member) }
    }

    /** Class or object whose body (or primary constructor) declares [member]. */
    fun ownerOf(member: PsiElement): PsiElement? {
        if (member is PsiMember) return member.containingClass
        val parent = member.parent ?: return null
        if (parent.node.elementType == N.CLASS_BODY) return parent.parent.takeIf { it is KtClass || it is KtObjectDeclaration }
        if (member is KtParameter && member.isProperty) return parent.parent?.parent as? KtClass
        return null
    }

    /** A Kotlin property overrides the Java accessor `getName()` / `isOpen()`. */
    private fun accessorProperty(member: PsiElement): List<String> {
        val name = (member as? PsiMethod)?.name ?: return emptyList()
        return listOf("get", "is")
            .filter { name.length > it.length && name.startsWith(it) }
            .map { name.removePrefix(it).replaceFirstChar(Char::lowercaseChar) }
    }

    private fun arity(member: PsiElement): Int {
        return when (member) {
            is KtFunction -> member.valueParameters.size
            is PsiMethod -> member.parameterList.parametersCount
            else -> 0
        }
    }

    private fun declared(
        type: PsiElement,
        member: KtNamedDeclaration,
    ): List<PsiElement> {
        val name = member.name ?: return emptyList()
        val candidates = when (type) {
            is KtNamedDeclaration -> members(type).filter { it.name == name }
            is PsiClass -> KtJava.members(type, name, member is KtFunction)
            else -> emptyList()
        }
        return candidates.filter { sameKind(member, it) && arity(it) == arity(member) }
    }

    private fun inherited(
        owner: PsiElement?,
        member: KtNamedDeclaration,
        seen: MutableSet<PsiElement>,
    ): List<PsiElement> {
        return superTypeReferences(owner)
            .mapNotNull { (KtTypes.typeOf(it) as? KtTy.Cls)?.decl }
            .filter(seen::add)
            .flatMap { type -> declared(type, member).ifEmpty { inherited(type, member, seen) } }
    }

    /** The class whose supertype list names [ref] as a supertype (not as a type argument of one). */
    private fun inheritorAt(ref: PsiElement): KtNamedDeclaration? {
        val list = PsiTreeUtil.findFirstParent(ref) { it.node?.elementType == N.SUPER_TYPE_LIST } ?: return null
        val owner = list.parent as? KtNamedDeclaration ?: return null
        return owner.takeIf { ref.parent?.parent in superTypeReferences(owner) }
    }

    private fun members(owner: KtNamedDeclaration): List<KtNamedDeclaration> {
        return when (owner) {
            is KtClass ->
                owner.body?.childrenOf<KtNamedDeclaration>().orEmpty() + owner.primaryConstructorParameters.filter { it.isProperty }
            is KtObjectDeclaration -> owner.body?.childrenOf<KtNamedDeclaration>().orEmpty()
            else -> emptyList()
        }
    }

    private fun sameKind(
        member: PsiElement,
        other: PsiElement,
    ): Boolean {
        if (member is KtFunction) return other is KtFunction || other is PsiMethod
        return other is KtProperty || other is KtParameter || other is PsiField || (other is PsiMethod && arity(other) == 0)
    }

    private fun subtypes(
        type: PsiElement,
        scope: SearchScope,
    ): List<KtNamedDeclaration> {
        val found = LinkedHashSet<KtNamedDeclaration>()
        val queue = ArrayDeque(listOf(type))
        while (queue.isNotEmpty()) {
            val direct = ReferencesSearch
                .search(queue.removeFirst(), scope)
                .findAll()
                .mapNotNull { inheritorAt(it.element) }
            queue += direct.filter(found::add)
        }
        return found.toList()
    }

    private fun superTypeReferences(owner: PsiElement?): List<KtElement> {
        return when (owner) {
            is KtClass -> owner.superTypeReferences
            is KtObjectDeclaration -> owner.superTypeReferences
            else -> emptyList()
        }
    }
}

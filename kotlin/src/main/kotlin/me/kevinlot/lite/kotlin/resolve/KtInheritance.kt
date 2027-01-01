package me.kevinlot.lite.kotlin.resolve

import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMember
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiReferenceList
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideReference
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.parser.KtElementTypes as E
import me.kevinlot.lite.kotlin.psi.KtClass
import me.kevinlot.lite.kotlin.psi.KtElement
import me.kevinlot.lite.kotlin.psi.KtFunction
import me.kevinlot.lite.kotlin.psi.KtNamedDeclaration
import me.kevinlot.lite.kotlin.psi.KtNames
import me.kevinlot.lite.kotlin.psi.KtObjectDeclaration
import me.kevinlot.lite.kotlin.psi.KtParameter
import me.kevinlot.lite.kotlin.psi.KtProperty
import me.kevinlot.lite.kotlin.types.KtTypes

class KtImplementationSearcher : LiteImplementationSearcher(
    KtInheritance,
)

/** A name that Kotlin does not accept as it is goes in backticks. */
class KtOverrideReference(
    element: KtNamedDeclaration,
) : LiteOverrideReference(
    element,
    KtInheritance,
) {
    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String {
        return KtNames.written(newName)
    }
}

/** The IDE renames a Java method and its Java overrides: this one comes after it, for the Kotlin members. */
class KtOverrideRenameProcessor : LiteOverrideRenameProcessor(
    KtInheritance,
) {
    override fun canProcessElement(element: PsiElement): Boolean {
        return super.canProcessElement(element) || (element is PsiMethod && LiteHierarchy.isOwn(element))
    }
}

/** Supertypes and overrides, both ways: an `override` to what it overrides, a type or member to its implementations. */
object KtInheritance : LiteHierarchy(
    KtLibraryOracle,
) {
    /** Not `permits`: it names the subtypes. */
    private val JAVA_SUPERTYPES = setOf(
        PsiReferenceList.Role.EXTENDS_LIST,
        PsiReferenceList.Role.IMPLEMENTS_LIST,
    )

    /** The Kotlin types only: the IDE finds the Java ones. */
    override fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        return super.inheritors(type, scope).filterIsInstance<KtNamedDeclaration>()
    }

    /**
     * The class whose supertype list names [user] as a supertype (not as a type argument of one). A Java class counts:
     * a Kotlin one can extend it.
     */
    override fun inheritorsAt(
        user: PsiElement,
        type: PsiElement,
    ): List<PsiElement> {
        val java = user.parent as? PsiReferenceList
        if (java != null) return listOfNotNull(java.parent as? PsiClass).filter { java.role in JAVA_SUPERTYPES }
        val list = PsiTreeUtil.findFirstParent(
            user,
        ) { it.node?.elementType == E.SUPER_TYPE_LIST } ?: return emptyList()
        val owner = list.parent as? KtNamedDeclaration ?: return emptyList()
        return listOf(owner).filter { user.parent?.parent in superTypeReferences(it) }
    }

    override fun isMember(element: PsiElement): Boolean {
        return element is KtNamedDeclaration
            && element !is KtClass
            && element !is KtObjectDeclaration
            && ownerOf(element) != null
    }

    override fun isType(element: PsiElement): Boolean {
        return element is KtClass || element is PsiClass
    }

    override fun members(
        type: PsiElement,
        member: PsiElement,
    ): List<PsiElement> {
        return when (type) {
            is KtClass ->
                (
                    type.body?.childrenOf<KtNamedDeclaration>().orEmpty()
                    + type.primaryConstructorParameters.filter { it.isProperty }
                )
            is KtObjectDeclaration -> type.body?.childrenOf<KtNamedDeclaration>().orEmpty()
            is PsiClass -> javaMembers(type, member)
            else -> emptyList()
        }
    }

    override fun overrides(
        member: PsiElement,
        base: PsiElement,
    ): Boolean {
        if (member !is KtNamedDeclaration || !member.hasModifier(T.kw("override"))) return false
        if (!sameKind(member, base) || arity(member) != arity(base)) return false
        // the name in Java can be another one: `getURL()` for `URL`, `keySet()` for `keys`
        if (base is PsiMethod) return base in base.containingClass?.let { javaMembers(it, member) }.orEmpty()
        return (base as? PsiNamedElement)?.name == member.name
    }

    /** Class or object whose body (or primary constructor) declares [member]. */
    override fun ownerOf(member: PsiElement): PsiElement? {
        if (member is PsiMember) return member.containingClass
        val parent = member.parent ?: return null
        if (parent.node.elementType == E.CLASS_BODY) {
            return parent
                .parent
                .takeIf { it is KtClass || it is KtObjectDeclaration }
        }
        if (member is KtParameter && member.isProperty) return parent.parent?.parent as? KtClass
        return null
    }

    override fun supertypes(type: PsiElement): List<PsiElement> {
        return superTypeReferences(type).mapNotNull { KtTypes.typeOf(it).declaration }
    }

    private fun arity(member: PsiElement): Int {
        return when (member) {
            is KtFunction -> member.valueParameters.size
            is PsiMethod -> member.parameterList.parametersCount
            else -> 0
        }
    }

    /** The members of [type] with the name of [member], as Kotlin sees them. */
    private fun javaMembers(
        type: PsiClass,
        member: PsiElement,
    ): List<PsiElement> {
        val name = (member as? KtNamedDeclaration)?.name ?: return emptyList()
        return KtJava.members(type, name, member is KtFunction)
    }

    private fun sameKind(
        member: PsiElement,
        other: PsiElement,
    ): Boolean {
        if (member is KtFunction) return other is KtFunction || other is PsiMethod
        return other is KtProperty
            || other is KtParameter
            || (other is PsiMethod && arity(other) == 0)
    }

    private fun superTypeReferences(owner: PsiElement?): List<KtElement> {
        return when (owner) {
            is KtClass -> owner.superTypeReferences
            is KtObjectDeclaration -> owner.superTypeReferences
            else -> emptyList()
        }
    }
}

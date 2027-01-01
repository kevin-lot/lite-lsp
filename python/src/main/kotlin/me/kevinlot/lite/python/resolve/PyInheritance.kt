package me.kevinlot.lite.python.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.python.parser.PyElementTypes as E
import me.kevinlot.lite.python.psi.PyClass
import me.kevinlot.lite.python.psi.PyFunction
import me.kevinlot.lite.python.psi.PyImportElement
import me.kevinlot.lite.python.psi.PyNamedDecl
import me.kevinlot.lite.python.psi.PyReferenceExpr
import me.kevinlot.lite.python.psi.PyTarget

class PyImplementationSearcher : LiteImplementationSearcher(
    PyInheritance,
)

class PyOverrideRenameProcessor : LiteOverrideRenameProcessor(
    PyInheritance,
)

/**
 * Base classes and overrides, both ways: a method or class attribute to the one it overrides, a class or member to its
 * implementations.
 */
object PyInheritance : LiteHierarchy(
    PyLibraryOracle,
) {
    override fun inheritorsAt(
        user: PsiElement,
        type: PsiElement,
    ): List<PsiElement> {
        return listOfNotNull(inheritorAt(user)) + aliased(user, type)
    }

    override fun isMember(element: PsiElement): Boolean {
        return ownerOf(element) != null && !isDunder((element as PyNamedDecl).name)
    }

    override fun isType(element: PsiElement): Boolean {
        return element is PyClass
    }

    override fun members(
        type: PsiElement,
        member: PsiElement,
    ): List<PsiElement> {
        val name = (member as? PyNamedDecl)?.name ?: return emptyList()
        return (type as? PyClass)
            ?.let { PyScopes.named(it, name) }
            .orEmpty()
    }

    /** [members] gives only the same name. */
    override fun overrides(
        member: PsiElement,
        base: PsiElement,
    ): Boolean {
        return listOf(member, base).all { it is PyFunction || it is PyTarget }
    }

    /** Class whose body binds [member], a method or a class-level attribute. */
    override fun ownerOf(member: PsiElement): PyClass? {
        if (member !is PyFunction && member !is PyTarget) return null
        val name = member.name ?: return null
        return PsiTreeUtil
            .getParentOfType(member, PyClass::class.java)
            ?.takeIf { member in PyScopes.named(it, name) }
    }

    override fun supertypes(type: PsiElement): List<PyClass> {
        return (type as? PyClass)
            ?.superClassExpressions
            .orEmpty()
            .mapNotNull(::baseReference)
            .flatMap { PyResolver.resolve(it) }
            .filterIsInstance<PyClass>()
    }

    /** The setter and the deleter of a property have its name. */
    override fun twins(member: PsiElement): List<PsiElement> {
        val owner = ownerOf(member) ?: return emptyList()
        return members(owner, member).filter { it != member && overrides(it, member) }
    }

    /** Classes of the file of an `import … as` naming [type]: a text search of the class's name misses them. */
    private fun aliased(
        ref: PsiElement,
        type: PsiElement,
    ): List<PyClass> {
        if ((ref.parent as? PyImportElement)?.alias == null) return emptyList()
        return PsiTreeUtil
            .findChildrenOfType(ref.containingFile, PyClass::class.java)
            .filter { type in supertypes(it) }
    }

    private fun baseReference(base: PsiElement): PyReferenceExpr? {
        return base as? PyReferenceExpr ?: base.firstChild as? PyReferenceExpr
    }

    /**
     * The class naming [ref] among its bases (`A`, `pkg.A`, `A[int]`), not as a type argument or a keyword argument.
     */
    private fun inheritorAt(ref: PsiElement): PyClass? {
        val subscripted = ref
            .parent
            ?.takeIf { it.node.elementType == E.SUBSCRIPTION_EXPRESSION && it.firstChild == ref }
        val base = subscripted ?: ref
        return (base.parent?.parent as? PyClass)?.takeIf { base in it.superClassExpressions }
    }

    private fun isDunder(name: String?): Boolean {
        return name != null && name.length > 4 && name.startsWith("__") && name.endsWith("__")
    }
}

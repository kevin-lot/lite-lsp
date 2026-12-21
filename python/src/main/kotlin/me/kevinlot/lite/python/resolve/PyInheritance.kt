package me.kevinlot.lite.python.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.search.SearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.python.psi.PyClass
import me.kevinlot.lite.python.psi.PyFunction
import me.kevinlot.lite.python.psi.PyImportElement
import me.kevinlot.lite.python.psi.PyNamedDecl
import me.kevinlot.lite.python.psi.PyPsiFactory
import me.kevinlot.lite.python.psi.PyReferenceExpr
import me.kevinlot.lite.python.psi.PyTarget
import me.kevinlot.lite.python.upstream.PyElementTypes as E

class PyImplementationSearcher : LiteImplementationSearcher(
    PyInheritance,
)

/** The name of an overriding method or attribute points to the one it overrides: usages and rename of the base reach it. */
class PyOverrideReference(
    element: PyNamedDecl,
) : LiteReference<PyNamedDecl>(
    element,
    { element.nameIdentifier },
) {
    override fun renameIdentifier(
        nameToken: PsiElement,
        newName: String,
    ): PsiElement = PyPsiFactory(element.project).identifier(newName)

    override fun resolveTargets(): List<PsiElement> = PyInheritance.overridden(element)
}

class PyOverrideRenameProcessor : LiteOverrideRenameProcessor(
    PyInheritance,
)

/** Base classes and overrides, both ways: a method or class attribute to the one it overrides, a class or member to its implementations. */
object PyInheritance : LiteHierarchy {
    override fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<PyClass> {
        if (type !is PyClass) return emptyList()
        val found = LinkedHashSet<PyClass>()
        val queue = ArrayDeque(listOf(type))
        while (queue.isNotEmpty()) {
            val base = queue.removeFirst()
            val direct = ReferencesSearch
                .search(base, scope)
                .findAll()
                .map { it.element }
                .flatMap { listOfNotNull(inheritorAt(it)) + aliased(it, base) }
            queue += direct.filter(found::add)
        }
        return found.toList()
    }

    override fun isMember(element: PsiElement): Boolean = ownerOf(element) != null && !isDunder((element as PyNamedDecl).name)

    override fun overridden(member: PsiElement): List<PsiElement> {
        if (!isMember(member)) return emptyList()
        val name = (member as PyNamedDecl).name ?: return emptyList()
        return inherited(ownerOf(member), name, HashSet()).distinct()
    }

    override fun overriders(
        member: PsiElement,
        scope: SearchScope,
    ): List<PyNamedDecl> {
        val owner = ownerOf(member) ?: return emptyList()
        val name = (member as PyNamedDecl).name ?: return emptyList()
        return inheritors(owner, scope).flatMap { declared(it, name) }
    }

    /** Class whose body binds [member], a method or a class-level attribute. */
    fun ownerOf(member: PsiElement): PyClass? {
        if (member !is PyFunction && member !is PyTarget) return null
        val name = member.name ?: return null
        return PsiTreeUtil
            .getParentOfType(member, PyClass::class.java)
            ?.takeIf { member in PyScopes.named(it, name) }
    }

    /** Classes of the file of an `import … as` naming [type]: a text search of the class's name misses them. */
    private fun aliased(
        ref: PsiElement,
        type: PyClass,
    ): List<PyClass> {
        if ((ref.parent as? PyImportElement)?.alias == null) return emptyList()
        return PsiTreeUtil
            .findChildrenOfType(ref.containingFile, PyClass::class.java)
            .filter { type in bases(it) }
    }

    private fun baseReference(base: PsiElement): PyReferenceExpr? = base as? PyReferenceExpr ?: base.firstChild as? PyReferenceExpr

    private fun bases(cls: PyClass?): List<PyClass> {
        return cls
            ?.superClassExpressions
            .orEmpty()
            .mapNotNull(::baseReference)
            .flatMap { PyResolver.resolve(it) }
            .filterIsInstance<PyClass>()
    }

    private fun declared(
        cls: PyClass,
        name: String,
    ): List<PyNamedDecl> = PyScopes.named(cls, name).filter { it is PyFunction || it is PyTarget }.filterIsInstance<PyNamedDecl>()

    private fun inherited(
        owner: PyClass?,
        name: String,
        seen: MutableSet<PyClass>,
    ): List<PsiElement> = bases(owner).filter(seen::add).flatMap { base -> declared(base, name).ifEmpty { inherited(base, name, seen) } }

    /** The class naming [ref] among its bases (`A`, `pkg.A`, `A[int]`), not as a type argument or a keyword argument. */
    private fun inheritorAt(ref: PsiElement): PyClass? {
        val subscripted = ref
            .parent
            ?.takeIf { it.node.elementType == E.SUBSCRIPTION_EXPRESSION && it.firstChild == ref }
        val base = subscripted ?: ref
        return (base.parent?.parent as? PyClass)?.takeIf { base in it.superClassExpressions }
    }

    private fun isDunder(name: String?): Boolean = name != null && name.length > 4 && name.startsWith("__") && name.endsWith("__")
}

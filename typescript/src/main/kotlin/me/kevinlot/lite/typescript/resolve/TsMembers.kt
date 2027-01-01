package me.kevinlot.lite.typescript.resolve

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.typescript.parser.TsElementTypes as E
import me.kevinlot.lite.typescript.psi.TsClass
import me.kevinlot.lite.typescript.psi.TsFunction
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import me.kevinlot.lite.typescript.psi.TsReferenceExpr

/** The members that a declaration itself has, without those of its supertypes. */
object TsMembers {
    private val ES5_ASSIGNED = Key.create<CachedValue<Map<Assigned, List<TsReferenceExpr>>>>("lite.ts.es5Assigned")
    private val MEMBERS = Key.create<CachedValue<Map<String, List<TsNamedDecl>>>>("lite.ts.members")
    private val PARAMETER_PROPERTY = listOf(
        "private",
        "protected",
        "public",
        "readonly",
    )

    fun constructorOf(decl: PsiElement): TsFunction? {
        return (decl as? TsClass)
            ?.let { named(it)["constructor"] }
            ?.firstNotNullOfOrNull { m -> (m as? TsFunction)?.takeIf { it.isConstructor } }
    }

    /**
     * ES5 "classes": `F.prototype.m = …` and `this.m = …` inside `F` are the members of its instances, `F.m = …` its
     * static ones. The assigned name is the declaration, as for `exports.m = …`.
     */
    fun es5(
        function: PsiElement,
        name: String,
        isStatic: Boolean,
    ): List<PsiElement> {
        val functionName = (function as? TsNamedDecl)?.name ?: return emptyList()
        val owner = functionName.takeIf { isStatic } ?: "$functionName.prototype"
        val assigned = assigned(function.containingFile)[Assigned(owner, name)].orEmpty()
        if (isStatic || assigned.isNotEmpty()) return assigned
        return thisAssignment(function, name)
    }

    /** `new F()` makes an instance of the plain function `F`. */
    fun isEs5Class(function: PsiElement): Boolean {
        return function.isA(E.FUNCTION_DECLARATION) || function.isA(E.FUNCTION_EXPRESSION)
    }

    fun ofInstance(
        decl: PsiElement,
        name: String,
    ): List<PsiElement> {
        val cls = decl as? TsClass ?: return es5(decl, name, isStatic = false)
        val declared = named(cls)[name]
            .orEmpty()
            .filter { !it.isStatic }
        if (declared.isNotEmpty() || cls.isInterface) return declared
        val constructor = constructorOf(cls) ?: return emptyList()
        // constructor(private readonly x: T): parameter properties
        constructor
            .parameters
            .firstOrNull { p -> p.name == name && PARAMETER_PROPERTY.any { p.hasModifier(it) } }
            ?.let { return listOf(it) }
        // JavaScript: `this.x = …` in the constructor
        return thisAssignment(constructor.body, name)
    }

    fun ofStatic(
        decl: PsiElement,
        name: String,
    ): List<PsiElement> {
        val own = when {
            decl is TsClass -> {
                named(decl)[name]
                    .orEmpty()
                    .filter { it.isStatic }
            }
            decl.isA(E.ENUM_DECLARATION) -> {
                decl
                    .children
                    .filter { it.isA(E.ENUM_MEMBER) && (it as TsNamedDecl).name == name }
            }
            else -> TsModules.exports(decl, name)
        }
        val namespaces = (decl as? TsNamedDecl)
            ?.name
            ?.let { decl.parent?.let(TsScopes::declarations)?.get(it) }
            .orEmpty()
            .filter { it.isA(E.NAMESPACE_DECLARATION) && it != decl }
        return own + namespaces.flatMap { TsModules.exports(it, name) }
    }

    /** Top-level `a.b = …` targets of a file, by qualifier text (without spaces) and name. */
    private fun assigned(file: PsiFile): Map<Assigned, List<TsReferenceExpr>> {
        return LiteCache.cached(
            file,
            ES5_ASSIGNED,
            TsLibraryOracle,
        ) {
            file
                .children
                .filter { it.isA(E.EXPRESSION_STATEMENT) }
                .mapNotNull {
                    it
                        .firstChild
                        ?.takeIf { a -> a.isA(E.ASSIGNMENT_EXPRESSION) }
                        ?.firstChild as? TsReferenceExpr
                }
                .groupBy { Assigned(
                    it.qualifier?.text?.replace(" ", ""),
                    it.referencedName,
                ) }
        }
    }

    /** Properties and methods of a class or interface body, by name (lib interfaces have hundreds of them). */
    private fun named(cls: TsClass): Map<String, List<TsNamedDecl>> {
        return LiteCache.cached(
            cls,
            MEMBERS,
            TsLibraryOracle,
        ) {
            cls
                .members
                .filter { it.node.elementType in TsNamedDecl.MEMBERS }
                .filterIsInstance<TsNamedDecl>()
                .filter { it.name != null }
                .groupBy { it.name.orEmpty() }
        }
    }

    /** The first `this.[name] = …` below [root]: its target is the declaration of the member. */
    private fun thisAssignment(
        root: PsiElement?,
        name: String,
    ): List<TsReferenceExpr> {
        return PsiTreeUtil
            .findChildrenOfType(root, TsReferenceExpr::class.java)
            .filter { r ->
                r.referencedName == name
                    && r.qualifier.isA(E.THIS_EXPRESSION)
                    && r.parent.isA(E.ASSIGNMENT_EXPRESSION)
                    && r.parent.firstChild == r
            }
            .take(1)
    }

    /** The target of an assignment: `a.b` of `a.b = …`. */
    private data class Assigned(
        val qualifier: String?,
        val name: String?,
    )
}

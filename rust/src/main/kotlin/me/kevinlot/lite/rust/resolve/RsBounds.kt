package me.kevinlot.lite.rust.resolve

import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RS_TYPES
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.children
import me.kevinlot.lite.rust.psi.traitPath

/** What the code asks of a type parameter, a trait or an associated type: `T: A + B` and `where T: A`. */
object RsBounds {
    /** The `BOUND` nodes of [owner]. `?Sized` asks for nothing. */
    fun of(owner: PsiElement): List<PsiElement> {
        val own = written(owner)
        if (!owner.isA(E.TYPE_PARAMETER)) return own
        val name = (owner as RsNamedElement).name
        val clauses = owner
            .parent
            ?.parent
            ?.children(E.WHERE_CLAUSE)
            .orEmpty()
        return own + clauses
            .flatMap { it.children(E.WHERE_PRED) }
            .filter { it.child(RS_TYPES)?.takeIf { type -> type.isA(E.PATH_TYPE) }?.text == name }
            .flatMap(::written)
    }

    /** The bounds that [type], a `dyn A + B` or `impl A + B`, has. */
    fun ofType(type: PsiElement): List<PsiElement> {
        return type
            .children(E.POLYBOUND)
            .filter { it.child(T.QUESTION) == null }
            .mapNotNull { it.child(E.BOUND) }
    }

    /** The traits that the bounds of [owner] name. */
    fun traits(owner: PsiElement): List<PsiElement> {
        return of(owner)
            .mapNotNull { it.traitPath }
            .flatMap { NameResolver.resolvePath(it) }
            .filter { it.isA(E.TRAIT_ITEM) }
    }

    private fun written(owner: PsiElement): List<PsiElement> {
        return owner
            .child(E.TYPE_PARAM_BOUNDS)
            ?.let(::ofType)
            .orEmpty()
    }
}

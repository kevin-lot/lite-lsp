package me.kevinlot.lite.core

import com.intellij.psi.PsiElement
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.tree.IElementType
import com.intellij.util.IncorrectOperationException

fun PsiElement?.isA(type: IElementType): Boolean = this?.node?.elementType == type

/** The result of the first lookup that finds something: lookups are ordered from the nearest scope to the farthest. */
fun firstFound(vararg lookups: () -> List<PsiElement>): List<PsiElement> {
    return lookups
        .asSequence()
        .map { it() }
        .firstOrNull { it.isNotEmpty() }
        .orEmpty()
}

/** Refuses a rename or a new element. */
// The platform asks for this exception, and shows its message to the user
@Suppress("hardening:no_throw")
fun incorrectOperation(message: String): Nothing = throw IncorrectOperationException(message)

/** Name tokens are renamed in place. */
fun renameLeaf(
    id: PsiElement?,
    name: String,
) {
    (id?.node as? LeafElement)?.replaceWithText(name) ?: incorrectOperation("No name")
}

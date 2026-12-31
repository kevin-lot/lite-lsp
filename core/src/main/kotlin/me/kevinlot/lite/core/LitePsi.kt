package me.kevinlot.lite.core

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.tree.IElementType
import com.intellij.util.IncorrectOperationException

fun PsiElement?.isA(type: IElementType): Boolean {
    return this?.node?.elementType == type
}

/** Renames a name token in place: [name] replaces its [range], or all of it. */
fun PsiElement?.renameLeaf(
    name: String,
    range: TextRange? = null,
) {
    val leaf = this?.node as? LeafElement ?: incorrectOperation("No name")
    val text = range?.replace(leaf.text, name) ?: name
    leaf.replaceWithText(text)
}

/**
 * Renames the file that a token names by its path: only the last segment changes. [range] is the path in the token, or
 * all of it. An [omittedExtension] that the path does not have stays out.
 */
fun PsiElement?.renamePath(
    fileName: String,
    range: TextRange? = null,
    omittedExtension: String? = null,
) {
    val text = this
        ?.text
        .orEmpty()
    val path = range ?: TextRange(0, text.length)
    val oldName = LinkPath(path.substring(text)).name
    val newName = omittedExtension
        ?.takeUnless { oldName.endsWith(it) }
        ?.let { fileName.removeSuffix(it) }
        ?: fileName
    renameLeaf(
        newName,
        TextRange(
            path.endOffset - oldName.length,
            path.endOffset,
        ),
    )
}

/** This file, then what [included] gives for it and for each file found, the nearest first. Each file comes once. */
fun PsiFile.withIncluded(included: (PsiFile) -> List<PsiFile>): Sequence<PsiFile> {
    return sequence {
        val seen = hashSetOf(this@withIncluded)
        val pending = ArrayDeque(seen)
        while (pending.isNotEmpty()) {
            val file = pending.removeFirst()
            yield(file)
            pending += included(file).filter(seen::add)
        }
    }
}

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
fun incorrectOperation(message: String): Nothing {
    throw IncorrectOperationException(message)
}

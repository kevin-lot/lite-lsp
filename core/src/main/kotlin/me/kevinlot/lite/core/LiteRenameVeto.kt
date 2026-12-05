package me.kevinlot.lite.core

import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Condition
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileSystemItem

/**
 * No rename of a file or a declaration out of the project's own content. A link of the project (`~/.bashrc`, `../x`)
 * leads out of it, and the platform renames such a target (SECURITY-REPORT.md, S22). A library file is out too.
 */
class LiteRenameVeto : Condition<PsiElement> {
    override fun value(element: PsiElement): Boolean {
        val file = (element as? PsiFileSystemItem)?.virtualFile ?: element.containingFile?.virtualFile ?: return false
        val index = ProjectFileIndex.getInstance(element.project)
        return !index.isInContent(file) || index.isInLibrary(file)
    }
}

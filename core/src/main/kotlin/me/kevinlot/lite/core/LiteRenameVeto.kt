package me.kevinlot.lite.core

import com.intellij.ide.scratch.ScratchUtil
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Condition
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileSystemItem
import com.intellij.testFramework.LightVirtualFile

/**
 * No rename of a file or a declaration out of the project's content, a library file included (S22).
 * A link (`~/.bashrc`, `../x`) leads out, and the platform renames its target. Scratches and fragments keep their renames.
 */
class LiteRenameVeto : Condition<PsiElement> {
    override fun value(element: PsiElement): Boolean {
        val item = element as? PsiFileSystemItem
        val file = item?.virtualFile
        ?:
        InjectedLanguageManager.getInstance(element.project).getTopLevelFile(element)?.virtualFile
        ?:
        return false
        val index = ProjectFileIndex.getInstance(element.project)
        if (index.isInLibrary(file)) return true
        if (file is LightVirtualFile || ScratchUtil.isScratch(file)) return false
        return !index.isInContent(file)
    }
}

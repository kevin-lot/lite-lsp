package me.kevinlot.lite.core

import com.intellij.ide.scratch.ScratchUtil
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Condition
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileSystemItem
import com.intellij.testFramework.LightVirtualFile

/**
 * No rename of a file or a declaration out of the project's own content. A link of the project (`~/.bashrc`, `../x`)
 * leads out of it, and the platform renames such a target (SECURITY-REPORT.md, S22). A library file is out too.
 * The veto applies to every language of the IDE: a scratch, a file in memory and an injected fragment keep their renames.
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

// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_python.py (Apache 2.0, see python/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
package me.kevinlot.lite.python.upstream

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import me.kevinlot.lite.python.upstream.psi.LanguageLevel
import org.jetbrains.annotations.ApiStatus

@ApiStatus.Experimental
abstract class PyLanguageFacade {
  abstract fun getEffectiveLanguageLevel(psiElement: PsiElement): LanguageLevel
  abstract fun getEffectiveLanguageLevel(project: Project, virtualFile: VirtualFile): LanguageLevel
  abstract fun setEffectiveLanguageLevel(virtualFile: VirtualFile, languageLevel: LanguageLevel?)

  companion object {
    @JvmStatic
    val INSTANCE: PyLanguageFacade
      get() = ApplicationManager.getApplication().service<PyLanguageFacade>()
  }
}

@ApiStatus.Internal
fun getEffectiveLanguageLevel(file: PsiFile): LanguageLevel {
  var curFile = file
  while (curFile != curFile.getOriginalFile()) {
    curFile = curFile.getOriginalFile()
  }
  val virtualFile = curFile.getVirtualFile() ?: curFile.getViewProvider().getVirtualFile()
  return PyLanguageFacade.INSTANCE.getEffectiveLanguageLevel(curFile.project, virtualFile)
}

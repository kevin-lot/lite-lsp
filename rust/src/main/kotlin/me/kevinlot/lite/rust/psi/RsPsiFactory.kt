package me.kevinlot.lite.rust.psi

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import me.kevinlot.lite.core.incorrectOperation
import me.kevinlot.lite.rust.RsFile
import me.kevinlot.lite.rust.RsFileType

/** Builds PSI from source snippets (used by rename). */
class RsPsiFactory(
    private val project: Project,
) {
    fun createFile(text: String): RsFile = PsiFileFactory.getInstance(project).createFileFromText("dummy.rs", RsFileType, text) as RsFile

    fun createIdentifier(name: String): PsiElement {
        val fn = createFile("fn $name() {}").descendant(RsElementTypes.FUNCTION) as? RsNamedElement
        return fn?.nameIdentifier ?: incorrectOperation("Invalid identifier: $name")
    }
}

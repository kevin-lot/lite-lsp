package me.kevinlot.lite.core

import com.intellij.ide.scratch.ScratchRootType
import com.intellij.lang.Language
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The rename veto refuses only a file on disk out of the project content, or a library file. */
@RunWith(JUnit4::class)
class LiteRenameVetoTest : BasePlatformTestCase() {
    @Test
    fun `a file of the project can be renamed`() {
        val file = myFixture.configureByText("a.txt", "a")
        assertFalse(LiteRenameVeto().value(file))
    }

    @Test
    fun `a file on disk out of the project cannot be renamed`() {
        val outside = File(FileUtil.createTempDirectory("lite-veto", null), "target.txt").apply { writeText("t") }
        val virtual = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(outside)!!
        val file = PsiManager.getInstance(project).findFile(virtual)!!
        assertTrue(LiteRenameVeto().value(file))
    }

    /** The veto applies to every language of the IDE: a file that is in no project, such as a scratch, keeps its renames. */
    @Test
    fun `a scratch or a file in memory can be renamed`() {
        val language = Language.findLanguageByID("TEXT")!!
        val scratch = ScratchRootType.getInstance().createScratchFile(project, "lite-veto.txt", language, "s")!!
        try {
            val scratchFile = PsiManager.getInstance(project).findFile(scratch)!!
            val light = PsiFileFactory
                .getInstance(project)
                .createFileFromText("light.txt", PlainTextFileType.INSTANCE, "l")
            assertFalse("scratch", LiteRenameVeto().value(scratchFile))
            assertFalse("in memory", LiteRenameVeto().value(light))
        } finally {
            com.intellij.openapi.application.WriteAction.run<Throwable> { scratch.delete(this) }
        }
    }
}

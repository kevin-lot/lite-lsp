package me.kevinlot.lite.rust

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.impl.DebugUtil
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.psiOf
import me.kevinlot.lite.rust.cargo.CargoProjects
import me.kevinlot.lite.rust.parser.RsElementTypes
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.descendants
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: dev tools run by their variables). */
@RunWith(JUnit4::class)
class RsCorpusTest : BasePlatformTestCase() {
    /** Dev tool: LITE_RUST_DUMP=<file.rs> writes its tree to `<file.rs>.psi`. */
    @Test
    fun `dump`() {
        val src = System.getenv("LITE_RUST_DUMP") ?: return
        val f = myFixture.configureByText("a.rs", java.io.File(src).readText())
        java
            .io
            .File("$src.psi")
            .writeText(DebugUtil.psiToString(f, true, false))
    }

    /** Dev tool: LITE_REAL_MAIN=<crate>/src/main.rs LITE_REAL_METADATA=<cargo metadata json>. Read-only. */
    @Test
    fun `resolve imports of a real crate`() {
        val main = System.getenv("LITE_REAL_MAIN") ?: return
        val json = File(System.getenv("LITE_REAL_METADATA") ?: return).readText()
        val workspace = when (val parsed = CargoProjects.parseMetadata(json, null)) {
            is Outcome.Err -> error(parsed.failure.message)
            is Outcome.Ok -> parsed.value
        }
        CargoProjects
            .getInstance(project)
            .setWorkspaceForTests(workspace)
        val home = System.getProperty("user.home")
        com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess.allowRootAccess(
            testRootDisposable,
            File(main).parentFile.parentFile.parent,
            "$home/.cargo",
        )
        val vf = LocalFileSystem
            .getInstance()
            .refreshAndFindFileByPath(main)
            ?: error("cannot open $main: exists=${File(main).exists()} readable=${File(main).canRead()} home=$home")
        val file = project.psiOf(vf)
        val out = StringBuilder("file=${file.javaClass.simpleName} len=${file.textLength} type=${file.fileType.name}\n")
        for (use in file.descendants(RsElementTypes.USE_ITEM)) {
            for (p in PsiTreeUtil.findChildrenOfType(use, RsPath::class.java)) {
                val ref = p.reference as? PsiPolyVariantReference ?: continue
                val t = ref
                    .multiResolve(false)
                    .mapNotNull { it.element }
                out.append(
                    "${p.text.padEnd(40)} -> "
                    + "${t.map { it.containingFile.virtualFile.path.substringAfter("index.crates.io-").substringAfter("/") + ":" + it.text.lineSequence().first().take(50) }}\n",
                )
            }
        }
        println("REAL<<\n$out>>")
    }
}

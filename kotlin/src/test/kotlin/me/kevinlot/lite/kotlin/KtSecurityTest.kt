package me.kevinlot.lite.kotlin

import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.kotlin.gradle.Coordinates
import me.kevinlot.lite.kotlin.gradle.GradleProjects
import java.io.File

/** The checks of the Kotlin findings and hardening of SECURITY-REPORT.md. */
class KtSecurityTest : BasePlatformTestCase() {
    fun `test coordinates never leave the gradle cache`() {
        val base = FileUtil.createTempDirectory("lite", null)
        val home = File(base, "gradle").apply { mkdirs() }
        File(base, "outside/a/1/hash").mkdirs()
        File(base, "outside/a/1/hash/a-1.jar").writeText("")
        File(home, "caches/modules-2/files-2.1/org.x/a/1/hash").mkdirs()
        File(home, "caches/modules-2/files-2.1/org.x/a/1/hash/a-1.jar").writeText("")
        assertNotNull(GradleProjects.cachedJar(Coordinates("org.x", "a", "1"), home))
        assertNull(GradleProjects.cachedJar(Coordinates("../../../../outside", "a", "1"), home))
    }

    /** S28: the resolver and the catalog accessor regex recurse once for each part: `libs.a.a.…` overflows the stack. */
    fun `test a long catalog accessor does not overflow the stack`() {
        myFixture.addFileToProject("gradle/libs.versions.toml", "[libraries]\nb = \"org.x:b:1\"\n")
        val script = "val v = libs" + ".a".repeat(10_000) + ".b\n"
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject("build.gradle.kts", script).virtualFile)
        val reference = myFixture.file.findReferenceAt(script.lastIndexOf('b')) as PsiPolyVariantReference
        assertNotNull(reference.multiResolve(false))
    }
}

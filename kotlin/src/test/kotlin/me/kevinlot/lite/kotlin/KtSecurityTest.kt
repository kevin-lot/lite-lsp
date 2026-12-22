package me.kevinlot.lite.kotlin

import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.kotlin.gradle.Coordinates
import me.kevinlot.lite.kotlin.gradle.GradleProjects
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile build file must not overflow the stack or read a file out of the Gradle cache. */
@RunWith(JUnit4::class)
class KtSecurityTest : BasePlatformTestCase() {
    /** `libs.a.a.…` must not overflow the stack of the resolver or of the catalog accessor regex. */
    @Test
    fun `a long catalog accessor does not overflow the stack`() {
        myFixture.addFileToProject("gradle/libs.versions.toml", "[libraries]\nb = \"org.x:b:1\"\n")
        val script = "val v = libs" + ".a".repeat(10_000) + ".b\n"
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject("build.gradle.kts", script).virtualFile)
        val reference = myFixture.file.findReferenceAt(script.lastIndexOf('b')) as PsiPolyVariantReference
        assertNotNull(reference.multiResolve(false))
    }

    @Test
    fun `coordinates never leave the gradle cache`() {
        val base = FileUtil.createTempDirectory("lite", null)
        val home = File(base, "gradle").apply { mkdirs() }
        File(base, "outside/a/1/hash").mkdirs()
        File(base, "outside/a/1/hash/a-1.jar").writeText("")
        File(home, "caches/modules-2/files-2.1/org.x/a/1/hash").mkdirs()
        File(home, "caches/modules-2/files-2.1/org.x/a/1/hash/a-1.jar").writeText("")
        assertNotNull(GradleProjects.cachedJar(Coordinates("org.x", "a", "1"), home))
        assertNull(GradleProjects.cachedJar(Coordinates("../../../../outside", "a", "1"), home))
    }
}

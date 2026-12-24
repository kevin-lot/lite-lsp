package me.kevinlot.lite.kotlin

import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.kotlin.gradle.Coordinates
import me.kevinlot.lite.kotlin.gradle.GradleProjects
import me.kevinlot.lite.kotlin.gradle.MavenArtifact
import me.kevinlot.lite.kotlin.gradle.MavenGroup
import me.kevinlot.lite.kotlin.gradle.MavenVersion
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
        val inside = Coordinates(MavenGroup("org.x"), MavenArtifact("a"), MavenVersion("1"))
        assertNotNull(GradleProjects.cachedJar(inside, home))
        assertThrows(IllegalArgumentException::class.java) { val _ = MavenGroup("../../../../outside") }
        val script = File(base, "build.gradle.kts")
        script.writeText("dependencies { implementation(\"../../../../outside:a:1\") }\n")
        assertEmpty(GradleProjects.jarsFor(script, home))
    }

    @Test
    fun `a part of the coordinates is one folder name`() {
        for (path in listOf("..", "a/b", "a\\b")) {
            assertNull(path, MavenGroup.parseOrNull(path))
            assertNull(path, MavenArtifact.parseOrNull(path))
            assertNull(path, MavenVersion.parseOrNull(path))
        }
        assertEquals(MavenGroup("org.x"), MavenGroup.parseOrNull("org.x"))
    }
}

package me.kevinlot.lite.kotlin

import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.kotlin.gradle.Coordinates
import me.kevinlot.lite.kotlin.gradle.GradleProjects
import java.io.File

/** The checks of the Kotlin hardening of SECURITY-REPORT.md (domain "files outside the project"). */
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
}

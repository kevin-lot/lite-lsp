package me.kevinlot.lite.kotlin

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.JarFileSystem
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import me.kevinlot.lite.core.attachedLibraries
import me.kevinlot.lite.kotlin.gradle.GradleProjects
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The libraries that the IDE gets for the loaded builds. */
@RunWith(JUnit4::class)
class KtLibrariesTest : BasePlatformTestCase() {
    @Test
    fun `jars are attached as classes`() {
        val base = FileUtil.createTempDirectory("lite", null)
        val jar = File(base, "dep-1.0.jar")
        ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("a.txt"))
            zip.closeEntry()
        }
        GradleProjects
            .getInstance(project)
            .setJarsForTests(listOf(jar, File(base, "gone-1.0.jar")))
        val root = JarFileSystem
            .getInstance()
            .refreshAndFindFileByPath("${jar.path}!/")
            ?: error("no jar at $jar")
        val library = attachedLibraries(project).single()
        assertEquals(
            "Gradle dependencies",
            library.presentableText,
        )
        assertEmpty(library.sourceRoots)
        // a file that another test opened can load the standard library of the machine at any time
        assertEquals(
            listOf(root),
            library.binaryRoots.filter { it.path.startsWith(base.path) },
        )
    }

    override fun tearDown() {
        try {
            GradleProjects
                .getInstance(project)
                .clearForTests()
        } finally {
            super.tearDown()
        }
    }
}

package me.kevinlot.lite.kotlin

import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.core.EnvironmentKey
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.methodOf
import me.kevinlot.lite.kotlin.gradle.GradleManifests
import me.kevinlot.lite.kotlin.gradle.GradleProjects
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The jars of a build, from the coordinates of its script and of its version catalog. */
@RunWith(JUnit4::class)
class KtGradleJarsTest : BasePlatformTestCase() {
    private val base by lazy { FileUtil.createTempDirectory("lite", null) }

    @Test
    fun `a catalog library with a version of its own`() = library("a = { module = \"org.x:a\", version = \"1\" }")

    @Test
    fun `a catalog library with a version of the catalog`() = library("a = { module = \"org.x:a\", version.ref = \"one\" }")

    @Test
    fun `a catalog library with its group and its name apart`() {
        library("a = { group = \"org.x\", name = \"a\", version.ref = \"one\" }")
    }

    @Test
    fun `a catalog library with its version first`() = library("a = { version.ref = \"one\", module = \"org.x:a\" }")

    @Test
    fun `a catalog library with its version in a nested table`() = library("a = { module = \"org.x:a\", version = { ref = \"one\" } }")

    @Test
    fun `a catalog library with no known version gives nothing`() {
        for (line in listOf("a = { module = \"org.x:a\" }", "a = { module = \"org.x:a\", version.ref = \"two\" }", "a = \"org.x:a\"")) {
            catalog(line)
            assertEmpty(line, jars("build.gradle.kts"))
        }
    }

    @Test
    fun `a catalog library written as a table`() = library("[libraries.a]\nmodule = \"org.x:a\"\nversion.ref = \"one\"")

    @Test
    fun `a catalog library written with dotted keys`() = library("a.module = \"org.x:a\"\na.version.ref = \"one\"")

    @Test
    fun `a catalog library written with one text`() = library("a = \"org.x:a:1\"")

    @Test
    fun `a catalog library written with quotes`() = library("\"a\" = { module = 'org.x:a', version.ref = 'one' }")

    @Test
    fun `a change of a catalog loads the scripts beside it and below it again`() {
        val stale = methodOf(GradleProjects::class.java, "staleKeys")
        val keys = listOf("/w/build.gradle.kts", "/w/app/build.gradle", "/web/build.gradle.kts", "/build.gradle.kts")
            .map(::EnvironmentKey)
            .toSet()

        fun reloaded(path: String) = stale.invoke(GradleProjects.getInstance(project), listOf(FilePath(path)), keys)
        assertTrue("libs.versions.toml" in GradleManifests().lockFiles)
        assertEquals(listOf("/w/build.gradle.kts", "/w/app/build.gradle").map(::EnvironmentKey), reloaded("/w/gradle/libs.versions.toml"))
        assertEquals(listOf(EnvironmentKey("/w/app/build.gradle")), reloaded("/w/app/build.gradle"))
        assertEquals(emptyList<EnvironmentKey>(), reloaded("/w/libs.versions.toml"))
    }

    @Test
    fun `a dependency of the script`() {
        cache("a")
        assertEquals(listOf("a-1.jar"), jars("build.gradle.kts", "dependencies { implementation(\"org.x:a:1\") }\n"))
    }

    @Test
    fun `a subproject has the libraries of the nearest catalog above it`() {
        cache("a")
        cache("b")
        catalog("a = { module = \"org.x:a\", version.ref = \"one\" }")
        assertEquals(listOf("a-1.jar"), jars("libs/app/build.gradle.kts"))
        catalog("b = { module = \"org.x:b\", version.ref = \"one\" }", "libs")
        assertEquals(listOf("b-1.jar"), jars("libs/app/build.gradle.kts"))
    }

    /** Puts version 1 of the module `org.x:`[artifact] in the Gradle cache. */
    private fun cache(artifact: String) {
        val folder = File(base, "home/caches/modules-2/files-2.1/org.x/$artifact/1/hash")
        folder.mkdirs()
        File(folder, "$artifact-1.jar").writeText("")
    }

    private fun catalog(
        library: String,
        folder: String = ".",
    ) {
        val file = File(base, "$folder/gradle/libs.versions.toml")
        file
            .parentFile
            .mkdirs()
        file.writeText("[versions]\none = \"1\"\n\n[libraries]\n$library\n")
    }

    /** The names of the jars that the build script at [path] gives. */
    private fun jars(
        path: String,
        text: String = "",
    ): List<String> {
        val script = File(base, path)
        script
            .parentFile
            .mkdirs()
        script.writeText(text)
        return GradleProjects
            .jarsFor(script, File(base, "home"))
            .map { it.name }
    }

    /** Checks that the jar of the module `org.x:a` is found when the catalog has [line] for it. */
    private fun library(line: String) {
        cache("a")
        catalog(line)
        assertEquals(listOf("a-1.jar"), jars("build.gradle.kts"))
    }
}

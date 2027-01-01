package me.kevinlot.lite.kotlin

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.PsiTestUtil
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
    fun `a build that writes its IntelliJ loads its scripts again`() {
        val inside = EnvironmentKey("/w/app/build.gradle.kts")
        val outside = EnvironmentKey("/web/build.gradle.kts")
        for ((path, expected) in mapOf(
            "/w/.intellijPlatform" to listOf(inside),
            "/w/.intellijPlatform/localPlatformArtifacts/IU-1" to listOf(inside),
            "/w/.intellijPlatform/localPlatformArtifacts/IU-1/bundledPlugin-a.xml" to listOf(inside),
            "/w/.intellijPlatform/sandbox/a.xml" to emptyList(),
            "/w/platform-path.txt" to emptyList(),
        )) {
            assertEquals(
                path,
                expected.isNotEmpty(),
                GradleManifests().isLockFile(FilePath(path)),
            )
            assertEquals(
                expected,
                methodOf(GradleProjects::class.java, "staleKeys").invoke(
                    GradleProjects.getInstance(project),
                    listOf(FilePath(path)),
                    setOf(inside, outside),
                ),
            )
        }
    }

    @Test
    fun `a catalog library with a rich version`() {
        library("a = { module = \"org.x:a\", version = { strictly = \"1\" } }")
        library("a = { module = \"org.x:a\", version = { strictly = \"[1, 2[\", prefer = \"1\" } }")
        library("a = { module = \"org.x:a\", version.require = \"1\" }")
    }

    @Test
    fun `a catalog library with a version of its own`() {
        library("a = { module = \"org.x:a\", version = \"1\" }")
    }

    @Test
    fun `a catalog library with a version of the catalog`() {
        library("a = { module = \"org.x:a\", version.ref = \"one\" }")
    }

    @Test
    fun `a catalog library with its group and its name apart`() {
        library("a = { group = \"org.x\", name = \"a\", version.ref = \"one\" }")
    }

    @Test
    fun `a catalog library with its version first`() {
        library("a = { version.ref = \"one\", module = \"org.x:a\" }")
    }

    @Test
    fun `a catalog library with its version in a nested table`() {
        library("a = { module = \"org.x:a\", version = { ref = \"one\" } }")
    }

    @Test
    fun `a catalog library with no known version gives nothing`() {
        for (line in listOf(
            "a = { module = \"org.x:a\" }",
            "a = { module = \"org.x:a\", version.ref = \"two\" }",
            "a = \"org.x:a\"",
        )) {
            catalog(line)
            assertEmpty(line, jars("build.gradle.kts"))
        }
    }

    @Test
    fun `a catalog library written as a table`() {
        library("[libraries.a]\nmodule = \"org.x:a\"\nversion.ref = \"one\"")
    }

    @Test
    fun `a catalog library written with dotted keys`() {
        library("a.module = \"org.x:a\"\na.version.ref = \"one\"")
    }

    @Test
    fun `a catalog library written with one text`() {
        library("a = \"org.x:a:1\"")
    }

    @Test
    fun `a catalog library written with quotes`() {
        library("\"a\" = { module = 'org.x:a', version.ref = 'one' }")
    }

    @Test
    fun `a change of a catalog loads the scripts beside it and below it again`() {
        val stale = methodOf(GradleProjects::class.java, "staleKeys")
        val keys = listOf(
            "/w/build.gradle.kts",
            "/w/app/build.gradle",
            "/web/build.gradle.kts",
            "/build.gradle.kts",
        )
            .map(::EnvironmentKey)
            .toSet()

        fun reloaded(path: String): Any? {
            return stale.invoke(
                GradleProjects.getInstance(project),
                listOf(FilePath(path)),
                keys,
            )
        }
        assertTrue(GradleManifests().isLockFile(FilePath("/w/gradle/libs.versions.toml")))
        assertEquals(
            listOf(
                "/w/build.gradle.kts",
                "/w/app/build.gradle",
            ).map(::EnvironmentKey),
            reloaded("/w/gradle/libs.versions.toml"),
        )
        assertEquals(
            listOf(EnvironmentKey("/w/app/build.gradle")),
            reloaded("/w/app/build.gradle"),
        )
        assertEquals(
            emptyList<EnvironmentKey>(),
            reloaded("/w/libs.versions.toml"),
        )
    }

    @Test
    fun `a dependency of the script`() {
        cache("a")
        assertEquals(
            listOf("a-1.jar"),
            jars(
                "build.gradle.kts",
                "dependencies { implementation(\"org.x:a:1\") }\n",
            ),
        )
    }

    @Test
    fun `a plugin project has the IntelliJ of its last build`() {
        platform("old", listOf("old"), lastBuild = 1_000)
        platform("new", listOf("new"), lastBuild = 2_000)
        assertEquals(
            listOf("new.jar"),
            jars("plugin/build.gradle.kts"),
        )
        // the cache of Gradle was cleaned
        File(base, "ide-new").deleteRecursively()
        assertEquals(
            listOf("old.jar"),
            jars("plugin/build.gradle.kts"),
        )
    }

    @Test
    fun `a plugin project has the jars of its IntelliJ`() {
        platform("new")
        assertEquals(
            listOf("core.jar", "psi.jar"),
            jars("plugin/app/build.gradle.kts"),
        )
    }

    @Test
    fun `a project in a plugin project does not have its IntelliJ`() {
        platform("new")
        val sample = File(base, "plugin/sample")
        sample.mkdirs()
        File(sample, "settings.gradle.kts").writeText("")
        assertEmpty(jars("plugin/sample/build.gradle.kts"))
    }

    @Test
    fun `a record names no folder that is not an IntelliJ and no jar out of it`() {
        File(base, "secret.jar").writeText("")
        platform(
            "new",
            listOf("core", "../../../../secret"),
        )
        assertEquals(
            listOf("core.jar"),
            jars("plugin/build.gradle.kts"),
        )
        File(base, "ide-new/product-info.json").delete()
        assertEmpty(jars("plugin/build.gradle.kts"))
    }

    @Test
    fun `a source set that is a content root has the script of its module`() {
        val source = File(base, "app/src/main/Main.kt")
        source
            .parentFile
            .mkdirs()
        source.writeText("")
        val script = File(base, "app/build.gradle.kts")
        script.writeText("")
        val roots = listOf(File(base, "app"), source.parentFile)
            .map { VfsUtil.findFileByIoFile(it, true) ?: error("no folder at $it") }
        roots.forEach { PsiTestUtil.addContentRoot(module, it) }
        try {
            assertEquals(
                script.path,
                methodOf(GradleProjects::class.java, "keyOf")
                    .invoke(
                        GradleProjects.getInstance(project),
                        VfsUtil.findFileByIoFile(source, true),
                    ),
            )
        } finally {
            roots.forEach { PsiTestUtil.removeContentEntry(module, it) }
        }
    }

    @Test
    fun `a subproject far below the catalog has its libraries`() {
        cache("a")
        catalog("a = { module = \"org.x:a\", version.ref = \"one\" }")
        assertEquals(
            listOf("a-1.jar"),
            jars("a/b/c/d/e/f/g/h/build.gradle.kts"),
        )
    }

    @Test
    fun `a subproject has the libraries of the nearest catalog above it`() {
        cache("a")
        cache("b")
        catalog("a = { module = \"org.x:a\", version.ref = \"one\" }")
        assertEquals(
            listOf("a-1.jar"),
            jars("libs/app/build.gradle.kts"),
        )
        catalog(
            "b = { module = \"org.x:b\", version.ref = \"one\" }",
            "libs",
        )
        assertEquals(
            listOf("b-1.jar"),
            jars("libs/app/build.gradle.kts"),
        )
    }

    @Test
    fun `the newest standard library is the release and not its preview`() {
        val folder = File(
            base,
            "home/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib",
        )
        for (version in listOf(
            "2.1.0",
            "2.1.0-Beta1",
            "2.1.0-RC2",
            "2.0.21",
        )) {
            val jar = File(
                folder,
                "$version/hash/kotlin-stdlib-$version.jar",
            )
            jar
                .parentFile
                .mkdirs()
            jar.writeText("")
        }
        assertEquals(
            listOf("kotlin-stdlib-2.1.0.jar"),
            jars("build.gradle.kts"),
        )
    }

    /** Puts version 1 of the module `org.x:`[artifact] in the Gradle cache. */
    private fun cache(artifact: String) {
        val folder = File(
            base,
            "home/caches/modules-2/files-2.1/org.x/$artifact/1/hash",
        )
        folder.mkdirs()
        File(folder, "$artifact-1.jar").writeText("")
    }

    private fun catalog(
        library: String,
        folder: String = ".",
    ) {
        val file = File(
            base,
            "$folder/gradle/libs.versions.toml",
        )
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
        assertEquals(
            listOf("a-1.jar"),
            jars("build.gradle.kts"),
        )
    }

    /** Puts an IntelliJ and its record in the project `plugin`. */
    private fun platform(
        name: String,
        jars: List<String> = listOf("core", "psi"),
        lastBuild: Long = 1_000,
    ) {
        val home = File(base, "ide-$name")
        val record = File(
            base,
            "plugin/.intellijPlatform/localPlatformArtifacts/$name",
        )
        File(home, "plugins/java/lib").mkdirs()
        record.mkdirs()
        File(home, "product-info.json").writeText("{}")
        File(base, "plugin/settings.gradle.kts").writeText("")
        val artifacts = jars.joinToString(
            "\n",
        ) {
            File(home, "plugins/java/lib/$it.jar").writeText("")
            "<artifact name=\"$it\" ext=\"jar\" conf=\"default\" url=\"plugins/java/lib\" />"
        }
        File(record, "bundledPlugin-$name.xml").writeText(
            "$artifacts\n<artifact name=\"/ide\" ext=\"directory\" conf=\"default\" />\n"
            + "<artifact name=\"gone\" ext=\"jar\" conf=\"default\" url=\"lib\" />\n",
        )
        val path = File(record, "platform-path.txt")
        path.writeText(home.path)
        assertTrue(path.setLastModified(lastBuild))
    }
}

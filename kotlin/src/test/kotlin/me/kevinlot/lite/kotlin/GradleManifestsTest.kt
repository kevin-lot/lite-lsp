package me.kevinlot.lite.kotlin

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rootsBelow
import me.kevinlot.lite.kotlin.gradle.GradleManifests
import me.kevinlot.lite.kotlin.gradle.MavenManifests
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class GradleManifestsTest : BasePlatformTestCase() {
    @Test
    fun `a Gradle project gives its source sets and build out`() {
        val manifest = myFixture
            .addFileToProject(
                "app/build.gradle.kts",
                "plugins { kotlin(\"jvm\") }\n",
            )
            .virtualFile
        listOf(
            "src/main/kotlin/A.kt",
            "src/main/resources/a.txt",
            "src/test/kotlin/B.kt",
            "build/classes/x",
            ".gradle/y",
        ).forEach { myFixture.addFileToProject("app/$it", "") }
        assertEquals(
            listOf(
                "EXCLUDED .gradle",
                "EXCLUDED build",
                "RESOURCE src/main/resources",
                "SOURCE src/main/kotlin",
                "TEST src/test/kotlin",
            ),
            GradleManifests().rootsBelow(manifest),
        )
    }

    @Test
    fun `a Maven project gives its source sets and target out`() {
        val manifest = myFixture
            .addFileToProject("svc/pom.xml", "<project/>")
            .virtualFile
        listOf(
            "src/main/java/A.java",
            "src/test/java/B.java",
            "target/classes/A.class",
        ).forEach { myFixture.addFileToProject("svc/$it", "") }
        myFixture.addFileToProject(
            "svc/target/generated-sources/annotations/me/G.java",
            "package me;\nclass G {}",
        )
        assertEquals(
            listOf(
                "EXCLUDED target/classes",
                "GENERATED target/generated-sources/annotations",
                "SOURCE src/main/java",
                "TEST src/test/java",
            ),
            MavenManifests().rootsBelow(manifest),
        )
    }

    @Test
    fun `the folders its script names and the code it generated`() {
        val script = (
            "sourceSets.main {\n    java.srcDir(\"src/upstream/java\")\n    kotlin.srcDirs(\"gen\", 'more')\n}\n"
            + "sourceSets.test { java.srcDir(\"fixtures\") }\nval x = \"\${'$'}dir/no\"\n"
        )
        val manifest = myFixture
            .addFileToProject("lib/build.gradle", script)
            .virtualFile
        listOf(
            "src/upstream/java/A.java",
            "gen/B.kt",
            "more/C.kt",
            "fixtures/D.java",
            "build/tmp/x",
        ).forEach { myFixture.addFileToProject("lib/$it", "") }
        myFixture.addFileToProject(
            "lib/build/generated/parser/me/lite/P.java",
            "package me.lite;\nclass P {}",
        )
        assertEquals(
            listOf(
                "EXCLUDED build/tmp",
                "GENERATED build/generated/parser",
                "SOURCE gen",
                "SOURCE more",
                "SOURCE src/upstream/java",
                "TEST fixtures",
            ),
            GradleManifests().rootsBelow(manifest),
        )
    }
}

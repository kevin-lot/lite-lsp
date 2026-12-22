package me.kevinlot.lite.scala

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rootsBelow
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class SbtManifestsTest : BasePlatformTestCase() {
    @Test
    fun `an sbt project gives its source sets and targets`() {
        val manifest = myFixture
            .addFileToProject("load/build.sbt", "name := \"load\"\n")
            .virtualFile
        listOf(
            "src/main/scala/A.scala",
            "src/test/scala/B.scala",
            "src/test/resources/r.conf",
            "target/x",
            "project/target/y",
            "project/build.properties",
        )
            .forEach { myFixture.addFileToProject("load/$it", "") }
        assertEquals(
            listOf(
                "EXCLUDED project/target",
                "EXCLUDED target",
                "SOURCE src/main/scala",
                "TEST src/test/scala",
                "TEST_RESOURCE src/test/resources",
            ),
            SbtManifests().rootsBelow(manifest),
        )
    }
}

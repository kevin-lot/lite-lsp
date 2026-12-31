package me.kevinlot.lite.dart

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rootsBelow
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class PubManifestsTest : BasePlatformTestCase() {
    @Test
    fun `a package gives lib, bin, its tests and caches`() {
        val manifest = myFixture
            .addFileToProject("app/pubspec.yaml", "name: app\n")
            .virtualFile
        listOf(
            "lib/main.dart",
            "bin/cli.dart",
            "test/a_test.dart",
            "integration_test/b_test.dart",
            ".dart_tool/x",
            "build/y",
            "assets/a.json",
        )
            .forEach { myFixture.addFileToProject("app/$it", "") }
        assertEquals(
            listOf(
                "EXCLUDED .dart_tool",
                "EXCLUDED build",
                "SOURCE bin",
                "SOURCE lib",
                "TEST integration_test",
                "TEST test",
            ),
            PubManifests().rootsBelow(manifest),
        )
    }
}

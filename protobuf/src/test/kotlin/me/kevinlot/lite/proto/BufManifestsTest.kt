package me.kevinlot.lite.proto

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rootsBelow
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class BufManifestsTest : BasePlatformTestCase() {
    @Test
    fun `a v1 module is its own folder`() {
        val manifest = myFixture
            .addFileToProject(
                "b/buf.yaml",
                "version: v1\nlint:\n  use: [DEFAULT]\n",
            )
            .virtualFile
        assertEquals(
            listOf("SOURCE ."),
            BufManifests().rootsBelow(manifest),
        )
    }

    @Test
    fun `the modules around an empty line and a comment`() {
        val manifest = myFixture
            .addFileToProject(
                "c/buf.yaml",
                "version: v2\nmodules:\n  - path: a\n\n# more\n  - path: b\nlint:\n  path: c\n",
            )
            .virtualFile
        listOf("a/x.proto", "b/y.proto", "c/z.proto").forEach { myFixture.addFileToProject("c/$it", "") }
        assertEquals(
            listOf("SOURCE a", "SOURCE b"),
            BufManifests().rootsBelow(manifest),
        )
    }

    @Test
    fun `the modules of a v2 workspace`() {
        val manifest = myFixture
            .addFileToProject(
                "a/buf.yaml",
                "version: v2\nmodules:\n  - path: proto\n  - path: ./vendor/googleapis # vendored\nlint:\n  use: "
                + "[STANDARD]\n",
            )
            .virtualFile
        listOf(
            "proto/x.proto",
            "vendor/googleapis/y.proto",
        ).forEach { myFixture.addFileToProject("a/$it", "") }
        assertEquals(
            listOf(
                "SOURCE proto",
                "SOURCE vendor/googleapis",
            ),
            BufManifests().rootsBelow(manifest),
        )
    }
}

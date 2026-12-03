package me.kevinlot.lite.proto

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rootsBelow

class BufManifestsTest : BasePlatformTestCase() {
    fun `test the modules of a v2 workspace`() {
        val manifest = myFixture
            .addFileToProject(
                "a/buf.yaml",
                "version: v2\nmodules:\n  - path: proto\n  - path: ./vendor/googleapis # vendored\nlint:\n  use: [STANDARD]\n",
            )
            .virtualFile
        listOf("proto/x.proto", "vendor/googleapis/y.proto").forEach { myFixture.addFileToProject("a/$it", "") }
        assertEquals(listOf("SOURCE proto", "SOURCE vendor/googleapis"), BufManifests().rootsBelow(manifest))
    }

    fun `test a v1 module is its own folder`() {
        val manifest = myFixture.addFileToProject("b/buf.yaml", "version: v1\nlint:\n  use: [DEFAULT]\n").virtualFile
        assertEquals(listOf("SOURCE ."), BufManifests().rootsBelow(manifest))
    }
}

package me.kevinlot.lite.proto

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.rootsBelow

/** A hostile Buf manifest must not fill the memory or overflow the stack. */
class PbSecurityTest : BasePlatformTestCase() {
    /** A manifest of 1 GB must not fill the memory of the IDE. */
    fun `test a huge buf yaml is not read`() {
        val padding = "# padding\n".repeat((LiteFiles.MAX_BYTES / 10 + 1).toInt())
        val manifest = myFixture.addFileToProject("a/buf.yaml", "version: v2\n${padding}modules:\n  - path: proto\n").virtualFile
        myFixture.addFileToProject("a/proto/x.proto", "")
        assertEquals(listOf("SOURCE ."), BufManifests().rootsBelow(manifest))
    }

    /** A long list must not overflow the stack of the `modules:` regex. */
    fun `test a long module list does not overflow the stack`() {
        val modules = "  - path: proto\n".repeat(20_000)
        val manifest = myFixture.addFileToProject("a/buf.yaml", "version: v2\nmodules:\n$modules").virtualFile
        myFixture.addFileToProject("a/proto/x.proto", "")
        assertEquals(listOf("SOURCE proto"), BufManifests().rootsBelow(manifest))
    }
}

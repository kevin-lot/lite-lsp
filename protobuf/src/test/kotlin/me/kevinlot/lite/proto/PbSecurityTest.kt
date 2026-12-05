package me.kevinlot.lite.proto

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.rootsBelow

/** The proofs of the Protobuf findings of SECURITY-REPORT.md. */
class PbSecurityTest : BasePlatformTestCase() {
    /** S23: a manifest of the project is read whole, with no limit: a file of 1 GB fills the memory of the IDE. */
    fun `test a huge buf yaml is not read`() {
        val padding = "# padding\n".repeat((LiteFiles.MAX_BYTES / 10 + 1).toInt())
        val manifest = myFixture.addFileToProject("a/buf.yaml", "version: v2\n${padding}modules:\n  - path: proto\n").virtualFile
        myFixture.addFileToProject("a/proto/x.proto", "")
        assertEquals(listOf("SOURCE ."), BufManifests().rootsBelow(manifest))
    }

    /** S27: the `modules:` regex repeats a group for each line: a long list overflows the stack. */
    fun `test a long module list does not overflow the stack`() {
        val modules = "  - path: proto\n".repeat(20_000)
        val manifest = myFixture.addFileToProject("a/buf.yaml", "version: v2\nmodules:\n$modules").virtualFile
        myFixture.addFileToProject("a/proto/x.proto", "")
        assertEquals(listOf("SOURCE proto"), BufManifests().rootsBelow(manifest))
    }
}

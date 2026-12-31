package me.kevinlot.lite.proto

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.parseTime
import me.kevinlot.lite.core.rootsBelow
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * A hostile file must not freeze the IDE, and a hostile Buf manifest must not fill the memory or overflow the stack.
 */
@RunWith(JUnit4::class)
class PbSecurityTest : BasePlatformTestCase() {
    /** A manifest of 1 GB must not fill the memory of the IDE. */
    @Test
    fun `a huge buf yaml is not read`() {
        val padding = "# padding\n".repeat((LiteFiles.MAX_BYTES / 10 + 1).toInt())
        val manifest = myFixture
            .addFileToProject(
                "a/buf.yaml",
                "version: v2\n${padding}modules:\n  - path: proto\n",
            )
            .virtualFile
        myFixture.addFileToProject("a/proto/x.proto", "")
        assertEquals(
            listOf("SOURCE ."),
            BufManifests().rootsBelow(manifest),
        )
    }

    /** A long list must not overflow the stack of the `modules:` regex. */
    @Test
    fun `a long module list does not overflow the stack`() {
        val modules = "  - path: proto\n".repeat(20_000)
        val manifest = myFixture
            .addFileToProject(
                "a/buf.yaml",
                "version: v2\nmodules:\n$modules",
            )
            .virtualFile
        myFixture.addFileToProject("a/proto/x.proto", "")
        assertEquals(
            listOf("SOURCE proto"),
            BufManifests().rootsBelow(manifest),
        )
    }

    @Test
    fun `long chains parse in linear time`() {
        LinearTime(
            32_000,
            from = 2_000,
        ) { "package a" + ".a".repeat(it) }.check(::parseTime)
    }

    private fun parseTime(code: String): Long {
        return parseTime(project, PbLanguage, "a.proto", code)
    }
}

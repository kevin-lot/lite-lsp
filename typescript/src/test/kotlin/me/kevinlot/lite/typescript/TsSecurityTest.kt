package me.kevinlot.lite.typescript

import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.typescript.resolve.TsEnvironments
import java.io.File

/** The proofs of the TypeScript findings of SECURITY-REPORT.md (domain "files outside the project"). */
class TsSecurityTest : BasePlatformTestCase() {
    fun `test a dependency name never leaves node_modules`() {
        val base = FileUtil.createTempDirectory("lite", null)
        File(base, "outside").mkdirs()
        val project = File(base, "project/app")
        File(project, "node_modules/lib").mkdirs()
        val names = listOf("..", "../..", "../../../outside", "@scope/../../..", "lib/../..", "lib")
        File(project, "package.json").writeText(names.joinToString(", ", "{ \"dependencies\": { ", " } }") { "\"$it\": \"1\"" })
        assertEquals(listOf(File(project, "node_modules/lib").canonicalPath), TsEnvironments.packagesOf(project))
    }
}

package me.kevinlot.lite.typescript

import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.LiteLoads
import me.kevinlot.lite.core.runningLoad
import me.kevinlot.lite.typescript.resolve.TsEnvironments
import me.kevinlot.lite.typescript.resolve.TsProjectEnv
import java.io.File

/** The proofs of the TypeScript findings of SECURITY-REPORT.md. */
class TsSecurityTest : BasePlatformTestCase() {
    /**
     * S31: a manifest that changes while its project loads is not read again. The load may have read the files before the
     * change (`npm install` writes for seconds): its project keeps the old packages until the next change.
     */
    fun `test a change during a load is read after it`() {
        val root = FileUtil.createTempDirectory("lite", null)
        File(root, "package.json").writeText("{ \"dependencies\": { \"lib\": \"1\" } }")
        File(root, "node_modules/lib").mkdirs()
        val envs = TsEnvironments.getInstance(project)
        // the state of a load that read the project before `npm install` and is still running
        envs.setForTests(TsProjectEnv(root.path, emptyList(), null))
        val loads = LiteEnvironments::class.java.getDeclaredField("loads").apply { isAccessible = true }.get(envs) as LiteLoads
        val running = runningLoad(loads, root.path)
        envs.reload(listOf("${root.path}/package.json"))
        running()
        val deadline = System.currentTimeMillis() + 5_000
        while (envs.all().none { it.packages.isNotEmpty() } && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(listOf(File(root, "node_modules/lib").canonicalPath), envs.all().single { it.root == root.path }.packages)
    }

    fun `test a dependency name never leaves node_modules`() {
        val base = FileUtil.createTempDirectory("lite", null)
        File(base, "outside").mkdirs()
        val project = File(base, "project/app")
        File(project, "node_modules/lib").mkdirs()
        val names = listOf("..", "../..", "../../../outside", "@scope/../../..", "lib/../..", "lib")
        File(project, "package.json").writeText(names.joinToString(", ", "{ \"dependencies\": { ", " } }") { "\"$it\": \"1\"" })
        assertEquals(listOf(File(project, "node_modules/lib").canonicalPath), TsEnvironments.packagesOf(project))
    }

    /** S18: a link in `node_modules` to a folder outside the project makes this folder a library root, which the IDE indexes. */
    fun `test a link in node_modules leads only to a package of that name`() {
        val base = FileUtil.createTempDirectory("lite", null)
        val home = File(base, "home").apply { mkdirs() }
        File(home, "secret.txt").writeText("fake secret for a test\n")
        val linked = File(base, "linked").apply { mkdirs() }
        File(linked, "package.json").writeText("{ \"name\": \"linked\" }")
        val project = File(base, "project")
        File(project, "node_modules").mkdirs()
        File(project, "package.json").writeText("{ \"dependencies\": { \"home\": \"1\", \"linked\": \"1\" } }")
        java.nio.file.Files.createSymbolicLink(File(project, "node_modules/home").toPath(), home.toPath())
        java.nio.file.Files.createSymbolicLink(File(project, "node_modules/linked").toPath(), linked.toPath())
        assertEquals(listOf(linked.canonicalPath), TsEnvironments.packagesOf(project))
    }

    /** S21: a `workspaces` pattern out of the project makes the packages of another project library roots. */
    fun `test a workspace never leaves the project`() {
        val base = FileUtil.createTempDirectory("lite", null)
        val other = File(base, "other/app")
        File(other, "node_modules/lib").mkdirs()
        File(other, "node_modules/lib/package.json").writeText("{ \"name\": \"lib\" }")
        File(other, "package.json").writeText("{ \"dependencies\": { \"lib\": \"1\" } }")
        val project = File(base, "project").apply { mkdirs() }
        File(project, "package.json").writeText("{ \"workspaces\": [\"../other/*\", \"../other/app\"] }")
        assertEquals(emptyList<String>(), TsEnvironments.packagesOf(project))
    }
}

package me.kevinlot.lite.typescript

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rootsBelow
import me.kevinlot.lite.typescript.resolve.NpmManifests
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class NpmManifestsTest : BasePlatformTestCase() {
    @Test
    fun `a package gives src, its tests and build outputs`() {
        val manifest = myFixture
            .addFileToProject(
                "web/package.json",
                "{\"name\": \"web\"}",
            )
            .virtualFile
        listOf(
            "src/a.ts",
            "__tests__/a.test.ts",
            "dist/a.js",
            "coverage/x",
            "public/index.html",
        ).forEach { myFixture.addFileToProject("web/$it", "") }
        assertEquals(
            listOf(
                "EXCLUDED coverage",
                "EXCLUDED dist",
                "SOURCE src",
                "TEST __tests__",
            ),
            NpmManifests().rootsBelow(manifest),
        )
    }

    @Test
    fun `a rootDir of the package itself is no root`() {
        val manifest = myFixture
            .addFileToProject(
                "pkg/tsconfig.json",
                "{\"compilerOptions\": {\"rootDir\": \".\", \"outDir\": \"dist\"}}",
            )
            .virtualFile
        myFixture.addFileToProject("pkg/src/a.ts", "")
        assertEquals(
            listOf("SOURCE src"),
            NpmManifests().rootsBelow(manifest),
        )
    }

    @Test
    fun `the rootDir and outDir of its tsconfig`() {
        val manifest = myFixture
            .addFileToProject(
                "lib/tsconfig.json",
                "{\"compilerOptions\": {\"rootDir\": \"./lib\", \"outDir\": \"./lib-out/\"}}",
            )
            .virtualFile
        listOf("lib/a.ts", "lib-out/a.js").forEach { myFixture.addFileToProject("lib/$it", "") }
        assertEquals(
            listOf("EXCLUDED lib-out", "SOURCE lib"),
            NpmManifests().rootsBelow(manifest),
        )
    }
}

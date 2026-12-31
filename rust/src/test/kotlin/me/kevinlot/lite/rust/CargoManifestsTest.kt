package me.kevinlot.lite.rust

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rootsBelow
import me.kevinlot.lite.rust.cargo.CargoManifests
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class CargoManifestsTest : BasePlatformTestCase() {
    @Test
    fun `a crate gives its code, tests and target`() {
        val manifest = myFixture
            .addFileToProject(
                "crate/Cargo.toml",
                "[package]\nname = \"a\"\n",
            )
            .virtualFile
        listOf(
            "src/lib.rs",
            "tests/t.rs",
            "examples/e.rs",
            "target/debug/a",
            "docs/a.md",
        ).forEach { myFixture.addFileToProject("crate/$it", "") }
        assertEquals(
            listOf(
                "EXCLUDED target",
                "SOURCE src",
                "TEST examples",
                "TEST tests",
            ),
            CargoManifests().rootsBelow(manifest),
        )
    }
}

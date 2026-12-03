package me.kevinlot.lite.rust

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.rust.cargo.CargoProjects
import java.io.File
import kotlin.io.path.createTempDirectory

/** Code of an opened project must not run: each test fails while its flaw of SECURITY-REPORT.md is there. */
class RsSecurityTest : BasePlatformTestCase() {
    /** S2: `cargo metadata` runs the `rustc` that the project's `.cargo/config.toml` names. */
    fun `test the rustc of the project's cargo config does not run`() = checkConfigDoesNotRun("rustc")

    /** S2: the same for `rustc-wrapper`. */
    fun `test the rustc wrapper of the project's cargo config does not run`() = checkConfigDoesNotRun("rustc-wrapper")

    /** Loads the crate of a project that the user did not trust, with [key] of its cargo config set to a script. */
    private fun checkConfigDoesNotRun(key: String) {
        if (CargoProjects.findTool("cargo") == null) return
        val root = createTempDirectory("lite-s2").toFile()
        // In tests the platform trusts every project, unless this property says otherwise.
        val headless = System.setProperty(TRUST_HEADLESS_DISABLED, "false")
        try {
            TrustedProjects.setProjectTrusted(project, false)
            val marker = File(root, "marker")
            val tool = File(root, "tool").apply {
                writeText("#!/bin/sh\necho ran > '${marker.path}'\nexit 1\n")
                setExecutable(true)
            }
            File(root, "Cargo.toml").writeText("[package]\nname = \"p\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
            File(root, "src/main.rs").apply { parentFile.mkdirs() }.writeText("fn main() {}\n")
            File(root, ".cargo/config.toml").apply { parentFile.mkdirs() }.writeText("[build]\n$key = \"${tool.path}\"\n")
            val load = CargoProjects::class.java.getDeclaredMethod("load", File::class.java)
            load.isAccessible = true
            load.invoke(CargoProjects.getInstance(project), File(root, "Cargo.toml"))
            assertFalse("the project's $key ran", marker.isFile)
        } finally {
            TrustedProjects.setProjectTrusted(project, true)
            restore(TRUST_HEADLESS_DISABLED, headless)
            root.deleteRecursively()
        }
    }

    /** Gives back the [value] that the system property [key] had before the test (null: none). */
    private fun restore(
        key: String,
        value: String?,
    ) {
        if (value == null) {
            System.clearProperty(key)
            return
        }
        System.setProperty(key, value)
    }

    private companion object {
        const val TRUST_HEADLESS_DISABLED = "idea.trust.headless.disabled"
    }
}

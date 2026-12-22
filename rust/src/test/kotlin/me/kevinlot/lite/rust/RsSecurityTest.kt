package me.kevinlot.lite.rust

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import java.util.Collections
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.io.path.createTempDirectory
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.rust.cargo.CargoProjects
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Code of an opened project must not run: each test fails while its flaw is there. */
@RunWith(JUnit4::class)
class RsSecurityTest : BasePlatformTestCase() {
    private companion object {
        const val FAKE_TOKEN = "FAKE-TOKEN-1234"
        const val TRUST_HEADLESS_DISABLED = "idea.trust.headless.disabled"
    }

    /** An error of `cargo metadata` quotes the address of a git dependency: its token must not reach `idea.log`. */
    @Test
    fun `a token in a dependency address does not reach the log`() {
        if (CargoProjects.findTool("cargo") == null) return
        val root = createTempDirectory("lite").toFile()
        val logged = Collections.synchronizedList(mutableListOf<String>())
        val handler = object : Handler() {
            override fun close() = Unit

            override fun flush() = Unit

            override fun publish(record: LogRecord) {
                logged.add(record.message)
            }
        }
        val log = Logger.getLogger("")
        log.addHandler(handler)
        try {
            File(root, "Cargo.toml")
                .writeText(
                    "[package]\nname = \"p\"\nversion = \"0.1.0\"\nedition = \"2021\"\n\n"
                    + "[dependencies]\nx = { git = \"https://lite:$FAKE_TOKEN@127.0.0.1:9/x.git\" }\n",
                )
            File(root, "src/lib.rs")
                .apply { parentFile.mkdirs() }
                .writeText("")
            val run = CargoProjects::class
                .java
                .getDeclaredMethod("runCargoMetadata", String::class.java)
            run.isAccessible = true
            run.invoke(CargoProjects.getInstance(project), root.path)
            assertTrue("cargo failed without a log line", logged.any { "cargo metadata" in it })
            assertEmpty(logged.filter { FAKE_TOKEN in it })
            assertTrue("the address is not kept", logged.any { "https://***@127.0.0.1:9/x.git" in it })
        } finally {
            log.removeHandler(handler)
            root.deleteRecursively()
        }
    }

    /** In an untrusted project, the `rustc` that `.cargo/config.toml` names must not run. */
    @Test
    fun `the rustc of the project's cargo config does not run`() = checkConfigDoesNotRun("rustc")

    /** The same for `rustc-wrapper`. */
    @Test
    fun `the rustc wrapper of the project's cargo config does not run`() = checkConfigDoesNotRun("rustc-wrapper")

    /** Loads the crate of a project that the user did not trust, with [key] of its cargo config set to a script. */
    private fun checkConfigDoesNotRun(key: String) {
        if (CargoProjects.findTool("cargo") == null) return
        val root = createTempDirectory("lite").toFile()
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
            File(root, "src/main.rs")
                .apply { parentFile.mkdirs() }
                .writeText("fn main() {}\n")
            File(root, ".cargo/config.toml")
                .apply { parentFile.mkdirs() }
                .writeText("[build]\n$key = \"${tool.path}\"\n")
            val load = LiteEnvironments::class
                .java
                .getDeclaredMethod("load", String::class.java)
            load.isAccessible = true
            load.invoke(CargoProjects.getInstance(project), File(root, "Cargo.toml").path)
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
}

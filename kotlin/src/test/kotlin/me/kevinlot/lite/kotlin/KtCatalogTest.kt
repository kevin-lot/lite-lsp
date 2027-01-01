package me.kevinlot.lite.kotlin

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.targetsAt
import me.kevinlot.lite.core.usages
import me.kevinlot.lite.kotlin.psi.KtNameReferenceExpression
import me.kevinlot.lite.kotlin.resolve.KtCatalog
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class KtCatalogTest : BasePlatformTestCase() {
    private val catalog = """
        [versions]
        kotlin = "2.1.0"
        junit-jupiter = "5.11.0"

        [libraries]
        kotlin-stdlib = { module = "org.jetbrains.kotlin:kotlin-stdlib", version.ref = "kotlin" }
        junit_api = { module = "org.junit.jupiter:junit-jupiter-api", version.ref = "junit-jupiter" }
        junit-engine.module = "org.junit.jupiter:junit-jupiter-engine"
        "okio" = "com.squareup.okio:okio:3.9.0"

        [bundles]
        testing = ["junit_api", "junit-engine"]

        [plugins]
        kotlin-jvm = { id = "org.jetbrains.kotlin.jvm", version.ref = "kotlin" }
        """
        .trimIndent()

    @Test
    fun `a source file has no accessor`() {
        assertEquals(
            0,
            resolved(
                "val x = libs.kotlin.<caret>stdlib",
                "src/Main.kt",
            ),
        )
    }

    @Test
    fun `a value is no entry`() {
        assertNull(entry("module"))
    }

    @Test
    fun `bundle`() {
        assertEquals(
            1,
            resolved("dependencies { testImplementation(libs.bundles.<caret>testing) }"),
        )
    }

    @Test
    fun `call after an accessor is no entry`() {
        assertEquals(
            0,
            resolved("val x = libs.versions.kotlin.<caret>get()"),
        )
    }

    @Test
    fun `entry of a bundle`() {
        assertEquals(
            at("testing"),
            entry("bundles", "testing"),
        )
    }

    @Test
    fun `entry of a library`() {
        assertEquals(
            at("kotlin-stdlib"),
            entry("kotlin", "stdlib"),
        )
    }

    @Test
    fun `entry of a plugin`() {
        assertEquals(
            at("kotlin-jvm"),
            entry("plugins", "kotlin", "jvm"),
        )
    }

    @Test
    fun `entry of a table`() {
        val text = "[libraries.junit-api]\nmodule = \"org.junit.jupiter:junit-jupiter-api\"\n"
        val entries = KtCatalog.entries(myFixture.addFileToProject("gradle/libs.versions.toml", text))
        assertEquals(
            mapOf(listOf("junit", "api") to listOf(text.indexOf("junit-api"))),
            entries,
        )
    }

    @Test
    fun `entry of a version`() {
        assertEquals(
            at("junit-jupiter"),
            entry("versions", "junit", "jupiter"),
        )
    }

    @Test
    fun `entry with a dotted key`() {
        assertEquals(
            at("junit-engine"),
            entry("junit", "engine"),
        )
    }

    @Test
    fun `entry with a quoted key`() {
        assertEquals(at("okio\""), entry("okio"))
    }

    @Test
    fun `entry written with an underscore`() {
        assertEquals(at("junit_api"), entry("junit", "api"))
    }

    @Test
    fun `inner segment names the entries under it`() {
        assertEquals(
            2,
            resolved("val x = libs.<caret>junit.api"),
        )
    }

    @Test
    fun `library`() {
        assertEquals(
            1,
            resolved("dependencies { implementation(libs.kotlin.<caret>stdlib) }"),
        )
    }

    @Test
    fun `plugin`() {
        assertEquals(
            1,
            resolved("plugins { alias(libs.plugins.kotlin.<caret>jvm) }"),
        )
    }

    @Test
    fun `renamed segment`() {
        myFixture.addFileToProject("gradle/libs.versions.toml", catalog)
        val script = "val a = libs.kotlin.stdlib"
        val ref = myFixture
            .configureByText("build.gradle.kts", script)
            .findReferenceAt(script.indexOf("stdlib"))
            ?.element
            as KtNameReferenceExpression
        assertEquals(
            "core",
            KtCatalog.renamed(ref, "kotlin-core"),
        )
        assertNull(KtCatalog.renamed(ref, "kt-core"))
        assertNull(KtCatalog.renamed(ref, "kotlin-std-lib"))
    }

    @Test
    fun `script far below the catalog`() {
        assertEquals(
            1,
            resolved(
                "dependencies { implementation(libs.kotlin.<caret>stdlib) }",
                "a/b/c/d/e/f/g/h/build.gradle.kts",
            ),
        )
    }

    @Test
    fun `script of a subproject`() {
        assertEquals(
            1,
            resolved(
                "dependencies { implementation(libs.kotlin.<caret>stdlib) }",
                "app/build.gradle.kts",
            ),
        )
    }

    @Test
    fun `section segment names nothing`() {
        assertEquals(
            0,
            resolved("val x = libs.<caret>versions.kotlin"),
        )
    }

    @Test
    fun `unknown entry`() {
        assertEquals(
            0,
            resolved("val x = libs.kotlin.<caret>reflect"),
        )
    }

    @Test
    fun `usages of an entry are its accessors`() {
        val script = "val a = libs.kotlin.stdlib\nval b = libs.kotlin.stdlib\nval c = libs.okio\n"
        myFixture.addFileToProject("gradle/libs.versions.toml", catalog)
        val file = myFixture.addFileToProject("build.gradle.kts", script)
        val entry = targetsAt(file, script.indexOf("stdlib")).single()
        assertEquals(
            listOf("build.gradle.kts", "build.gradle.kts"),
            usages(entry),
        )
    }

    @Test
    fun `version`() {
        assertEquals(
            1,
            resolved("val v = libs.versions.junit.<caret>jupiter.get()"),
        )
    }

    private fun at(key: String): List<Int> {
        return listOf(catalog.indexOf(key))
    }

    private fun entry(vararg path: String): List<Int>? {
        return KtCatalog.entries(myFixture.addFileToProject("gradle/libs.versions.toml", catalog))[path.toList()]
    }

    /** The targets of the reference at `<caret>`; the catalog sits in `gradle/`, beside the script or above it. */
    private fun resolved(
        script: String,
        path: String = "build.gradle.kts",
    ): Int {
        myFixture.addFileToProject("gradle/libs.versions.toml", catalog)
        val file = myFixture.addFileToProject(path, script.replace("<caret>", ""))
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        return targetsAt(
            myFixture.file,
            script.indexOf("<caret>"),
        ).count(KtCatalog::isEntry)
    }
}

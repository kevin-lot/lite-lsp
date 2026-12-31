package me.kevinlot.lite.core

import org.junit.Assert.assertEquals
import org.junit.Test

class VersionCatalogTest {
    private val text = """
        [versions]
        one = "1"

        [libraries]
        a = { module = "org.x:a", version.ref = "one" }
        b.module = "org.x:b"
        b.version = "2"

        [bundles]
        all = ["a", "b"]

        [plugins]
        p = { id = "org.p", version = { ref = "one" } }

        [other]
        z.version.ref = "one"
        """
        .trimIndent()

    @Test
    fun `each declared name is where the catalog writes it`() {
        val names = VersionCatalog(text).declared
        assertEquals(
            listOf(
                "versions one",
                "libraries a",
                "libraries b",
                "libraries b",
                "bundles all",
                "plugins p",
            ),
            names.map { "${it.section.table} ${it.name}" },
        )
        assertEquals(
            names.map { it.name },
            names.map { it.range.substring(text) },
        )
    }

    @Test
    fun `libraries have the version of the catalog or their own`() {
        assertEquals(
            listOf("org.x:a:1", "org.x:b:2"),
            VersionCatalog(text).libraries.map { "${it.group}:${it.artifact}:${it.version}" },
        )
    }

    @Test
    fun `used names are the versions of the entries and the libraries of a bundle`() {
        val names = VersionCatalog(text).used
        assertEquals(
            listOf(
                "versions one",
                "libraries a",
                "libraries b",
                "versions one",
            ),
            names.map { "${it.section.table} ${it.name}" },
        )
        assertEquals(
            names.map { it.name },
            names.map { it.range.substring(text) },
        )
    }
}

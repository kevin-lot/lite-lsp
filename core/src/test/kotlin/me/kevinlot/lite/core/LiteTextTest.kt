package me.kevinlot.lite.core

import java.io.File
import java.net.URI
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What a project writes can be wrong: each read gives a failure, and no exception. */
class LiteTextTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `a file is inside a folder by where its links lead`() {
        val home = temporary.newFolder("home")
        val outside = temporary.newFolder("outside")
        val inside = File(home, "lib").apply { mkdirs() }
        val link = File(home, "link")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertTrue(LiteFiles.isInside(inside, home))
        assertFalse(LiteFiles.isInside(link, home))
    }

    @Test
    fun `a folder is no text`() {
        val folder = temporary.newFolder("folder")
        assertEquals(
            Outcome.Err(LiteFailure.NoRegularFile(
                FilePath(folder.path),
            )),
            LiteFiles.readText(folder),
        )
    }

    @Test
    fun `a wrong address`() {
        assertEquals(
            Outcome.Ok(URI("https://a.b/c")),
            LiteText.uri("https://a.b/c"),
        )
        assertEquals(
            Outcome.Err(LiteFailure.ParseUri("a b")),
            LiteText.uri("a b"),
        )
    }

    @Test
    fun `a wrong escape`() {
        assertEquals(
            Outcome.Ok("a b+c"),
            LiteText.decode("a%20b+c"),
        )
        assertEquals(
            Outcome.Err(LiteFailure.Decode("100%")),
            LiteText.decode("100%"),
        )
    }

    @Test
    fun `json that is broken or no object`() {
        assertTrue(LiteText.json("{\"a\": [1, 2]}") is Outcome.Ok)
        assertTrue(LiteText.json("// a\n{\"a\": 1 /* b */}\n// c") is Outcome.Ok)
        listOf(
            "",
            "[1]",
            "{\"a\": ",
            "[".repeat(100_000),
        ).forEach { assertTrue(LiteText.json(it) is Outcome.Err) }
    }
}

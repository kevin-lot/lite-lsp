package me.kevinlot.lite.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** The licenses of the imported code: MIT and Apache 2.0 ask for them in every copy. */
class LiteLicenseTest {
    /** The repository: the tests of a module run in its folder. */
    private val root = File("..").canonicalFile

    @Test
    fun `NOTICE names the license of every imported upstream`() {
        val notice = File(root, "NOTICE").readText()
        val licenses = root
            .listFiles()
            .orEmpty()
            .filter { it.isDirectory }
            .flatMap { module ->
                module
                    .listFiles { file -> file.name.startsWith("THIRD_PARTY_LICENSE-") }
                    .orEmpty()
                    .toList()
            }
            .map { it.relativeTo(root).path }
            .sorted()
        assertEquals(
            emptyList<String>(),
            licenses.filter { it !in notice },
        )
    }
}

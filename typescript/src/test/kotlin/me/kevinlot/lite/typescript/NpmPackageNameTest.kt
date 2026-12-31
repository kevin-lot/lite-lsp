package me.kevinlot.lite.typescript

import me.kevinlot.lite.typescript.resolve.NpmPackageName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class NpmPackageNameTest {
    @Test
    fun `a name is one part or a scope and one part`() {
        for (name in listOf("lib", "@types/node", "lodash.merge")) assertEquals(
            name,
            NpmPackageName.parseOrNull(name)?.value,
        )
    }

    @Test
    fun `a path is not a name`() {
        for (path in listOf(
            "",
            ".",
            "..",
            "@",
            "@.",
            "@..",
            "@@",
            "@scope",
            "@/lib",
            "@scope/..",
            "a/b",
            "@scope/a/b",
            "a\\b",
        )) {
            assertNull(path, NpmPackageName.parseOrNull(path))
        }
        assertThrows(
            IllegalArgumentException::class.java,
        ) { val _ = NpmPackageName("../lib") }
    }
}

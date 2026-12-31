package me.kevinlot.lite.formats

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class KdlTest : FmtTestCase() {
    @Test
    fun `node name after a brace or a semicolon`() {
        tokens(
            "a.kdl",
            "keybinds {\n    bind \"Ctrl g\" { SwitchToMode \"Locked\"; Detach; }\n}\n",
        ).let {
            assertEquals(
                listOf(
                    "keybinds",
                    "bind",
                    "SwitchToMode",
                    "Detach",
                ),
                it.of(Cat.KEY),
            )
        }
    }

    @Test
    fun `property with spaces around the equals sign`() {
        tokens(
            "a.kdl",
            "pane size = 1 name=\"x\" other\n",
        ).let {
            assertEquals(
                listOf("size", "name"),
                it.of(Cat.ATTRIBUTE),
            )
            assertEquals(listOf("pane"), it.of(Cat.KEY))
        }
    }

    private fun List<FoundToken>.of(cat: Cat): List<String> {
        return filter { it.cat == cat }.map { it.text }
    }
}

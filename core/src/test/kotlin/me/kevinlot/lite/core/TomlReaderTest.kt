package me.kevinlot.lite.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TomlReaderTest {
    @Test
    fun `a byte order mark is skipped`() {
        val entries = TomlReader("\uFEFF[a]\nb = 1\n").entries()
        assertEquals(listOf("a", "b"), entries.single().names)
    }

    @Test
    fun `a deep value stops, and what follows is read`() {
        for (open in listOf("[", "{a=")) {
            val entries = TomlReader("a = " + open.repeat(50_000) + "\n" + "}]".repeat(50_000) + "\n[b]\nc = 1\n")
                .entries()
            assertEquals(listOf("b", "c"), entries.last().names)
        }
    }

    @Test
    fun `tables, dotted keys and inline tables give one path`() {
        val entries = TomlReader(
                "# c\n[a.\"b.c\"]\nx.y = { z = [1, \"two\", { w = 'three' }], q = true } # t\n[[bin]]\nname = "
                + "\"\"\"\nmulti\"\"\"\n"
                + "broken line\nok = 1\n",
            )
            .entries()
        assertEquals(
            listOf(
                "a/b.c/x/y/z",
                "a/b.c/x/y/q",
                "bin/name",
                "bin/ok",
            ),
            entries.map { it.names.joinToString("/") },
        )
        val items = (entries.first().value as TomlValue.Array).items
        assertEquals(
            listOf("two"),
            items.filterIsInstance<TomlValue.Text>().map { it.text },
        )
        assertEquals(
            "three",
            ((items.last() as TomlValue.Table).entries.single().value as TomlValue.Text).text,
        )
        assertEquals(
            "\nmulti",
            (entries[2].value as TomlValue.Text).text,
        )
    }
}

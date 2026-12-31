package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.formats.config.Yaml
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class YamlTest : FmtTestCase() {
    private val script = "steps:\n  - run: |\n      key: true # c\n      cmd 2>&1\n      rm *.log\n  - name: next\n"

    @Test
    fun `a plain scalar of very many words does not overflow the regex stack`() {
        val long = "word ".repeat(20_000) + "end"
        assertToken(yaml("k: $long\n"), Cat.WORD, long)
    }

    @Test
    fun `alias after a tag and in a flow sequence`() {
        check(TestFile(
            "a.yml",
            "base: !!map &<def>d\n  a: 1\nuse: *<ref>d\n",
        ))
        check(TestFile(
            "b.yml",
            "a: &<def>x 1\nb: [1, *<ref>x]\n",
        ))
    }

    @Test
    fun `anchors and aliases only at the start of a node`() {
        val text = (
            "url: http://x.io/p?a=1&b=2\nglob: src/*.ts\nrun: make && rm *.o\nbase: &b\n  k: 1\nuse: *b\n"
            + "list: [*b, &c x]\ntagged: !!str &d \"v\"\n"
        )
        yaml(text).let {
            assertEquals(
                listOf("&b", "&c", "&d"),
                it.of(Cat.DECL),
            )
            assertEquals(listOf("*b", "*b"), it.of(Cat.VARIABLE))
            assertToken(it, Cat.WORD, "http://x.io/p?a=1&b=2")
            assertToken(it, Cat.WORD, "src/*.ts")
            assertToken(it, Cat.WORD, "make && rm *.o")
            assertToken(it, Cat.STRING, "\"v\"")
        }
        val expected = Anchors(
            listOf("&b\n", "&c", "&d").map { text.indexOf(it) + 1 },
            listOf("*b\n", "*b,").map { text.indexOf(it) + 1 },
        )
        assertEquals(expected, anchors(text))
    }

    @Test
    fun `apostrophe in a plain scalar opens no string`() {
        yaml("description: Don't do this\nother: 'yes'\nlist: ['a', \"b\"]\n- 'item'\n").let {
            assertToken(it, Cat.WORD, "Don't do this")
            assertEquals(
                listOf("'yes'", "'a'", "\"b\"", "'item'"),
                it.of(Cat.STRING),
            )
        }
    }

    @Test
    fun `block scalar body is plain text`() {
        assertEquals(
            listOf(
                FoundToken(Cat.KEY, "steps"),
                FoundToken(Cat.OPERATOR, ":"),
                FoundToken(Cat.OPERATOR, "-"),
                FoundToken(Cat.KEY, "run"),
                FoundToken(Cat.OPERATOR, ":"),
                FoundToken(Cat.OPERATOR, "|"),
                FoundToken(
                    Cat.TEXT,
                    "key: true # c\n      cmd 2>&1\n      rm *.log",
                ),
                FoundToken(Cat.OPERATOR, "-"),
                FoundToken(Cat.KEY, "name"),
                FoundToken(Cat.OPERATOR, ":"),
                FoundToken(Cat.WORD, "next"),
            ),
            yaml(script),
        )
    }

    @Test
    fun `block scalar ends at the first line that is not deeper than its key`() {
        yaml("a:\n  b: >\n    one\n\n      two: 2\n    # three\n  c: 3\n- |\n  item\n- last\n").let {
            assertEquals(
                listOf(
                    "one\n\n      two: 2\n    # three",
                    "item",
                ),
                it.of(Cat.TEXT),
            )
            assertEquals(listOf("a", "b", "c"), it.of(Cat.KEY))
            assertToken(it, Cat.WORD, "last")
        }
    }

    @Test
    fun `block scalar indicators`() {
        yaml("a: |-\n  x: 1\nb: >+\n  y: 2\nc: |2\n    z: 3\nd: >2- # c\n  w: 4\ne: 1\n").let {
            assertEquals(
                listOf("a", "b", "c", "d", "e"),
                it.of(Cat.KEY),
            )
            assertEquals(
                listOf("x: 1", "y: 2", "z: 3", "w: 4"),
                it.of(Cat.TEXT),
            )
            assertEquals(
                listOf("|-", ">+", "|2", ">2-"),
                it.of(Cat.OPERATOR).filter { op -> op != ":" },
            )
            assertToken(it, Cat.COMMENT, "# c")
        }
    }

    @Test
    fun `block scalar of a sequence item key starts deeper than the key`() {
        yaml("- run: |\n  name: x\n").let { assertEquals(listOf("run", "name"), it.of(Cat.KEY)) }
    }

    @Test
    fun `json style flow mapping`() {
        yaml("{\"a\":\"b\", \"c\": 'd'}\n").let {
            assertEquals(
                listOf("\"a\"", "\"b\"", "'d'"),
                it.of(Cat.STRING),
            )
            assertEquals(listOf("\"c\""), it.of(Cat.KEY))
        }
    }

    @Test
    fun `lexer restarts at a block scalar body and after it`() {
        val lexer = Yaml.lexer()
        lexer.start(
            script,
            script.indexOf("key: true"),
            script.length,
            0,
        )
        assertEquals(
            Cat.TEXT,
            (lexer.tokenType as FmtToken).cat,
        )
        assertEquals(
            script.indexOf("\n  - name"),
            lexer.tokenEnd,
        )
        lexer.start(
            script,
            script.indexOf("name"),
            script.length,
            0,
        )
        assertEquals(
            Cat.KEY,
            (lexer.tokenType as FmtToken).cat,
        )
    }

    @Test
    fun `no anchor nor alias in a block scalar, a comment or a string`() {
        val text = "base: &real 1\nrun: |\n  cmd 2>&1 &bg\n  rm *.log *real\n# &c *real\ns: \"&d *real\"\nuse: *real\n"
        assertEquals(
            Anchors(
                listOf(text.indexOf("real")),
                listOf(text.lastIndexOf("real")),
            ),
            anchors(text),
        )
    }

    @Test
    fun `number and constant only as a whole scalar`() {
        yaml(
                "version: 1.2.3\ndate: 2024-01-15\nmsg: it is true or null\nn: 42 # c\nf: -1.5e3\nb: true\nl: [1, "
                + "false, 2x]\nm: {k: "
                + "null}\nz: ~\nt: 12:30\n",
            )
            .let {
                assertEquals(
                    listOf("42", "-1.5e3", "1"),
                    it.of(Cat.NUMBER),
                )
                assertEquals(
                    listOf("true", "false", "null", "~"),
                    it.of(Cat.CONSTANT),
                )
                assertEquals(
                    listOf(
                        "1.2.3",
                        "2024-01-15",
                        "it is true or null",
                        "2x",
                        "12:30",
                    ),
                    it.of(Cat.WORD),
                )
            }
    }

    @Test
    fun `plain scalar stops before a comment and a mapping colon`() {
        yaml("a: b c # d\ne: f#g:h\n").let {
            assertEquals(listOf("b c", "f#g:h"), it.of(Cat.WORD))
            assertEquals(listOf("a", "e"), it.of(Cat.KEY))
            assertToken(it, Cat.COMMENT, "# d")
        }
    }

    @Test
    fun `quoted scalar over several lines`() {
        yaml("a: \"first \\\" one\n  second: line\"\nb: 'one\n  two: ''x'' three'\nc: 1\n").let {
            assertEquals(
                listOf(
                    "\"first \\\" one\n  second: line\"",
                    "'one\n  two: ''x'' three'",
                ),
                it.of(Cat.STRING),
            )
            assertEquals(listOf("a", "b", "c"), it.of(Cat.KEY))
        }
    }

    @Test
    fun `quotes of a github expression open no string`() {
        assertEquals(
            emptyList<String>(),
            yaml("if: \${{ github.ref == 'refs/heads/main' }}\n").of(Cat.STRING),
        )
    }

    /** Offsets of the anchor declarations and of the alias references the linker finds in [text]. */
    private fun anchors(text: String): Anchors {
        val links = Fmt.links(myFixture.configureByText("a.yml", text))
        val aliases = links
            .refs
            .filter { ref -> ref.keys.any { it.kind == "anchor" } }
        val declarations = links
            .decls
            .filter { it.key.kind == "anchor" }
        return Anchors(
            declarations.map { it.range.startOffset },
            aliases.map { it.range.startOffset },
        )
    }

    private fun yaml(text: String): List<FoundToken> {
        return tokens("a.yml", text)
    }

    private fun List<FoundToken>.of(cat: Cat): List<String> {
        return filter { it.cat == cat }.map { it.text }
    }

    private data class Anchors(
        val declarations: List<Int>,
        val aliases: List<Int>,
    )
}

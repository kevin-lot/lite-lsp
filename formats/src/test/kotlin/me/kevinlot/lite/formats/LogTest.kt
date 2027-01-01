package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.withFileAbove
import me.kevinlot.lite.formats.data.Log
import me.kevinlot.lite.formats.data.LogTarget
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class LogTest : FmtTestCase() {
    private val source = "package com.foo\n\nclass Bar {\n    fun run() {\n        error(\"x\")\n    }\n}\n"

    @Test
    fun `a host and a port name no file`() {
        assertEmpty(targets(
            "INFO listening on <ref>example.com:8080\n",
        ))
    }

    @Test
    fun `a line past the end is kept as written`() {
        assertEquals(
            listOf("src/a.ts:99:1"),
            targets(
                "<ref>src/a.ts:99\n",
                TestFile("src/a.ts", "let a\n"),
            ),
        )
    }

    /** A long path in a log line must not overflow the stack of the regex of the links. */
    @Test
    fun `a long path does not overflow the stack`() {
        val file = myFixture.configureByText(
            "app.log",
            "ERROR " + "a/".repeat(5_000) + "x.kt:1\n",
        )
        assertEquals(1, Fmt.links(file).refs.size)
    }

    @Test
    fun `a relative path never leads above the project`() {
        myFixture.withFileAbove(
            TestFile("etc/app.conf", "port=1\n"),
        ) { assertEmpty(targets("ERROR <ref>etc/app.conf:1\n")) }
    }

    @Test
    fun `a stack trace keeps the level of its event`() {
        assertEquals(
            listOf(
                "ERROR",
                "ERROR",
                "ERROR",
                "ERROR",
                "INFO",
                "LINE",
            ),
            levels(
                "ERROR failed\njava.lang.IllegalStateException: no\n\tat com.foo.Bar.run(Bar.kt:3)\nCaused by: "
                + "java.io.IOException\n"
                + "INFO next\nplain\n",
            ),
        )
    }

    @Test
    fun `a time is no path`() {
        val links = Fmt.links(myFixture.configureByText(
            "app.log",
            "2024-01-01T10:00:00.123Z INFO v1.2.3 at 10.0.0.1:8080\n",
        ))
        assertEmpty(links.refs)
    }

    @Test
    fun `absolute path of another machine`() {
        assertEquals(
            listOf("web/src/app/list.ts:2:3"),
            targets(
                "    at load (<ref>/app/web/src/app/list.ts:2:3)\n",
                TestFile(
                    "web/src/app/list.ts",
                    "function load() {\n  return 1\n}\n",
                ),
                TestFile("other/list.ts", "x\n"),
            ),
        )
    }

    @Test
    fun `an error without a level word`() {
        assertEquals(
            listOf(
                "ERROR",
                "ERROR",
                "ERROR",
                "LINE",
                "ERROR",
                "ERROR",
            ),
            levels(
                "Traceback (most recent call last):\n  File \"app.py\", line 3, in <module>\nValueError: bad\n"
                + "after\nthread 'main' "
                + "panicked at src/main.rs:2:5:\n  boom\n",
            ),
        )
    }

    @Test
    fun `compiler position in parentheses`() {
        assertEquals(
            listOf("src/a.ts:2:1"),
            targets(
                "<ref>src/a.ts(2,1): error TS2322: no\n",
                TestFile("src/a.ts", "let a\nconst b = 1\n"),
            ),
        )
    }

    @Test
    fun `frame of an inner class and a module`() {
        assertEquals(
            listOf("src/main/kotlin/com/foo/Bar.kt:4:1"),
            targets(
                "\tat app//com.foo.Bar\$run\$1.invoke(<ref>Bar.kt:4)\n",
                TestFile("src/main/kotlin/com/foo/Bar.kt", source),
                TestFile("other/com/baz/Bar.kt", source),
            ),
        )
    }

    @Test
    fun `frame of an unknown package lists every file of that name`() {
        assertEquals(
            2,
            targets(
                "\tat org.x.Bar.run(<ref>Bar.kt:3)\n",
                TestFile("a/Bar.kt", source),
                TestFile("b/Bar.kt", source),
            ).size,
        )
    }

    @Test
    fun `frame of the jvm`() {
        assertEquals(
            listOf("src/main/kotlin/com/foo/Bar.kt:5:1"),
            targets(
                "ERROR x\n\tat com.foo.Bar.run(<ref>Bar.kt:5)\n",
                TestFile("src/main/kotlin/com/foo/Bar.kt", source),
                TestFile("other/com/baz/Bar.kt", source),
            ),
        )
    }

    @Test
    fun `keyed and bracketed levels`() {
        assertEquals(
            listOf(
                "ERROR",
                "WARNING",
                "INFO",
                "DEBUG",
                "WARNING",
                "ERROR",
            ),
            levels(
                "{\"level\":\"error\",\"msg\":\"x\"}\nts=1 level=warn msg=y\n{\"severity\": \"INFO\"}\nlvl=debug\n"
                + "[warning] z\n"
                + "error[E0308]: mismatched types\n",
            ),
        )
    }

    @Test
    fun `level words`() {
        assertEquals(
            listOf(
                "ERROR",
                "WARNING",
                "INFO",
                "DEBUG",
                "ERROR",
                "LINE",
            ),
            levels(
                "2024-01-01 10:00:00 ERROR boom\n10:00 WARN slow\n[main] INFO ok\nTRACE x\nnpm ERR! code 1\nplain "
                + "text\n",
            ),
        )
    }

    @Test
    fun `lexing restarts inside a stack trace`() {
        val text = "WARN slow\n  detail one\n\n  detail two\nplain\n  under plain\n"
        val lexer = Log.lexer()

        fun at(marker: String): String? {
            lexer.start(
                text,
                text.indexOf(marker),
                text.length,
                0,
            )
            return (lexer.tokenType as? FmtToken)?.cat?.name
        }
        assertEquals(
            listOf(
                "LOG_WARNING",
                "LOG_WARNING",
                "LOG_LINE",
                "LOG_LINE",
            ),
            listOf(
                "detail one",
                "detail two",
                "plain",
                "under plain",
            ).map(::at),
        )
    }

    @Test
    fun `python frame`() {
        assertEquals(
            listOf("svc/app.py:2:1"),
            targets(
                "  File \"<ref>svc/app.py\", line 2, in run\n",
                TestFile(
                    "svc/app.py",
                    "def run():\n    raise ValueError()\n",
                ),
            ),
        )
    }

    @Test
    fun `relative path with a line and a column`() {
        assertEquals(
            listOf("src/main.rs:2:12"),
            targets(
                "thread 'main' panicked at <ref>src/main.rs:2:12:\n",
                TestFile(
                    "src/main.rs",
                    "fn main() {\n    panic!(\"boom\");\n}\n",
                ),
            ),
        )
    }

    @Test
    fun `the first level of a line wins`() {
        assertEquals(
            listOf("INFO", "LINE"),
            levels("INFO no ERROR here\nan error in lower case is no level\n"),
        )
    }

    private fun levels(text: String): List<String> {
        return tokens("app.log", text).map { it.cat?.name?.removePrefix("LOG_").orEmpty() }
    }

    /** The files and lines the reference at `<ref>` of [log] leads to. */
    private fun targets(
        log: String,
        vararg files: TestFile,
    ): List<String> {
        return resolve
            .targets(*files, TestFile("logs/app.log", log))
            .filterIsInstance<LogTarget>()
            .map { "${it.containingFile.virtualFile.path.removePrefix("/src/")}:${it.line}:${it.column}" }
    }
}

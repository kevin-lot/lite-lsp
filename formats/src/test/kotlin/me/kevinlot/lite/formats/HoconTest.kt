package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class HoconTest : FmtTestCase() {
    @Test
    fun `classpath include`() {
        check(
            TestFile(
                "src/main/resources/defaults.conf",
                "a = 1",
            ),
            TestFile(
                "conf/application.conf",
                "include classpath(\"<ref>defaults.conf\")\n",
            ),
        )
    }

    @Test
    fun `classpath include next to the file`() {
        check(
            TestFile("app/db.conf", "a = 1"),
            TestFile("a/db.conf", "a = 2"),
            TestFile(
                "app/application.conf",
                "include classpath(\"<ref>db.conf\")\n",
            ),
        )
    }

    @Test
    fun `classpath include with folders`() {
        check(
            TestFile(
                "src/main/resources/conf/db.conf",
                "a = 1",
            ),
            TestFile("other/db.conf", "a = 2"),
            TestFile(
                "app/application.conf",
                "include classpath(\"<ref>conf/db.conf\")\n",
            ),
        )
    }

    @Test
    fun `each segment of a mixed path is a key`() {
        tokens(
            "application.conf",
            "foo.\"bar.baz\".qux = 1\n",
        ).let {
            assertToken(it, Cat.KEY, "foo")
            assertToken(it, Cat.KEY, "\"bar.baz\"")
            assertToken(it, Cat.KEY, "qux")
        }
    }

    @Test
    fun `key of a block named by a mixed path`() {
        check(TestFile(
            "application.conf",
            "foo.\"a.b\" {\n  <def>c = 1\n}\nx = \${foo.\"a.b\".<ref>c}\n",
        ))
    }

    @Test
    fun `key of a classpath include wins over the project`() {
        check(
            TestFile("a/other.conf", "port = 1"),
            TestFile(
                "src/main/resources/defaults.conf",
                "<def>port = 2",
            ),
            TestFile(
                "conf/application.conf",
                "include classpath(\"defaults.conf\")\nurl = \${<ref>port}\n",
            ),
        )
    }

    @Test
    fun `plain segment before a quoted one`() {
        check(TestFile(
            "application.conf",
            "<def>foo.\"bar.baz\" = 1\nx = \${<ref>foo.\"bar.baz\"}\n",
        ))
    }

    @Test
    fun `quoted segment after a plain one`() {
        check(TestFile(
            "application.conf",
            "foo.\"<def>bar.baz\" = 1\nx = \${foo.\"<ref>bar.baz\"}\n",
        ))
    }

    @Test
    fun `quoted segment is not a top-level key`() {
        myFixture.configureByText(
            "application.conf",
            "foo.\"bar.baz\" = 1\n",
        )
        assertEquals(
            listOf("key:foo", "key:foo.bar.baz"),
            Fmt.links(myFixture.file).decls.map { it.key.value },
        )
    }

    @Test
    fun `required classpath include without extension`() {
        check(
            TestFile("lib/reference.conf", "a = 1"),
            TestFile(
                "application.conf",
                "include required(classpath(\"<ref>reference\"))\n",
            ),
        )
    }
}

package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.formats.config.Ini
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class PropertiesTest : FmtTestCase() {
    @Test
    fun `a continued value is not a key nor a comment`() {
        assertEquals(
            listOf(
                "KEY:list",
                "OPERATOR:=",
                "STRING:a,",
                "CONSTANT:\\",
                "STRING:b=c,",
                "CONSTANT:\\",
                "STRING:#d",
                "KEY:next",
                "OPERATOR:=",
                "STRING:1",
            ),
            kinds("list = a,\\\n    b=c,\\\n    #d\nnext=1\n"),
        )
    }

    @Test
    fun `a key alone and an empty value`() {
        assertEquals(
            listOf("KEY:alone", "KEY:empty", "OPERATOR:="),
            kinds("alone\nempty=\n"),
        )
    }

    @Test
    fun `a placeholder in a comment or a key is not a reference`() {
        myFixture.configureByText(
            "a.properties",
            "x=1\n# \${x}\n\${x}=2\n",
        )
        assertEmpty(Fmt.links(myFixture.file).refs)
    }

    @Test
    fun `an escaped backslash does not continue the line`() {
        assertEquals(
            listOf(
                "KEY:path",
                "OPERATOR:=",
                "STRING:c:",
                "CONSTANT:\\\\",
                "KEY:k",
                "OPERATOR:=",
                "STRING:v",
            ),
            kinds("path=c:\\\\\nk=v\n"),
        )
    }

    @Test
    fun `both comment markers, only at the start of a line`() {
        assertEquals(
            listOf(
                "COMMENT:# one",
                "COMMENT:! two",
                "KEY:k",
                "OPERATOR:=",
                "STRING:v",
                "STRING:#",
                "STRING:not",
                "STRING:!one",
            ),
            kinds("# one\n  ! two\nk=v # not !one\n"),
        )
    }

    @Test
    fun `escapes in keys and values`() {
        assertEquals(
            listOf(
                "KEY:a\\ b\\=c",
                "OPERATOR:=",
                "CONSTANT:\\u00e9",
                "STRING:t",
                "CONSTANT:\\n",
            ),
            kinds("a\\ b\\=c=\\u00e9t\\n\n"),
        )
    }

    @Test
    fun `ini files keep their own format`() {
        assertEquals(
            Ini,
            (myFixture.configureByText("a.ini", "[s]\nk=v\n") as FmtFile).format,
        )
    }

    @Test
    fun `placeholder to a key of a file beside it`() {
        check(
            TestFile(
                "cfg/application.properties",
                "<def>db.host=localhost\n",
            ),
            TestFile(
                "cfg/application-dev.properties",
                "db.url=jdbc://\${<ref>db.host}/x\n",
            ),
        )
    }

    @Test
    fun `placeholder to its key`() {
        check(TestFile(
            "a.properties",
            "<def>app.name=x\ngreeting=Hello \${<ref>app.name}\n",
        ))
    }

    @Test
    fun `placeholder with a default`() {
        check(TestFile(
            "a.properties",
            "<def>port=1\nurl=h:\${<ref>port:8080}\n",
        ))
    }

    @Test
    fun `placeholders`() {
        assertEquals(
            listOf(
                "KEY:url",
                "OPERATOR:=",
                "STRING:http://",
                "VARIABLE:\${host}",
                "STRING::",
                "VARIABLE:\${port:80}",
                "STRING:/\$x",
            ),
            kinds("url=http://\${host}:\${port:80}/\$x\n"),
        )
    }

    @Test
    fun `rename a key renames its placeholders`() {
        myFixture.checkRename(
            "app.name",
            "app.title",
            TestFile(
                "a.properties",
                "<caret>app.name=x\ngreeting=Hello \${<ref>app.name} \${<ref>app.name:none}\n",
            ),
        )
    }

    @Test
    fun `the three separators`() {
        assertEquals(
            listOf(
                "KEY:a",
                "OPERATOR:=",
                "STRING:1",
                "KEY:b.c",
                "OPERATOR::",
                "STRING:2",
                "KEY:d",
                "STRING:3",
                "KEY:e",
                "OPERATOR:=",
                "STRING:x=y:z",
            ),
            kinds("a=1\nb.c : 2\nd 3\n  e = x=y:z\n"),
        )
    }

    private fun kinds(text: String): List<String> {
        return tokens("a.properties", text).map { "${it.cat}:${it.text}" }
    }
}

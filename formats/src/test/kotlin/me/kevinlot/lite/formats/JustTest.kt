package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class JustTest : FmtTestCase() {
    @Test
    fun `default that is a function call`() {
        assertEquals(
            listOf(
                "recipe:deploy",
                "param:deploy:target",
                "param:deploy:args",
            ),
            declared("deploy target=env('TARGET', 'dev') *args:\n    echo\n"),
        )
    }

    @Test
    fun `default that is a nested function call`() {
        assertEquals(
            listOf(
                "recipe:deploy",
                "param:deploy:target",
                "param:deploy:args",
            ),
            declared("deploy target=env('TARGET', env('FALLBACK', 'dev')) *args:\n    echo\n"),
        )
    }

    @Test
    fun `default that is a prefixed string`() {
        val text = "open v=x'~/a':\n    echo\n"
        assertEquals(
            listOf("recipe:open", "param:open:v"),
            declared(text),
        )
        assertEquals(emptyList<String>(), referenced(text))
    }

    @Test
    fun `module path`() {
        check(TestFile(
            "justfile",
            "mod <def>foo\ntest:\n    echo\nbuild: <ref>foo::test\n",
        ))
    }

    @Test
    fun `module path is no local recipe`() {
        assertEquals(
            listOf("mod:foo", "mod:foo", "mod:foo"),
            referenced("mod foo\ntest:\n    echo\nbuild: foo::test (foo::bar::test 'x')\nalias t := foo::test\n"),
        )
    }

    @Test
    fun `multi-line expression`() {
        check(TestFile(
            "justfile",
            "<def>release_flags := \"-O\"\nflags := if mode == \"debug\" {\n  \"-g\"\n} else {\n  "
            + "<ref>release_flags\n}\n",
        ))
    }

    @Test
    fun `recipe after a multi-line expression`() {
        check(TestFile(
            "justfile",
            "flags := if mode == \"debug\" {\n  \"-g\" # {\n} else { \"-O\" }\n<def>build:\n    cc\ntest: "
            + "<ref>build\n",
        ))
    }

    @Test
    fun `recipe of a file that an import imports`() {
        check(
            TestFile(
                "justfile",
                "import 'a.just'\ntest: <ref>build\n",
            ),
            TestFile("a.just", "import 'b.just'\n"),
            TestFile("b.just", "<def>build:\n    cc\n"),
        )
    }

    @Test
    fun `rename file of an explicit path`() {
        val shared = myFixture.addFileToProject("common", "test:\n    echo\n")
        val main = myFixture.addFileToProject(
            "justfile",
            "mod other 'common'\nimport 'common'\n",
        )
        myFixture.renameElement(shared, "common.just")
        assertEquals(
            "mod other 'common.just'\nimport 'common.just'\n",
            main.text,
        )
    }

    @Test
    fun `rename module file`() {
        val module = myFixture.addFileToProject("foo.just", "test:\n    echo\n")
        val main = myFixture.addFileToProject(
            "justfile",
            "mod foo\nmod? foo\nmod other 'foo.just'\nimport 'foo.just'\n",
        )
        myFixture.renameElement(module, "bar.just")
        assertEquals(
            "mod bar\nmod? bar\nmod other 'bar.just'\nimport 'bar.just'\n",
            main.text,
        )
    }

    @Test
    fun `variable in a function call default`() {
        check(TestFile(
            "justfile",
            "<def>fallback := 'dev'\ndeploy target=env('TARGET', <ref>fallback):\n    echo\n",
        ))
    }

    private fun declared(text: String): List<String> {
        return links(text)
            .decls
            .map { it.key.value }
    }

    private fun links(text: String): Links {
        return Fmt.links(myFixture.configureByText("justfile", text))
    }

    private fun referenced(text: String): List<String> {
        return links(text)
            .refs
            .flatMap { it.keys }
            .map { it.value }
    }
}

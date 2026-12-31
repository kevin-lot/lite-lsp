package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.core.leafAt
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class ArbTest : FmtTestCase() {
    private val en = """
        {
          "@@locale": "en",
          "helloWorld": "Hello {name}",
          "@helloWorld": {
            "description": "Greeting",
            "placeholders": { "name": { "type": "String" }, "title": {} }
          },
          "title": "Home",
          "count": 2
        }
    """

    private val fr = """
        {
          "helloWorld": "Bonjour {name}",
          "title": "Accueil"
        }
    """

    @Test
    fun `a key in an array and a brace in a text are no message`() {
        val text = (
            "{ \"list\": [{ \"in\": 1 }], \"quote\": \"a \\\" { b\", \"@\": {}, \"\": 1, \"title\": \"Home\", "
            + "\"@title\": {} }"
        )
        val links = Fmt.links(myFixture.configureByText("app_en.arb", text))
        assertEquals(
            listOf(
                "message:list",
                "message:quote",
                "message:title",
            ),
            links.decls.map { it.key.value },
        )
        assertEquals(
            listOf("title"),
            links.refs.map { it.range.substring(text) },
        )
    }

    @Test
    fun `description names its message`() {
        check(TestFile(
            "app_en.arb",
            mark(
                en,
                "\"|helloWorld\": \"Hello",
                "\"@^helloWorld\"",
            ),
        ))
    }

    @Test
    fun `description resolves in its own file`() {
        myFixture.addFileToProject("app_fr.arb", fr.trimIndent())
        val file = myFixture.configureByText("app_en.arb", en.trimIndent())
        val targets = (file.findElementAt(file.text.indexOf("@helloWorld") + 2)?.parent as FmtWord)
            .references
            .flatMap { ref ->
                (ref as FmtReference)
                    .multiResolve(false)
                    .mapNotNull { it.element?.containingFile?.name }
            }
        assertEquals(listOf("app_en.arb"), targets)
    }

    @Test
    fun `only top level keys are messages`() {
        val links = Fmt.links(myFixture.configureByText("app_en.arb", en.trimIndent()))
        assertEquals(
            listOf(
                "message:helloWorld",
                "message:title",
                "message:count",
            ),
            links.decls.map { it.key.value },
        )
        assertEquals(
            listOf("message:helloWorld"),
            links.refs.flatMap { it.keys }.map { it.value },
        )
    }

    @Test
    fun `rename reaches the description and the other locales`() {
        val marked = en
            .replace("helloWorld", "<ref>helloWorld")
            .replaceFirst("<ref>", "<caret>")
        myFixture.checkRename(
            "helloWorld",
            "greeting",
            TestFile("app_en.arb", marked.trimIndent()),
            TestFile(
                "app_fr.arb",
                fr.replace("helloWorld", "<ref>helloWorld").trimIndent(),
            ),
        )
    }

    @Test
    fun `tokens`() {
        tokens(
            "app_en.arb",
            "{ \"a\": \"b\", \"@a\": { \"n\": 1, \"t\": true } }\n",
        ).let {
            assertEquals(
                listOf("\"a\"", "\"@a\"", "\"n\"", "\"t\""),
                it.filter { token -> token.cat == Cat.KEY }.map { token -> token.text },
            )
            assertToken(it, Cat.STRING, "\"b\"")
            assertToken(it, Cat.NUMBER, "1")
            assertToken(it, Cat.CONSTANT, "true")
        }
    }

    @Test
    fun `usages of a message`() {
        val file = myFixture.configureByText("app_en.arb", en.trimIndent())
        assertEquals(
            1,
            myFixture.findUsages(file.leafAt("helloWorld").parent).size,
        )
    }
}

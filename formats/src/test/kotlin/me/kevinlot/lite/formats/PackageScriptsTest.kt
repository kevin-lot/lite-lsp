package me.kevinlot.lite.formats

import com.intellij.json.psi.JsonProperty
import com.intellij.json.psi.JsonValue
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.formats.config.PackageScriptReference
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class PackageScriptsTest : FmtTestCase() {
    @Test
    fun `a binary is no script`() {
        val file = myFixture.configureByText(
            "package.json",
            pkg(
                Script("\"build\"", "tsc"),
                Script(
                    "\"ci\"",
                    "yarn tsc && npm build && npm install",
                ),
            ),
        )
        val literal = valueOf(file, "ci")
        assertEmpty(literal.references.filterIsInstance<PackageScriptReference>())
    }

    @Test
    fun `a script is shell`() {
        val script = injected(
            pkg(Script(
                "\"build\"",
                "tsc -p . && echo \\\"done\\\" > out.txt",
            )),
            "tsc",
        )
            ?: error("no shell in the script")
        assertEquals("LiteShell", script.language.id)
        assertEquals(
            "tsc -p . && echo \"done\" > out.txt",
            script.text,
        )
        assertNull(PsiTreeUtil.findChildOfType(
            script,
            PsiErrorElement::class.java,
        ))
    }

    @Test
    fun `a script made only of a quote is no shell`() {
        val literal = valueOf(
            myFixture.configureByText(
                "package.json",
                pkg(Script("\"build\"", "\\\"")),
            ),
            "build",
        )
        val injected = InjectedLanguageManager
            .getInstance(project)
            .getInjectedPsiFiles(literal)
        assertEmpty(injected.orEmpty())
    }

    @Test
    fun `npm run`() {
        check(TestFile(
            "package.json",
            pkg(
                Script("<def>\"test:unit\"", "jest"),
                Script(
                    "\"test\"",
                    "npm run <ref>test:unit -- --ci",
                ),
            ),
        ))
    }

    @Test
    fun `npm test`() {
        check(TestFile(
            "package.json",
            pkg(
                Script("<def>\"test\"", "jest"),
                Script("\"ci\"", "npm <ref>test"),
            ),
        ))
    }

    @Test
    fun `only scripts of a package json are shell`() {
        assertNull(injected(
            "{\"scripts\": {\"build\": \"tsc\"}}",
            "tsc",
            "other.json",
        ))
        assertNull(injected(
            "{\"config\": {\"build\": \"tsc\"}, \"scripts\": {}}",
            "tsc",
        ))
        assertNull(injected(
            "{\"scripts\": {\"a\": {\"build\": \"tsc\"}}}",
            "tsc",
        ))
    }

    @Test
    fun `pnpm after another command`() {
        check(TestFile(
            "package.json",
            pkg(
                Script("<def>\"lint\"", "eslint ."),
                Script("\"ci\"", "tsc && pnpm <ref>lint"),
            ),
        ))
    }

    @Test
    fun `quoted command of concurrently`() {
        check(TestFile(
            "package.json",
            pkg(
                Script("<def>\"api\"", "node ."),
                Script(
                    "\"dev\"",
                    "concurrently \\\"yarn <ref>api\\\"",
                ),
            ),
        ))
    }

    @Test
    fun `run-s list`() {
        check(TestFile(
            "package.json",
            pkg(
                Script("\"a\"", "x"),
                Script("<def>\"b\"", "y"),
                Script("\"all\"", "run-s a <ref>b"),
            ),
        ))
    }

    @Test
    fun `the script run is a plain word for the shell`() {
        assertEquals(
            "yarn ${Scripts.PLACEHOLDER} && jest",
            injected(
                pkg(
                    Script("\"lint\"", "eslint ."),
                    Script("\"test\"", "yarn lint && jest"),
                ),
                "yarn",
            )?.text,
        )
    }

    @Test
    fun `usages and rename`() {
        val file = myFixture.configureByText(
            "package.json",
            pkg(
                Script("\"test:unit\"", "jest"),
                Script(
                    "\"test\"",
                    "yarn test:unit && npm run test:unit",
                ),
            ),
        )
        val script = PsiTreeUtil
            .findChildrenOfType(file, JsonProperty::class.java)
            .first { it.name == "test:unit" }
        val ci = valueOf(file, "test")
        val own = ci
            .references
            .filterIsInstance<PackageScriptReference>()
            .map { it.rangeInElement }
        assertEquals(2, own.size)
        // the JavaScript plugin of the test IDE links the same names: one reference per place is reported, its own
        // first
        assertEquals(
            own,
            ReferencesSearch.search(script).findAll().map { it.rangeInElement }.sortedBy { it.startOffset },
        )
        myFixture.renameElement(script, "unit")
        myFixture.checkResult(pkg(
            Script("\"unit\"", "jest"),
            Script("\"test\"", "yarn unit && npm run unit"),
        ))
    }

    @Test
    fun `yarn`() {
        check(TestFile(
            "package.json",
            pkg(
                Script("<def>\"build\"", "tsc"),
                Script("\"ci\"", "yarn <ref>build"),
            ),
        ))
    }

    @Test
    fun `yarn run with a flag`() {
        check(TestFile(
            "package.json",
            pkg(
                Script("<def>\"build\"", "tsc"),
                Script("\"ci\"", "yarn run --silent <ref>build"),
            ),
        ))
    }

    private fun injected(
        text: String,
        at: String,
        name: String = "package.json",
    ): PsiFile? {
        val file = myFixture.configureByText(name, text)
        return InjectedLanguageManager
            .getInstance(project)
            .findInjectedElementAt(file, text.indexOf(at))
            ?.containingFile
    }

    private fun pkg(vararg scripts: Script): String {
        return (
            "{\n  \"name\": \"svc\",\n  \"scripts\": {\n"
            + scripts.joinToString(
                ",\n",
            ) { (name, line) -> "    $name: \"$line\"" }
            + "\n  }\n}\n"
        )
    }

    private fun valueOf(
        file: PsiFile,
        name: String,
    ): JsonValue {
        val property = PsiTreeUtil
            .findChildrenOfType(file, JsonProperty::class.java)
            .first { it.name == name }
        return property.value ?: error("$name has no value")
    }

    /** An entry of `scripts`: its [name] with the quotes and the marker, and the command [line]. */
    private data class Script(
        val name: String,
        val line: String,
    )
}

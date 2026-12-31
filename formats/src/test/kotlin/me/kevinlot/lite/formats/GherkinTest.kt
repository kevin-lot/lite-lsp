package me.kevinlot.lite.formats

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.targetsAt
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class GherkinTest : FmtTestCase() {
    private val commande = """
        # language: fr
        Fonctionnalité: Commandes
          Scénario: Panier
            Etant donnée une commande
            Et que le panier est vide
            Sachant qu'il pleut
            Lorsqu'elle arrive
            Donc le total est nul
        """
        .trimIndent() + "\n"

    private val pets = (
        "Feature: Pets\n  Scenario: One\n    Given I have a dog\n    And I have a bird\n"
        + "    Then the ratio is 1/2\n    And I visit home/page\n"
    )

    private val outline = """
        Feature: Orders
          Scenario Outline: Create
            Given the payload
              ""${'"'}
              {"user": "<name>"}
              ""${'"'}
            And the lines
              | sku   | owner  |
              | <sku> | <name> |

            Examples:
              | name | sku | note \| more |
              | bob  | 12  | none         |
        """
        .trimIndent() + "\n"

    @Test
    fun `alternation accepts only its alternatives`() {
        myFixture.addFileToProject(
            "features/steps.js",
            "const { Given } = require('@cucumber/cucumber');\nGiven('I have a cat/dog', function () {});\n",
        )
        assertEmpty(resolved(
            "features/pets.feature",
            pets,
            "bird",
        ))
    }

    @Test
    fun `cucumber expression alternation`() {
        check(
            TestFile(
                "features/steps.js",
                "const { Given } = require('@cucumber/cucumber');\nGiven('<def>I have a cat/dog', function () {});\n",
            ),
            TestFile(
                "features/pets.feature",
                pets.replaceFirst("a dog", "a <ref>dog"),
            ),
        )
    }

    @Test
    fun `english feature synonyms are colored`() {
        tokens(
            "need.feature",
            "Business Need: Orders\n  Scenario: One\n    Given a step\n",
        ).let {
            assertToken(it, Cat.KEYWORD, "Business Need")
            assertToken(
                tokens("ability.feature", "Ability: Orders\n"),
                Cat.KEYWORD,
                "Ability",
            )
        }
    }

    @Test
    fun `escaped pipe stays in its cell`() {
        tokens("orders.feature", outline).let {
            assertToken(it, Cat.KEY, "note \\| more")
            assertToken(it, Cat.KEY, "sku")
            assertToken(it, Cat.KEY, "bob")
        }
    }

    @Test
    fun `escaped slash is not an alternation`() {
        check(
            TestFile(
                "features/steps.js",
                "const { Then } = require('@cucumber/cucumber');\nThen('<def>the ratio is 1\\\\/2', function () "
                + "{});\n",
            ),
            TestFile(
                "features/pets.feature",
                pets.replaceFirst("ratio is", "<ref>ratio is"),
            ),
        )
    }

    @Test
    fun `french and followed by que`() {
        check(
            TestFile(
                "features/steps.js",
                "const { Given } = require('@cucumber/cucumber');\nGiven('<def>le panier est vide', function () "
                + "{});\n",
            ),
            TestFile(
                "features/commande.feature",
                commande.replaceFirst("panier est", "<ref>panier est"),
            ),
        )
    }

    @Test
    fun `french given in the feminine`() {
        check(
            TestFile(
                "features/steps.js",
                "const { Given } = require('@cucumber/cucumber');\nGiven('<def>une commande', function () {});\n",
            ),
            TestFile(
                "features/commande.feature",
                commande.replaceFirst("une commande", "une <ref>commande"),
            ),
        )
    }

    @Test
    fun `french keyword ending with an apostrophe`() {
        check(
            TestFile(
                "features/steps.js",
                "const { Given } = require('@cucumber/cucumber');\nGiven('<def>il pleut', function () {});\n",
            ),
            TestFile(
                "features/commande.feature",
                commande.replaceFirst("il pleut", "il <ref>pleut"),
            ),
        )
    }

    @Test
    fun `french keywords are colored`() {
        tokens("commande.feature", commande).let {
            assertToken(it, Cat.KEYWORD, "Etant donnée")
            assertToken(it, Cat.KEYWORD, "Et que")
            assertToken(it, Cat.KEYWORD, "Sachant qu'")
            assertToken(it, Cat.KEYWORD, "Lorsqu'")
            assertToken(it, Cat.KEYWORD, "Donc")
        }
    }

    /** The regex compiler calls itself for each group: a pattern of a project must not overflow the stack. */
    @Test
    fun `pattern that is wrong or too long is no step`() {
        val library = "const { Given } = require('@cucumber/cucumber');\n"
        val patterns = listOf(
            "(",
            "(".repeat(20_000) + ")".repeat(20_000),
        )
        patterns.forEachIndexed { i, pattern -> myFixture.addFileToProject(
            "steps$i.js",
            "${library}Given(/^a cat$pattern/, () => {});\n",
        ) }
        myFixture.addFileToProject(
            "steps.js",
            "${library}Given(/^a cat$/, () => {});\n",
        )
        val file = myFixture.configureByText(
            "a.feature",
            "Feature: f\n  Scenario: s\n    Given a cat\n",
        )
        assertEquals(
            listOf("steps.js"),
            targetsAt(file, file.text.indexOf("a cat")).map { it.containingFile.name },
        )
    }

    @Test
    fun `placeholder in a comment is not linked`() {
        val file = myFixture.configureByText(
            "orders.feature",
            outline.replaceFirst(
                "    Given the payload",
                "    # uses <name>\n    Given the payload",
            ),
        )
        assertEmpty(
            PsiTreeUtil
                .findChildrenOfType(file, FmtWord::class.java)
                .filter { it.text.startsWith("#") }
                .flatMap { it.references.toList() },
        )
    }

    @Test
    fun `placeholder in a doc string`() {
        check(TestFile(
            "orders.feature",
            outline.replaceFirst("\"<name>\"", "\"<<ref>name>\"").replaceFirst("| name | sku", "| <def>name | sku"),
        ))
    }

    @Test
    fun `placeholder in a step table`() {
        check(TestFile(
            "orders.feature",
            outline.replaceFirst("| <sku>", "| <<ref>sku>").replaceFirst("| name | sku", "| name | <def>sku"),
        ))
    }

    @Test
    fun `slash of a parse format stays literal`() {
        check(
            TestFile(
                "features/steps/pets.py",
                "from behave import given\n\n@given('<def>I visit home/page')\ndef step_impl(context):\n    pass\n",
            ),
            TestFile(
                "features/pets.feature",
                pets.replaceFirst("I visit", "I <ref>visit"),
            ),
        )
    }

    @Test
    fun `step to a french java annotation`() {
        check(
            TestFile(
                "src/test/java/Steps.java",
                (
                    "import io.cucumber.java.fr.Etantdonnée;\nclass Steps {\n  @Etantdonnée(\"<def>une commande\")\n"
                    + "  public void "
                    + "commande() {}\n}\n"
                ),
            ),
            TestFile(
                "src/test/resources/commande.feature",
                commande.replaceFirst("une commande", "une <ref>commande"),
            ),
        )
    }

    @Test
    fun `step to a french java annotation without its apostrophe`() {
        check(
            TestFile(
                "src/test/java/Steps.java",
                "import io.cucumber.java.fr.Sachantqu;\nclass Steps {\n  @Sachantqu(\"<def>il pleut\")\n  public "
                + "void pluie() {}\n}\n",
            ),
            TestFile(
                "src/test/resources/commande.feature",
                commande.replaceFirst("il pleut", "il <ref>pleut"),
            ),
        )
    }

    @Test
    fun `step to a javascript defineStep`() {
        check(
            TestFile(
                "features/steps.js",
                "const { defineStep } = require('@cucumber/cucumber');\ndefineStep('<def>le total est nul', "
                + "function () {});\n",
            ),
            TestFile(
                "features/commande.feature",
                commande.replaceFirst("total est", "<ref>total est"),
            ),
        )
    }

    private fun resolved(
        file: String,
        text: String,
        word: String,
    ): List<Any> {
        val psi = myFixture.addFileToProject(file, text)
        return PsiTreeUtil
            .findChildrenOfType(psi, FmtWord::class.java)
            .first { it.text == word }
            .references
            .mapNotNull { it.resolve() }
    }
}

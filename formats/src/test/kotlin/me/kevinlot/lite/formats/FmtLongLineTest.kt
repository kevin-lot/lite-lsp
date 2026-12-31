package me.kevinlot.lite.formats

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * A hostile line must not overflow the stack. A repeated group that is not possessive takes one stack frame per turn,
 * so one long line overflows the stack of the lexer or of the annotator.
 */
@RunWith(Parameterized::class)
class FmtLongLineTest(
    private val name: String,
    private val text: String,
) : FmtTestCase() {
    companion object {
        private const val N = 10_000

        @JvmStatic
        @Parameterized.Parameters(name = "{index} {0}")
        fun cases(): List<Array<Any>> {
            return listOf(
                arrayOf(
                    "a.arb",
                    "{ \"a\": \"" + "x".repeat(4 * N) + "\" }",
                ),
                arrayOf(
                    "a.dockerfile",
                    "RUN " + "--a ".repeat(N) + "x",
                ),
                arrayOf("a.fish", "set " + "-a ".repeat(N) + "x"),
                arrayOf("a.flex", "<" + "a,".repeat(N) + "a> x"),
                arrayOf(
                    "a.log",
                    "at " + "a/".repeat(N) + "a.b(A.java:1)",
                ),
                arrayOf("a.mk", "override ".repeat(N) + "a = 1"),
                arrayOf(
                    "a.rego",
                    "package " + "a.".repeat(N) + "a",
                ),
                arrayOf("a.tf", "a " + "\" \" ".repeat(N)),
                arrayOf("a.tf", "b = var.a" + ".a".repeat(N)),
                arrayOf("a.yaml", "a: " + "&a ".repeat(N) + "|"),
                arrayOf(
                    "package.json",
                    "{ \"scripts\": { \"a\": \"npm run " + "-a ".repeat(N) + "b\" } }",
                ),
            )
        }
    }

    @Test
    fun `a long line does not overflow the stack`() {
        val line = text + "\n"
        lex(name, line)
        myFixture.configureByText(name, line)
        myFixture.doHighlighting()
    }
}

package me.kevinlot.lite.formats

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * The editor lexes a file on the UI thread when it opens. One line of 40 000 characters took seconds, and 4 times more at
 * each doubling. A lexer that reads the line again for each token has a smaller cost by character: it gets 160 000.
 */
@RunWith(Parameterized::class)
class FmtLinearTimeTest(
    private val name: String,
    private val text: String,
) : FmtTestCase() {
    companion object {
        private const val N = 40_000

        @JvmStatic
        @Parameterized.Parameters(name = "{index} {0}")
        fun cases(): List<Array<Any>> {
            return listOf(
                arrayOf("a.bnf", "a(".repeat(N / 2)),
                arrayOf("a.dockerfile", "- " + "$".repeat(4 * N)),
                arrayOf("a.fish", "- " + "$".repeat(N)),
                arrayOf("a.flex", "[".repeat(N)),
                arrayOf("a.hocon", "a " + "-".repeat(N)),
                arrayOf("a.hocon", "a.".repeat(N / 2)),
                arrayOf("a.j2", "{".repeat(N)),
                arrayOf("a.j2", "<<(>>".repeat(2 * N / 5)),
                arrayOf("a.json5", "a " + "$".repeat(N)),
                arrayOf("a.kdl", "- " + "%".repeat(N)),
                arrayOf("a.kdl", "#".repeat(N)),
                arrayOf("a.kdl", "(".repeat(N)),
                arrayOf("a.mmd", "<".repeat(N)),
                arrayOf("a.sql", "a " + "[".repeat(N)),
                arrayOf("a.tf", "[a".repeat(N / 2)),
                arrayOf("a.toml", "a = " + "-".repeat(N)),
                arrayOf("a.toml", "a.".repeat(N / 2)),
                arrayOf("CODEOWNERS", "a: " + "+".repeat(N)),
                arrayOf("justfile", "a".repeat(N)),
                arrayOf("justfile", ",".repeat(4 * N)),
                arrayOf("Makefile", "a = " + "&".repeat(4 * N)),
                arrayOf("Pipfile", "a: " + "-".repeat(N)),
            )
        }
    }

    @Test
    fun `one long line is lexed in linear time`() {
        val time = lex(name, text + "\n")
        assertTrue("$time ms of CPU for ${text.length} characters", time < 1_500)
    }
}

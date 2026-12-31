package me.kevinlot.lite.formats

import me.kevinlot.lite.core.LinearTime
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * The editor lexes a file on the UI thread when it opens. One line of 40 000 characters took seconds, and 4 times more
 * at each doubling. A lexer that reads the line again for each token has a smaller cost by character: it gets 160 000.
 */
@RunWith(Parameterized::class)
class FmtLinearTimeTest(
    private val name: String,
    private val size: Int,
    private val text: (Int) -> String,
) : FmtTestCase() {
    companion object {
        private const val N = 40_000

        @JvmStatic
        @Parameterized.Parameters(name = "{index} {0}")
        fun cases(): List<Array<Any>> {
            return listOf(
                case("a.bnf", N / 2) { "a(".repeat(it) },
                case(
                    "a.dockerfile",
                    4 * N,
                ) { "- " + "$".repeat(it) },
                case("a.fish", N) { "- " + "$".repeat(it) },
                case("a.flex", N) { "[".repeat(it) },
                case("a.hocon", N) { "a " + "-".repeat(it) },
                case("a.hocon", N / 2) { "a.".repeat(it) },
                case("a.j2", N) { "{".repeat(it) },
                case("a.j2", 2 * N / 5) { "<<(>>".repeat(it) },
                case("a.json5", N) { "a " + "$".repeat(it) },
                case("a.kdl", N) { "- " + "%".repeat(it) },
                case("a.kdl", N) { "#".repeat(it) },
                case("a.kdl", N) { "(".repeat(it) },
                case("a.mmd", N) { "<".repeat(it) },
                case("a.sql", N) { "a " + "[".repeat(it) },
                case("a.tf", N / 2) { "[a".repeat(it) },
                case("a.toml", N) { "a = " + "-".repeat(it) },
                case("a.toml", N / 2) { "a.".repeat(it) },
                case(
                    "CODEOWNERS",
                    N,
                ) { "a: " + "+".repeat(it) },
                case("justfile", N) { "a".repeat(it) },
                case("justfile", 4 * N) { ",".repeat(it) },
                case(
                    "Makefile",
                    4 * N,
                ) { "a = " + "&".repeat(it) },
                case("Pipfile", N) { "a: " + "-".repeat(it) },
            )
        }

        private fun case(
            name: String,
            size: Int,
            text: (Int) -> String,
        ): Array<Any> {
            return arrayOf(name, size, text)
        }
    }

    @Test
    fun `one long line is lexed in linear time`() {
        LinearTime(size, text = text).check { lex(name, it + "\n") }
    }
}

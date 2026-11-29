package me.kevinlot.lite.shell

import me.kevinlot.lite.core.assertRestartsAtState0
import me.kevinlot.lite.shell.upstream.ShLexer

/** File types and the lexer. */
class ShLexerTest : ShTestCase() {
    fun `test lexing restarts at any state 0 token`() {
        val text = "cat <<EOF >out\nhello \$who\nEOF\necho \"a \$b\" \$(( c + 1 )) <<-'X'\n\tbody\n\tX\n"
        val all = assertRestartsAtState0(text) { ShLexer() }
        assertTrue(all.any { it.type.toString() == "HEREDOC_CONTENT" })
    }
}

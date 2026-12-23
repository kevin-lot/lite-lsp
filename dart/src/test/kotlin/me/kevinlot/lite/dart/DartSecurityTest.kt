package me.kevinlot.lite.dart

import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile message file must not stop the lexer. */
@RunWith(JUnit4::class)
class DartSecurityTest : DartTestCase() {
    /** A long message must not overflow the stack of the `.arb` token regex. */
    @Test
    fun `a long message does not overflow the stack`() {
        val found = targets(
            TestFile("lib/main.dart", "void f(dynamic context) { context.l10n.<ref>hello; }"),
            TestFile("lib/l10n/app_en.arb", "{ \"hello\": \"" + "x".repeat(40_000) + "\" }"),
        )
        assertEquals(1, found.size)
    }
}

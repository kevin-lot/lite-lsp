package me.kevinlot.lite.dart

/** A hostile message file must not stop the lexer. */
class DartSecurityTest : DartTestCase() {
    /** A long message must not overflow the stack of the `.arb` token regex. */
    fun `test a long message does not overflow the stack`() {
        val found = targets(
            "lib/main.dart" to "void f(dynamic context) { context.l10n.<ref>hello; }",
            "lib/l10n/app_en.arb" to "{ \"hello\": \"" + "x".repeat(40_000) + "\" }",
        )
        assertEquals(1, found.size)
    }
}

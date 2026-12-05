package me.kevinlot.lite.dart

/** The proofs of the Dart findings of SECURITY-REPORT.md. */
class DartSecurityTest : DartTestCase() {
    /** S27: the `.arb` token regex repeats a group for each character of a string: a long message overflows the stack. */
    fun `test a long message does not overflow the stack`() {
        val found = targets(
            "lib/main.dart" to "void f(dynamic context) { context.l10n.<ref>hello; }",
            "lib/l10n/app_en.arb" to "{ \"hello\": \"" + "x".repeat(40_000) + "\" }",
        )
        assertEquals(1, found.size)
    }
}

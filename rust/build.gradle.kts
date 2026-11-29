plugins { id("lite.grammar") }

dependencies { implementation(project(":core")) }

// src/main/grammars: imported from intellij-rust (see tools/import_rust.py).
liteGrammar {
    lexer("RustLexer.flex", "me.kevinlot.lite.rust.lexer")
    parser("RustParser.bnf", "me.kevinlot.lite.rust.parser.RustParser", "me.kevinlot.lite.rust.psi")
}

plugins { id("lite.grammar") }

dependencies { implementation(project(":core")) }

// src/main/grammars + src/upstream/java: imported from intellij-community's sh plugin (see src/upstream/README.md).
liteGrammar {
    lexer("Sh.flex", "me.kevinlot.lite.shell.upstream")
    parser("sh.bnf", "me.kevinlot.lite.shell.upstream.ShParser", "me.kevinlot.lite.shell.upstream.psi")
}

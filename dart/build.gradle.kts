plugins { id("lite.grammar") }

dependencies {
    implementation(project(":core"))
    // tests only: `.arb` files are read by the formats module, found by file type at run time
    testRuntimeOnly(project(":formats"))
}

// src/main/grammars + src/upstream/java: imported from the official Dart plugin (see src/upstream/README.md).
liteGrammar {
    lexer("Dart.flex", "me.kevinlot.lite.dart.upstream")
    parser("Dart.bnf", "me.kevinlot.lite.dart.upstream.DartParser", "me.kevinlot.lite.dart.upstream.psi")
}

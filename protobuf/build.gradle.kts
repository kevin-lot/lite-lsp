plugins { id("lite.grammar") }

dependencies { implementation(project(":core")) }

// src/main/grammars + src/upstream/java: imported from JetBrains' protoeditor (see src/upstream/README.md).
liteGrammar {
    lexer("Proto.flex", "me.kevinlot.lite.proto.lexer")
    parser("Proto.bnf", "me.kevinlot.lite.proto.parser.PbParser", "me.kevinlot.lite.proto.psi")
}

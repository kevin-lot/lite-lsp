plugins { id("lite.grammar") }

dependencies { implementation(project(":core")) }

// src/main/grammars + src/upstream: imported from intellij-community's groovy-psi (see src/upstream/README.md).
liteGrammar {
    lexer("groovy.flex", "me.kevinlot.lite.groovy.upstream.lexer")
    parser("groovy.bnf", "me.kevinlot.lite.groovy.upstream.parser.GroovyGeneratedParser", "me.kevinlot.lite.groovy.upstream.psi")
}

// Convention for a module with a generated lexer or parser: `liteGrammar { lexer(…); parser(…) }` (LiteGrammar.kt), and
// the code imported from upstream (src/upstream/java, src/upstream/kotlin) compiled with the module.
plugins {
    id("lite.module")
    id("org.jetbrains.intellij.platform.grammarkit")
}

extensions.create<LiteGrammar>("liteGrammar", project)

sourceSets.main {
    java.srcDir("src/upstream/java")
    kotlin.srcDir("src/upstream/kotlin")
}

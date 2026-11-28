import org.jetbrains.intellij.platform.gradle.tasks.GenerateLexerTask
import org.jetbrains.intellij.platform.gradle.tasks.GenerateParserTask

plugins {
    id("lite.module")
    id("org.jetbrains.intellij.platform.grammarkit")
}

dependencies { implementation(project(":core")) }

// src/main/grammars + src/upstream/java: imported from intellij-community's sh plugin (see src/upstream/README.md).
val lexerDir = layout.buildDirectory.dir("generated/lexer")
val parserDir = layout.buildDirectory.dir("generated/parser")

val generateShellLexer by tasks.registering(GenerateLexerTask::class) {
    sourceFile = file("src/main/grammars/Sh.flex")
    targetRootOutputDir = lexerDir
    packageName = "me.kevinlot.lite.shell.upstream"
    purgeOldFiles = true
}

val generateShellParser by tasks.registering(GenerateParserTask::class) {
    sourceFile = file("src/main/grammars/sh.bnf")
    targetRootOutputDir = parserDir
    pathToParser = "me/kevinlot/lite/shell/upstream/ShParser.java"
    pathToPsiRoot = "me/kevinlot/lite/shell/upstream/psi"
    purgeOldFiles = true
    // ShTypes.java lands beside the parser, outside the declared outputs: a cached run would restore ShParser.java alone
    outputs.cacheIf { false }
}

sourceSets.main { java.srcDirs(lexerDir, parserDir, "src/upstream/java") }
tasks.compileKotlin { dependsOn(generateShellLexer, generateShellParser) }
tasks.compileJava { dependsOn(generateShellLexer, generateShellParser) }

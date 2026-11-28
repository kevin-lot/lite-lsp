import org.jetbrains.intellij.platform.gradle.tasks.GenerateLexerTask
import org.jetbrains.intellij.platform.gradle.tasks.GenerateParserTask

plugins {
    id("lite.module")
    id("org.jetbrains.intellij.platform.grammarkit")
}

dependencies { implementation(project(":core")) }

// src/main/grammars + src/upstream: imported from intellij-community's groovy-psi (see src/upstream/README.md).
val lexerDir = layout.buildDirectory.dir("generated/lexer")
val parserDir = layout.buildDirectory.dir("generated/parser")

val generateGroovyLexer by tasks.registering(GenerateLexerTask::class) {
    sourceFile = file("src/main/grammars/groovy.flex")
    targetRootOutputDir = lexerDir
    packageName = "me.kevinlot.lite.groovy.upstream.lexer"
    purgeOldFiles = true
}

val generateGroovyParser by tasks.registering(GenerateParserTask::class) {
    sourceFile = file("src/main/grammars/groovy.bnf")
    targetRootOutputDir = parserDir
    pathToParser = "me/kevinlot/lite/groovy/upstream/parser/GroovyGeneratedParser.java"
    pathToPsiRoot = "me/kevinlot/lite/groovy/upstream/psi"
    purgeOldFiles = true
    // GroovyElementTypes.java lands outside the declared outputs: a cached run would restore the parser alone
    outputs.cacheIf { false }
}

sourceSets.main {
    java.srcDirs(lexerDir, parserDir, "src/upstream/java")
    kotlin.srcDirs("src/upstream/kotlin")
}
tasks.compileKotlin { dependsOn(generateGroovyLexer, generateGroovyParser) }
tasks.compileJava { dependsOn(generateGroovyLexer, generateGroovyParser) }

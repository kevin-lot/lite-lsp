import org.jetbrains.intellij.platform.gradle.tasks.GenerateLexerTask
import org.jetbrains.intellij.platform.gradle.tasks.GenerateParserTask

plugins {
    id("lite.module")
    id("org.jetbrains.intellij.platform.grammarkit")
}

dependencies { implementation(project(":core")) }

// src/main/grammars + src/upstream: imported from EmmyLua (see src/upstream/README.md).
val lexerDir = layout.buildDirectory.dir("generated/lexer")
val parserDir = layout.buildDirectory.dir("generated/parser")

val generateLuaLexer by tasks.registering(GenerateLexerTask::class) {
    sourceFile = file("src/main/grammars/lua.flex")
    targetRootOutputDir = lexerDir
    packageName = "me.kevinlot.lite.lua.upstream"
    purgeOldFiles = true
}

val generateLuaParser by tasks.registering(GenerateParserTask::class) {
    sourceFile = file("src/main/grammars/lua.bnf")
    targetRootOutputDir = parserDir
    pathToParser = "me/kevinlot/lite/lua/upstream/LuaParser.java"
    pathToPsiRoot = "me/kevinlot/lite/lua/upstream/psi"
    purgeOldFiles = true
    // LuaTypes.java lands beside the parser, outside the declared outputs: a cached run would restore the parser alone
    outputs.cacheIf { false }
}

sourceSets.main {
    java.srcDirs(lexerDir, parserDir, "src/upstream/java")
    kotlin.srcDirs("src/upstream/kotlin")
}
tasks.compileKotlin { dependsOn(generateLuaLexer, generateLuaParser) }
tasks.compileJava { dependsOn(generateLuaLexer, generateLuaParser) }

import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins { id("lite.grammar") }

dependencies {
    implementation(project(":core"))
    // Kotlin code navigates into Java classes (JDK, Java sources) through the Java PSI.
    intellijPlatform {
        bundledPlugin("com.intellij.java")
        testFramework(TestFrameworkType.Plugin.Java) // mock JDK for tests
    }
}

// Lexer from the Kotlin compiler's Kotlin.flex; src/upstream/java: its hand-written parser (see src/upstream/README.md).
liteGrammar { lexer("Kotlin.flex", "me.kevinlot.lite.kotlin.upstream.lexer") }

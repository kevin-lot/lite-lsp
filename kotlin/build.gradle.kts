import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins { id("lite.module") }

dependencies {
    implementation(project(":core"))
    // Kotlin code navigates into Java classes (JDK, Java sources) through the Java PSI.
    intellijPlatform {
        bundledPlugin("com.intellij.java")
        testFramework(TestFrameworkType.Plugin.Java) // mock JDK for tests
    }
}

plugins { `kotlin-dsl` }

repositories {
    gradlePluginPortal()
    mavenCentral()
}

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    implementation("org.jetbrains.intellij.platform:intellij-platform-gradle-plugin:2.20.1")
    // The first versions without a known vulnerability. Remove a line when the Gradle plugins ask for a later version.
    constraints {
        implementation("com.fasterxml.jackson.core:jackson-databind:2.21.7")
        implementation("org.jsoup:jsoup:1.23.2")
    }
}

// the Gradle plugins and their dependencies, pinned in gradle.lockfile (see dependencyLocking in ../build.gradle.kts)
dependencyLocking { lockAllConfigurations() }

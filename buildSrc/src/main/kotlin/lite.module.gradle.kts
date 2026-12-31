// Convention for every module (core and languages): Kotlin on IntelliJ IDEA, platform test framework.
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform.module")
}

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        // The IntelliJ IDEA the plugin compiles and is tested against: `platformVersion`, downloaded once and cached by
        // Gradle.
        intellijIdea(providers.gradleProperty("platformVersion"))
        providers
            .gradleProperty("testFrameworkVersion")
            .orNull
            ?.let { testFramework(TestFrameworkType.Platform, it) }
            ?: testFramework(TestFrameworkType.Platform)
    }
    // the corpus helpers (core/src/testFixtures)
    if (project.path != ":core") testImplementation(testFixtures(project(":core")))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.opentest4j:opentest4j:1.3.0")
    // The first versions without a known vulnerability. Remove a line when the test framework of IntelliJ asks for a
    // later version.
    constraints {
        "intellijPlatformTestDependencies"("io.opentelemetry:opentelemetry-api:1.67.0")
        "intellijPlatformTestDependencies"("tools.jackson.core:jackson-databind:3.2.3")
    }
}

kotlin {
    jvmToolchain(25)
    // An `Outcome` that nobody reads is a failure that nobody sees: the build stops
    compilerOptions
        .freeCompilerArgs
        .addAll(
            "-Xreturn-value-checker=full",
            "-Xwarning-level=RETURN_VALUE_NOT_USED:error",
            "-Xwarning-level=RETURN_VALUE_NOT_USED_COERCION:error",
        )
}

intellijPlatform { instrumentCode = providers.gradleProperty("instrumentCode").map(String::toBoolean).orElse(true) }

// One test JVM at a time: each one loads IntelliJ IDEA, about 2 GB, and eight together took all the memory.
val testSlot = gradle
    .sharedServices
    .registerIfAbsent(
        "testSlot",
        TestSlot::class,
    ) { maxParallelUsages = 1 }

tasks.test {
    usesService(testSlot)
    // LITE_JFR=<file.jfr>: profile the test JVM with Java Flight Recorder.
    providers
        .environmentVariable("LITE_JFR")
        .orNull
        ?.let { jvmArgs("-XX:StartFlightRecording=filename=$it,settings=profile") }
    // Optional inputs of the "real world" tests (skipped when absent): every LITE_* variable, and the Rust sources.
    for ((name, value) in providers.environmentVariablesPrefixedBy("LITE_").get()) environment(name, value)
    providers
        .environmentVariable("RUST_SRC_LIBRARY")
        .orNull
        ?.let { environment("RUST_SRC_LIBRARY", it) }
}

// The project's own ktlint rules (AGENTS.md, "Kotlin style"): a rule set ktlint loads with `--ruleset`, not part of the plugin.
plugins { id("org.jetbrains.kotlin.jvm") }

repositories { mavenCentral() }

val ktlint = "1.8.0" // the ktlint of mise.toml

dependencies {
    compileOnly("com.pinterest.ktlint:ktlint-cli-ruleset-core:$ktlint")
    compileOnly("com.pinterest.ktlint:ktlint-rule-engine-core:$ktlint")
    // the standard rules the project's rules wrap (indent, chain-wrapping…), present in the ktlint CLI
    compileOnly("com.pinterest.ktlint:ktlint-ruleset-standard:$ktlint")
    testImplementation("com.pinterest.ktlint:ktlint-cli-ruleset-core:$ktlint")
    testImplementation("com.pinterest.ktlint:ktlint-test:$ktlint")
    // the standard rules, to check this one alongside them (as `ktlint --format` runs them all)
    testImplementation("com.pinterest.ktlint:ktlint-ruleset-standard:$ktlint")
    testImplementation("com.pinterest.ktlint:ktlint-rule-engine:$ktlint")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // ktlint logs through slf4j and leaves the binding to its host
    testRuntimeOnly("org.slf4j:slf4j-simple:2.0.16")
}

kotlin { jvmToolchain(25) }

tasks.test { useJUnitPlatform() }

// one name whatever the version: `ktlint --ruleset=ktlint-rules/build/libs/ktlint-rules.jar` (AGENTS.md)
tasks.jar { archiveFileName = "ktlint-rules.jar" }

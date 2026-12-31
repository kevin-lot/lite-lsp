// Root project: assembles the plugin from the modules (one jar, one descriptor).
// Plugin versions live in buildSrc/build.gradle.kts (shared with the module convention).
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
}

// Only create-tag chooses the version of a release: release.yml gives it in RELEASE_VERSION. A pull request or a
// computer gives no version: 0.0.0. Only the root project has it: a module version goes into its jar.
version = providers
    .environmentVariable("RELEASE_VERSION")
    .getOrElse("")
    .ifEmpty { "0.0.0" }

allprojects {
    // Each resolved dependency, the transitive ones too, is pinned in the gradle.lockfile of its project, which the CI scans for known
    // vulnerabilities (osv-scanner). After a change of a version: `./gradlew lockDependencies --write-locks`.
    dependencyLocking {
        lockAllConfigurations()
        // the offline pins (design/development.md) resolve other versions than the locks
        val offline = listOf("instrumentCode", "testFrameworkVersion").any { providers.gradleProperty(it).isPresent }
        if (offline) lockMode = LockMode.LENIENT
    }
    group = "me.kevinlot"

    tasks.register(
        "lockDependencies",
    ) {
        description = "Resolves every locked configuration: with --write-locks, writes the gradle.lockfile of the project."
        notCompatibleWithConfigurationCache("reads the configurations of the project when it runs")
        doFirst { require(
            gradle.startParameter.isWriteDependencyLocks,
        ) { "run it with --write-locks" } }
        doLast {
            configurations
                .filter { it.isCanBeResolved && !it.name.startsWith("intellijPluginVerifier") }
                .forEach { it.resolve() }
        }
    }
}

// The IDEs of the Plugin Verifier are the latest releases, a list that changes by itself: not locked.
configurations
    .matching { it.name.startsWith("intellijPluginVerifier") }
    .configureEach { resolutionStrategy.deactivateDependencyLocking() }

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        // The IntelliJ IDEA the plugin compiles and is tested against: `platformVersion`, downloaded once and cached by
        // Gradle.
        intellijIdea(providers.gradleProperty("platformVersion"))
        bundledPlugin("com.intellij.java")
        pluginComposedModule(implementation(project(":core")))
        pluginComposedModule(implementation(project(":rust")))
        pluginComposedModule(implementation(project(":kotlin")))
        pluginComposedModule(implementation(project(":python")))
        pluginComposedModule(implementation(project(":typescript")))
        pluginComposedModule(implementation(project(":qml")))
        pluginComposedModule(implementation(project(":shell")))
        pluginComposedModule(implementation(project(":lua")))
        pluginComposedModule(implementation(project(":groovy")))
        pluginComposedModule(implementation(project(":scala")))
        pluginComposedModule(implementation(project(":dart")))
        pluginComposedModule(implementation(project(":markdown")))
        pluginComposedModule(implementation(project(":formats")))
        pluginComposedModule(implementation(project(":protobuf")))
        pluginComposedModule(implementation(project(":terminal")))
    }
    // The first versions without a known vulnerability. Remove a line when the UI tests of the Gradle plugin ask for a
    // later version.
    constraints {
        "testUiImplementation"("at.yawk.lz4:lz4-java:1.11.4")
        "testUiImplementation"("com.fasterxml.jackson.core:jackson-databind:2.22.3")
        "testUiImplementation"("com.google.guava:guava:33.7.2-jre")
        "testUiImplementation"("io.opentelemetry:opentelemetry-api:1.67.0")
        "testUiImplementation"("tools.jackson.core:jackson-databind:3.2.3")
    }
}

kotlin { jvmToolchain(25) }

intellijPlatform {
    buildSearchableOptions = false
    instrumentCode = providers
        .gradleProperty("instrumentCode")
        .map(String::toBoolean)
        .orElse(true)
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "263"
            untilBuild = provider { null }
        }
    }
}

// The licenses of Lite and of the code it imports (NOTICE), in the META-INF folder of the plugin's jar at the paths
// that NOTICE gives: MIT and Apache 2.0 ask for them in each copy.
tasks.processResources {
    from(
        layout.projectDirectory,
    ) {
        // else each top-level folder of the checkout gives an empty folder in META-INF
        includeEmptyDirs = false
        include(
            "*/THIRD_PARTY_LICENSE-*.txt",
            "LICENSE",
            "NOTICE",
        )
        into("META-INF")
    }
}

// The updatePlugins.xml of a custom plugin repository (doc/installation.md), next to the plugin zip: what an IDE reads to install and
// update the plugin. `pluginUrl` (gradle.properties) is the URL of the zip, `{version}` standing for the version.
tasks.register(
    "pluginRepository",
) {
    description = "Writes build/distributions/updatePlugins.xml, the plugin repository of the plugin zip."
    val descriptor = tasks
        .patchPluginXml
        .flatMap { it.outputFile }
    val url = providers.gradleProperty("pluginUrl")
    val output = layout
        .buildDirectory
        .file("distributions/updatePlugins.xml")
    // Not trimmed, as in the name of the zip. An input: plugin.xml has it trimmed, so a bad form could be up to date.
    val release = project
        .version
        .toString()
    inputs.file(descriptor)
    inputs.property("release", release)
    inputs.property("url", url)
    outputs.file(output)
    doLast {
        val plugin = javax.xml.parsers.DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(descriptor.get().asFile)
            .documentElement

        fun child(tag: String): org.w3c.dom.Element {
            return (0 until plugin.childNodes.length)
                .map { plugin.childNodes.item(it) }
                .filterIsInstance<org.w3c.dom.Element>()
                .firstOrNull { it.tagName == tag }
                ?: error("plugin.xml: no <$tag>")
        }

        fun escaped(s: String): String {
            return s
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace("\"", "&quot;")
        }
        // A tag such as v1.2.3 in place of the version gives a wrong zip name and URL. Only the release files check it.
        require(
            Regex("""(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)""").matches(release),
        ) { "RELEASE_VERSION is \"$release\": the version of a release has the form 1.2.3, as create-tag gives it." }
        val version = child("version")
            .textContent
            .trim()
        val id = escaped(child("id").textContent.trim())
        val zip = escaped(url.get().replace("{version}", version))
        val builds = child("idea-version").let { e ->
            listOf("since-build", "until-build")
                .filter { e.hasAttribute(it) }
                .joinToString("") { " $it=\"${e.getAttribute(it)}\"" }
        }
        output
            .get()
            .asFile
            .writeText(
                """
            |<?xml version="1.0" encoding="UTF-8"?>
            |<plugins>
            |  <plugin id="$id" url="$zip" version="$version">
            |    <idea-version$builds/>
            |    <name>${escaped(child("name").textContent.trim())}</name>
            |  </plugin>
            |</plugins>
            |
            """
                    .trimMargin(),
            )
    }
}

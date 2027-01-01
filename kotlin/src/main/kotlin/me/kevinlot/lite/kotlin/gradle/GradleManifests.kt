package me.kevinlot.lite.kotlin.gradle

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.BuildManifests
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.LiteModuleRoots
import me.kevinlot.lite.core.ModuleRoots
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.VersionCatalog
import me.kevinlot.lite.core.dirs

/** The languages of a JVM build's source sets. */
private val JVM = setOf("java", "kotlin", "groovy", "scala")

/**
 * The roots of a Gradle project (`build.gradle(.kts)`), as the Gradle plugin's import: its source sets, the folders of
 * `srcDir(…)` and `srcDirs(…)`, the generated code (`build/generated`); out, the rest of `build/` and `.gradle/`.
 */
class GradleManifests : BuildManifests() {
    private companion object {
        val SRC_DIRS = Regex("""\bsrcDirs?\s*\(([^)]*)\)""")
        val SOURCE_SET = Regex("""\b(main|test)\b""")

        /** A literal path: no `$` template, no variable. */
        val STRING = Regex(""""([^"$]+)"|'([^'$]+)'""")
    }

    override val lockFiles = setOf(VersionCatalog.FILE_NAME)
    override val manifests = setOf("build.gradle", "build.gradle.kts")

    override fun environment(project: Project): GradleProjects {
        return GradleProjects.getInstance(project)
    }

    override fun isLockFile(path: FilePath): Boolean {
        return super.isLockFile(path) || IntellijPlatform.buildOf(path) != null
    }

    override fun rootsOf(manifest: VirtualFile): ModuleRoots {
        val dir = manifest.parent
        return (
            LiteModuleRoots.sourceSets(dir, JVM)
            + named(dir, script(manifest))
            + outputs(dir, "build", setOf("generated"))
            + ModuleRoots(excluded = dir.dirs(".gradle"))
        )
    }

    /**
     * The folders written in `srcDir("…")` / `srcDirs("…", "…")`: tests when the nearest source set before them is
     * `test`.
     */
    private fun named(
        dir: VirtualFile,
        script: String,
    ): ModuleRoots {
        val found = SRC_DIRS
            .findAll(script)
            .flatMap { call ->
                val test = SOURCE_SET.findAll(script.substring(0, call.range.first)).lastOrNull()?.value == "test"
                STRING
                    .findAll(call.groupValues[1])
                    .map { it.groupValues[1].ifEmpty { it.groupValues[2] } to test }
            }
            .toList()
        val (tests, sources) = found.partition { (_, test) -> test }
        return ModuleRoots(
            sources = dir.dirs(sources.map { (path, _) -> path }),
            tests = dir.dirs(tests.map { (path, _) -> path }),
        )
    }

    /** The text of [manifest]: empty when it cannot be read, so the folders of the convention stay. */
    private fun script(manifest: VirtualFile): String {
        return when (val text = LiteFiles.loadText(manifest)) {
            is Outcome.Err -> ""
            is Outcome.Ok -> text.value
        }
    }
}

/**
 * The roots of a Maven project (`pom.xml`): its source sets, the code it generated (`target/generated-sources`…), the
 * rest of `target/` out.
 */
class MavenManifests : BuildManifests() {
    override val manifests = setOf("pom.xml")

    override fun rootsOf(manifest: VirtualFile): ModuleRoots {
        return (
            LiteModuleRoots.sourceSets(manifest.parent, JVM)
            + outputs(
                manifest.parent,
                "target",
                setOf("generated-sources"),
                setOf("generated-test-sources"),
            )
        )
    }
}

/**
 * The build output [name] of [dir]: excluded as a whole, or, when it holds generated code (the folders [generated], and
 * [generatedTests] for test code), all but those, whose package roots become generated sources (tests).
 */
internal fun outputs(
    dir: VirtualFile,
    name: String,
    generated: Set<String>,
    generatedTests: Set<String> = emptySet(),
): ModuleRoots {
    val out = dir
        .findChild(name)
        ?.takeIf { it.isDirectory }
        ?: return ModuleRoots()
    val kept = generated + generatedTests
    val code = out
        .children
        .filter { it.isDirectory && it.name in kept }
    if (code.isEmpty()) return ModuleRoots(excluded = listOf(out))
    return ModuleRoots(
        excluded = out.children.filter { it.isDirectory && it.name !in kept },
        generated = code.filter { it.name in generated }.flatMap { LiteModuleRoots.packageRoots(it) },
        tests = code.filter { it.name in generatedTests }.flatMap { LiteModuleRoots.packageRoots(it) },
    )
}

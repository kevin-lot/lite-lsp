package me.kevinlot.lite.kotlin.gradle

import java.io.File
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.Outcome

/**
 * The IntelliJ at [home] that a plugin project compiles against. Its Gradle plugin lists the jars of the build in
 * [record], because this IntelliJ has no coordinates in the script.
 */
class IntellijPlatform private constructor(
    private val home: File,
    private val record: File,
) {
    companion object {
        /** The folder of an IntelliJ. Gradle writes it when it configures the build, not with a reused configuration. */
        private const val PATH_FILE = "platform-path.txt"
        private const val RECORDS = ".intellijPlatform/localPlatformArtifacts"
        private val ARTIFACT = Regex("""<artifact\s([^>]*)>""")
        private val ATTRIBUTE = Regex("""(\w+)="([^"]*)"""")

        /** A new folder is one event, with no event for its files. The sandbox in `.intellijPlatform` is left out. */
        private val RECORDED = Regex("""(.+)/\.intellijPlatform(?:/localPlatformArtifacts(?:/.*)?)?""")

        private val SETTINGS = listOf("settings.gradle.kts", "settings.gradle")

        /** The root of the build that wrote [path], a part of its records, or null for another path. */
        fun buildOf(path: FilePath): FilePath? {
            return RECORDED
                .matchEntire(path.value)
                ?.let { FilePath(it.groupValues[1]) }
        }

        /** The IntelliJ last configured for the build of [script], or null when it is not a plugin project. */
        fun of(script: File): IntellijPlatform? {
            val build = generateSequence(script.parentFile) { it.parentFile }
                .firstOrNull { dir -> SETTINGS.any { File(dir, it).isFile } }
                ?: return null
            return File(build, RECORDS)
                .listFiles()
                .orEmpty()
                .sortedByDescending { File(it, PATH_FILE).lastModified() }
                .firstNotNullOfOrNull { record -> homeOf(record)?.let { IntellijPlatform(it, record) } }
        }

        /** The folder that [record] gives, when it is still an IntelliJ: a project cannot name any other folder. */
        private fun homeOf(record: File): File? {
            val home = when (val path = LiteFiles.readText(File(record, PATH_FILE))) {
                is Outcome.Err -> return null
                is Outcome.Ok -> File(path.value.trim())
            }
            return home.takeIf { it.isAbsolute && File(it, "product-info.json").isFile }
        }
    }

    /** The jars of the modules and of the bundled plugins that the build uses. */
    fun jars(): List<File> {
        return record
            .listFiles()
            .orEmpty()
            .filter { it.extension == "xml" }
            .sortedBy { it.name }
            .flatMap(::jarsIn)
            .distinct()
            .filter { it.isFile && LiteFiles.isInside(it, home) }
    }

    /** The jars that [module], an Ivy file, publishes. */
    private fun jarsIn(module: File): List<File> {
        val text = when (val read = LiteFiles.readText(module)) {
            is Outcome.Err -> return emptyList()
            is Outcome.Ok -> read.value
        }
        return ARTIFACT
            .findAll(text)
            .map { artifact -> ATTRIBUTE
                .findAll(artifact.groupValues[1])
                .associate { it.groupValues[1] to it.groupValues[2] } }
            .filter { it["ext"] == "jar" }
            .map { File(
                home,
                "${it["url"].orEmpty()}/${it["name"]}.jar",
            ) }
            .toList()
    }
}

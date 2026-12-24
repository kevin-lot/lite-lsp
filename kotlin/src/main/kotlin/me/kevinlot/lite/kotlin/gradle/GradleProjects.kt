package me.kevinlot.lite.kotlin.gradle

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.vfs.JarFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import java.io.File
import me.kevinlot.lite.core.EnvironmentKey
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.LibraryId
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.LiteFailure
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.LiteLibrary
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.VfsUrl
import me.kevinlot.lite.kotlin.resolve.KtProjectScope
import org.jetbrains.annotations.TestOnly

/** The artifact of a Maven module: `kotlin-stdlib`. It is one folder of the Gradle cache: a path in it would leave the cache. */
@JvmInline
value class MavenArtifact(
    val value: String,
) {
    companion object {
        fun parseOrNull(value: String): MavenArtifact? {
            if (!isFolderName(value)) return null
            return MavenArtifact(value)
        }
    }

    init {
        require(isFolderName(value)) { "This cannot be a folder of the Gradle cache: $value" }
    }

    override fun toString() = value
}

/** The group of a Maven module: `org.jetbrains.kotlin`. It is one folder of the Gradle cache: a path in it would leave the cache. */
@JvmInline
value class MavenGroup(
    val value: String,
) {
    companion object {
        fun parseOrNull(value: String): MavenGroup? {
            if (!isFolderName(value)) return null
            return MavenGroup(value)
        }
    }

    init {
        require(isFolderName(value)) { "This cannot be a folder of the Gradle cache: $value" }
    }

    override fun toString() = value
}

/** The version of a Maven module: `2.1.0`. It is one folder of the Gradle cache: a path in it would leave the cache. */
@JvmInline
value class MavenVersion(
    val value: String,
) {
    companion object {
        fun parseOrNull(value: String): MavenVersion? {
            if (!isFolderName(value)) return null
            return MavenVersion(value)
        }
    }

    init {
        require(isFolderName(value)) { "This cannot be a folder of the Gradle cache: $value" }
    }

    override fun toString() = value
}

/** A dependency declared as `"group:artifact:version"` (or the Kotlin stdlib of the Kotlin plugin version). */
data class Coordinates(
    val group: MavenGroup,
    val artifact: MavenArtifact,
    val version: MavenVersion,
) {
    companion object {
        /** Null when a part cannot be a folder of the Gradle cache. */
        fun parseOrNull(
            group: String,
            artifact: String,
            version: String,
        ): Coordinates? {
            return Coordinates(
                MavenGroup.parseOrNull(group) ?: return null,
                MavenArtifact.parseOrNull(artifact) ?: return null,
                MavenVersion.parseOrNull(version) ?: return null,
            )
        }
    }
}

/**
 * The libraries of a Gradle build without the Gradle plugin: the coordinates of the build script, as jars of the Gradle cache. Nothing is
 * downloaded, and no sibling project is read.
 */
@Service(Service.Level.PROJECT)
class GradleProjects(
    project: Project,
) : LiteEnvironments<List<VfsUrl>>(
    project,
    "Kotlin",
    LibraryId("lite-kotlin"),
) {
    companion object {
        private val LOG = logger<GradleProjects>()
        private val BUILD_FILES = listOf("build.gradle.kts", "build.gradle")
        private val COORDINATE = Regex("""["']([\w.\-]+):([\w.\-]+):([\w.\-+]+)["']""")
        private val KOTLIN_GROUP = MavenGroup("org.jetbrains.kotlin")
        private val KOTLIN_STDLIB = MavenArtifact("kotlin-stdlib")
        private val KOTLIN_MODULE = Regex("""kotlin\(\s*"([\w-]+)"\s*\)""")
        private val KOTLIN_PLUGIN = Regex("""(?:kotlin\(\s*"jvm"\s*\)|id\(\s*"org\.jetbrains\.kotlin\.jvm"\s*\))\s*version\s*"([^"]+)"""")
        private val CATALOG_LIB =
            Regex("""(?m)^[ \t]*[\w.\-]+\s*=\s*\{[^}]*module\s*=\s*"([\w.\-]+):([\w.\-]+)"[^}]*version(?:\.ref)?\s*=\s*"([^"]+)"""")
        private val CATALOG_VERSION = Regex("""(?m)^[ \t]*([\w.\-]+)\s*=\s*"([^"]+)"""")

        private val GRADLE_HOME = File(System.getenv("GRADLE_USER_HOME") ?: (System.getProperty("user.home") + "/.gradle"))

        private val POM_DEP = Regex("""<dependency>(.*?)</dependency>""", RegexOption.DOT_MATCHES_ALL)

        private val POM_TAGS = listOf("artifactId", "groupId", "optional", "scope", "version")
            .associateWith { Regex("<$it>\\s*([^<]+?)\\s*</$it>") }

        fun cachedJar(
            c: Coordinates,
            gradleHome: File = GRADLE_HOME,
        ): File? = cachedFile(c, "jar", gradleHome)

        fun getInstance(project: Project): GradleProjects = project.service()

        /**
         * Jars of a build: declared coordinates (+ POM dependencies) found in the Gradle cache. Without a script, or when no Kotlin version
         * is declared, the newest cached Kotlin stdlib is used.
         */
        fun jarsFor(
            script: File?,
            gradleHome: File = GRADLE_HOME,
        ): List<File> {
            val text = script
                ?.let(::textOf)
                .orEmpty()
            val catalog = script?.let { textOf(File(it.parentFile, "gradle/libs.versions.toml")) }
            val declared = declaredCoordinates(text, catalog)
            val coords = withTransitive(declared).toMutableList()
            if (declared.none { it.group == KOTLIN_GROUP && it.artifact == KOTLIN_STDLIB }) {
                newestStdlib(gradleHome)?.let { coords += it }
            }
            return coords
                .mapNotNull { cachedJar(it, gradleHome) }
                .distinct()
        }

        /** `files-2.1/<group>/<artifact>/<version>/<hash>/<artifact>-<version>.<ext>`; multiplatform libs publish `<artifact>-jvm`. */
        private fun cachedFile(
            c: Coordinates,
            ext: String,
            gradleHome: File = GRADLE_HOME,
        ): File? {
            for (artifact in listOf(c.artifact.value, "${c.artifact}-jvm")) {
                val dir = File(gradleHome, "caches/modules-2/files-2.1/${c.group}/$artifact/${c.version}")
                dir
                    .listFiles()
                    ?.flatMap { it.listFiles()?.toList().orEmpty() }
                    ?.firstOrNull { it.name == "$artifact-${c.version}.$ext" }
                    ?.let { return it }
            }
            return null
        }

        private fun declaredCoordinates(
            script: String,
            catalog: String? = null,
        ): List<Coordinates> {
            val out = COORDINATE
                .findAll(script)
                .mapNotNull { Coordinates.parseOrNull(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
                .toMutableList()
            KOTLIN_PLUGIN
                .find(script)
                ?.let { m ->
                    val v = MavenVersion.parseOrNull(m.groupValues[1]) ?: return@let
                    out += Coordinates(KOTLIN_GROUP, KOTLIN_STDLIB, v)
                    // `testImplementation(kotlin("test"))` -> org.jetbrains.kotlin:kotlin-test:<plugin version>
                    KOTLIN_MODULE
                        .findAll(script)
                        .map { it.groupValues[1] }
                        .filter { it != "jvm" }
                        .forEach { out += Coordinates(KOTLIN_GROUP, MavenArtifact("kotlin-$it"), v) }
                }
            if (catalog != null) {
                val versionsTable = catalog
                    .substringAfter("[versions]", "")
                    .substringBefore("\n[")
                val versions = CATALOG_VERSION
                    .findAll(versionsTable)
                    .associate { it.groupValues[1] to it.groupValues[2] }
                CATALOG_LIB
                    .findAll(catalog)
                    .forEach { m ->
                        val v = m.groupValues[3]
                        Coordinates
                            .parseOrNull(m.groupValues[1], m.groupValues[2], versions[v] ?: v)
                            ?.let { out += it }
                    }
            }
            return out.distinct()
        }

        private fun jarUrl(jar: File) = VfsUrl("jar://${jar.path}!/")

        private fun newestStdlib(gradleHome: File): Coordinates? {
            val dir = File(gradleHome, "caches/modules-2/files-2.1/$KOTLIN_GROUP/$KOTLIN_STDLIB")
            val numbers = dir
                .listFiles()
                .orEmpty()
                .associate { it.name to it.name.split('.', '-').mapNotNull(String::toIntOrNull) }

            fun part(
                version: String,
                i: Int,
            ) = numbers.getValue(version).getOrElse(i) { 0 }
            val byVersion = compareBy<String>({ part(it, 0) }, { part(it, 1) }, { part(it, 2) })
            val newest = numbers
                .keys
                .maxWithOrNull(byVersion)
            return newest
                ?.let(MavenVersion::parseOrNull)
                ?.let { Coordinates(KOTLIN_GROUP, KOTLIN_STDLIB, it) }
        }

        private fun tag(
            xml: String,
            name: String,
        ) = POM_TAGS.getValue(name).find(xml)?.groupValues?.get(1)

        /** The text of [file]. A build without a catalog, or a POM that cannot be read, declares nothing. */
        private fun textOf(file: File): String? {
            return when (val text = LiteFiles.readText(file)) {
                is Outcome.Err -> null
                is Outcome.Ok -> text.value
            }
        }

        /** Runtime/compile dependencies from the cached POMs (no download, depth-limited). */
        private fun withTransitive(
            roots: List<Coordinates>,
            maxDepth: Int = 4,
        ): List<Coordinates> {
            val seen = LinkedHashSet<Coordinates>()
            var frontier = roots
            repeat(
                maxDepth,
            ) {
                val next = mutableListOf<Coordinates>()
                for (c in frontier) {
                    if (!seen.add(c)) continue
                    val pom = cachedFile(c, "pom")?.let(::textOf) ?: continue
                    for (m in POM_DEP.findAll(pom)) {
                        val d = m.groupValues[1]
                        val scope = tag(d, "scope")
                        if (scope == "test" || scope == "provided" || tag(d, "optional") == "true") continue
                        val g = tag(d, "groupId") ?: continue
                        val a = tag(d, "artifactId") ?: continue
                        val v = tag(d, "version")?.takeIf { !it.contains("$") } ?: continue
                        val version = v
                            .trim('[', ']', '(', ')')
                            .substringBefore(',')
                        Coordinates
                            .parseOrNull(g, a, version)
                            ?.let { next += it }
                    }
                }
                frontier = next
            }
            seen += frontier
            return seen.toList()
        }
    }

    /** The jars of all the loaded builds, as urls. */
    @Volatile
    var jarUrls: List<VfsUrl> = emptyList()
        private set

    /** The build script of [file]. Without one (loose sources), the root of its project: it still gets a Kotlin stdlib. */
    override fun keyOf(file: VirtualFile): EnvironmentKey? {
        if (file.extension != "kt" && file.extension != "kts") return null
        owningBuildScript(file)?.let { return EnvironmentKey(it.path) }
        return KtProjectScope
            .rootOf(project, file)
            ?.asKey()
    }

    override fun libraryRoots(): List<VirtualFile> {
        val vfm = VirtualFileManager.getInstance()
        return jarUrls.mapNotNull { vfm.findFileByUrl(it.value) }
    }

    override fun read(key: EnvironmentKey): Outcome<List<VfsUrl>, LiteFailure> {
        val script = File(key.value).takeIf { it.isFile }
        val jars = jarsFor(script).map(::jarUrl)
        LOG.info("lite: ${script?.path ?: "$key (no build script)"}: ${jars.size} jars found in the Gradle cache")
        return Outcome.Ok(jars)
    }

    /** Attaches jars exactly like a real load does (synthetic library), for tests. */
    @TestOnly
    fun setJarsForTests(jars: List<File>) {
        loaded[EnvironmentKey("test")] = jars.map(::jarUrl)
        publishNow()
    }

    override fun staleKeys(
        changed: Collection<FilePath>,
        keys: Set<EnvironmentKey>,
    ): Collection<EnvironmentKey> = changed.map { EnvironmentKey(it.value) }.filter { it in keys }

    override fun updated(): Boolean {
        val new = loaded
            .values
            .flatten()
            .distinct()
        if (new == jarUrls) return false
        jarUrls = new
        return true
    }

    private fun owningBuildScript(file: VirtualFile): File? {
        val bound = runReadActionBlocking { ProjectFileIndex.getInstance(project).getContentRootForFile(file) }?.path
            ?: project.guessProjectDir()?.path
            ?: return null
        var dir: File? = File(file.path).parentFile
        while (dir != null && (dir.path == bound || dir.path.startsWith("$bound/"))) {
            BUILD_FILES
                .map { File(dir, it) }
                .firstOrNull { it.isFile }
                ?.let { return it }
            dir = dir.parentFile
        }
        return null
    }
}

/** Declared Gradle dependencies become a library: Java PSI can then open their (compiled) classes. */
class KtLibraryRootsProvider : AdditionalLibraryRootsProvider() {
    override fun getAdditionalProjectLibraries(project: Project): Collection<SyntheticLibrary> {
        val jfs = JarFileSystem.getInstance()
        val roots = GradleProjects
            .getInstance(project)
            .jarUrls
            .mapNotNull { url ->
                val path = url
                    .value
                    .removePrefix("jar://")
                jfs.findFileByPath(path)
            }
        val library = LiteLibrary.of("Gradle dependencies", binaries = roots, sources = emptyList())
        return listOfNotNull(library)
    }
}

/** Whether [text] names one folder: not its parent, and not a path. */
private fun isFolderName(text: String): Boolean = ".." !in text && '/' !in text && '\\' !in text

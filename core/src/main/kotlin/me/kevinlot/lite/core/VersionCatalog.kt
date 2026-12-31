package me.kevinlot.lite.core

import com.intellij.openapi.util.TextRange

/** A table of a [VersionCatalog]. */
enum class CatalogSection(
    val table: String,
) {
    BUNDLES("bundles"),
    LIBRARIES("libraries"),
    PLUGINS("plugins"),
    VERSIONS("versions"),
}

/** The name of an entry of [section], where the catalog declares it or uses it. */
data class CatalogName(
    val name: String,
    val range: TextRange,
    val section: CatalogSection,
)

/** A Gradle version catalog (`gradle/libs.versions.toml`): the names that it declares and uses, and its libraries. */
class VersionCatalog(
    text: CharSequence,
) {
    companion object {
        const val FILE_NAME = "libs.versions.toml"

        /** The folders, from the one of a build script up, where its catalog can be. */
        const val MAX_LEVELS = 6

        /** The catalog from the root folder of its build. */
        const val PATH = "gradle/$FILE_NAME"
    }

    private val lines = TomlReader(text)
        .entries()
        .filter { it.path.size > 1 }
        .mapNotNull(::lineOf)

    val declared: List<CatalogName>
        get() {
            return lines
                .map { CatalogName(it.key.name, it.key.range, it.section) }
                .distinct()
        }

    /** The libraries whose version is known, in the order of the catalog. */
    val libraries: List<Coordinates>
        get() {
            val versions = lines
                .filter { it.section == CatalogSection.VERSIONS }
                .groupBy { it.key.name }
                .mapValues { (_, version) -> chosen(
                    version.associate { it.attribute to it.text },
                    "",
                ) }
            return lines
                .filter { it.section == CatalogSection.LIBRARIES }
                .groupBy { it.key.name }
                .values
                .mapNotNull { library -> coordinates(
                    library.associate { it.attribute to it.text },
                    versions,
                ) }
        }

    /** The versions that a `version.ref` names, and the libraries that a bundle lists. */
    val used: List<CatalogName>
        get() {
            return lines.flatMap { line ->
                val section = line.uses ?: return@flatMap emptyList()
                line
                    .value
                    .texts()
                    .map { CatalogName(it.text, it.range, section) }
            }
        }

    /**
     * The version at [path] of [attributes], or the one that its rich form asks for: a range can stand beside `prefer`.
     */
    private fun chosen(
        attributes: Map<String, String?>,
        path: String,
    ): String? {
        val rich = listOf("prefer", "strictly", "require").map { "$path.$it".removePrefix(".") }
        return (listOf(path) + rich).firstNotNullOfOrNull { attributes[it] }
    }

    /**
     * The library of [attributes], in one of its forms: `"g:a:v"`, or a `module` or a `group` and a `name`, with a
     * `version`.
     */
    private fun coordinates(
        attributes: Map<String, String?>,
        versions: Map<String, String?>,
    ): Coordinates? {
        val module = attributes["module"] ?: listOfNotNull(attributes["group"], attributes["name"]).joinToString(":")
        val version = chosen(attributes, "version") ?: versions[attributes["version.ref"]]
        val parts = (attributes[""] ?: "$module:${version.orEmpty()}").split(':')
        if (parts.size != 3 || parts.any { it.isEmpty() }) return null
        return Coordinates.parseOrNull(parts[0], parts[1], parts[2])
    }

    private fun lineOf(entry: TomlEntry): Line? {
        val section = CatalogSection
            .entries
            .find { it.table == entry.names.first() }
            ?: return null
        return Line(
            entry.names.drop(2).joinToString("."),
            entry.path[1],
            section,
            entry.value,
        )
    }

    /**
     * One value of the catalog: the [attribute] (`version.ref`, or empty for the entry itself) of the entry [key] of
     * [section].
     */
    private class Line(
        val attribute: String,
        val key: TomlKey,
        val section: CatalogSection,
        val value: TomlValue,
    ) {
        val text: String?
            get() {
                return (value as? TomlValue.Text)?.text
            }

        /** The section of the names that the value holds. */
        val uses: CatalogSection?
            get() {
                return when {
                    section == CatalogSection.BUNDLES -> CatalogSection.LIBRARIES
                    attribute == "version.ref" -> CatalogSection.VERSIONS
                    else -> null
                }
            }
    }
}

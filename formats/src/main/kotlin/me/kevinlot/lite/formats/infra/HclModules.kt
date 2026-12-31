package me.kevinlot.lite.formats.infra

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.Outcome

private const val PARENT_DIR = "\${get_parent_terragrunt_dir()}"
private const val PATH_FROM_INCLUDE = "\${path_relative_from_include()}"
private const val REPO_ROOT = "\${get_repo_root()}"
private const val TERRAGRUNT_EXTENSION = "hcl"
private const val TERRAGRUNT_FILE = "terragrunt.hcl"

private val FIND_IN_PARENT = Regex("""find_in_parent_folders\(\s*(?:"([^"\n]+)")?""")
private val QUOTED = Regex(""""([^"\n]*)"""")
private val REPEATED_SLASH = Regex("""(?<!:)/{2,}""")

// A registry address (`hashicorp/consul/aws`) has no leading `.`, `/` or `$`; a local path always has one.
private val REMOTE_SOURCE = Regex("""^(?:git::|git@|https?://|(?![./$])[\w.-]+/[\w.-]+(?:/[\w.-]+)?$)""")

val VirtualFile.isTerragrunt: Boolean
    get() {
        return extension == TERRAGRUNT_EXTENSION
    }

// The editor's unsaved text when the file is open, its saved content otherwise.
private fun VirtualFile.text(): CharSequence? {
    return FileDocumentManager
        .getInstance()
        .getDocument(this)
        ?.charsSequence
}

// The unit a `dependency "name"` block reads: the Terragrunt file under its `config_path`.
fun dependencyFile(
    block: HclBlock,
    file: VirtualFile,
    parsed: HclFile,
): VirtualFile? {
    val target = parsed
        .stringValue(block = block, name = "config_path")
        ?.let { resolveHclPath(expression = it, fromFile = file) }
        ?: return null
    return target.takeUnless { it.isDirectory } ?: target.findChild(TERRAGRUNT_FILE)
}

// The path of an include is resolved without following the includes: it would ask for itself, without end.
fun includedFiles(file: VirtualFile): List<VirtualFile> {
    val parsed = file
        .text()
        ?.let(::HclFile)
        ?: return emptyList()
    return parsed
        .blocks
        .filter { it.type == "include" }
        .mapNotNull { parsed.stringValue(block = it, name = "path") }
        .mapNotNull { findHclPath(
            expression = it,
            followIncludes = false,
            fromFile = file,
        ) }
}

fun isRemoteHclSource(path: LinkPath): Boolean {
    return REMOTE_SOURCE.containsMatchIn(path.value)
}

// The directory a `module "name"` block points to: a local path, else what `terraform init` downloaded.
fun moduleDir(
    block: HclBlock,
    file: VirtualFile,
    parsed: HclFile,
): VirtualFile? {
    val source = parsed
        .stringValue(block = block, name = "source")
        ?.let { QUOTED.find(it)?.groupValues?.get(1) }
        ?: return null
    val local = resolveHclLiteralPath(fromFile = file, path = LinkPath(source))?.takeIf { it.isDirectory }
    return local ?: downloadedModuleDir(
        file = file,
        name = block.labels.lastOrNull()?.text ?: return null,
    )
}

// Terragrunt's directory functions are replaced by what they return; `//` only marks the module root inside a source.
fun resolveHclLiteralPath(
    fromFile: VirtualFile,
    path: LinkPath,
): VirtualFile? {
    return findHclLiteralPath(
        followIncludes = true,
        fromFile = fromFile,
        path = path,
    )
}

// `find_in_parent_folders("root.hcl")` walks up from the parent directory; anything else is a path next to the file.
fun resolveHclPath(
    expression: String,
    fromFile: VirtualFile,
): VirtualFile? {
    return findHclPath(
        expression = expression,
        followIncludes = true,
        fromFile = fromFile,
    )
}

// The module a Terragrunt file deploys: its `terraform { source }`, or the one of a file it includes.
fun terragruntSourceDir(file: VirtualFile): VirtualFile? {
    return (listOf(file) + includedFiles(file)).firstNotNullOfOrNull { candidate ->
        val parsed = candidate
            .text()
            ?.let(::HclFile)
            ?: return@firstNotNullOfOrNull null
        parsed
            .blocks
            .filter { it.type == "terraform" }
            .mapNotNull { parsed.stringValue(block = it, name = "source") }
            .mapNotNull { QUOTED.find(it)?.groupValues?.get(1) }
            .firstNotNullOfOrNull {
                resolveHclLiteralPath(fromFile = file, path = LinkPath(it))?.takeIf { dir -> dir.isDirectory }
            }
    }
}

private fun downloadedModuleDir(
    file: VirtualFile,
    name: String,
): VirtualFile? {
    return generateSequence(file.parent) { it.parent }
        .firstNotNullOfOrNull { dir ->
            val manifest = dir.findFileByRelativePath(".terraform/modules/modules.json")
                ?: return@firstNotNullOfOrNull null
            when (val loaded = LiteFiles.loadJson(manifest)) {
                is Outcome.Err -> null
                is Outcome.Ok -> moduleDir(loaded.value, name)?.let { dir.findFileByRelativePath(it.value) }
            }
        }
}

private fun findHclLiteralPath(
    followIncludes: Boolean,
    fromFile: VirtualFile,
    path: LinkPath,
): VirtualFile? {
    if (isRemoteHclSource(path)) return null
    val own = fromFile.parent ?: return null
    val root = own
        .takeIf { REPO_ROOT in path.value }
        ?.let { generateSequence(it) { dir -> dir.parent }.firstOrNull { dir -> dir.findChild(".git") != null } }
    val readsInclude = followIncludes && (PARENT_DIR in path.value || PATH_FROM_INCLUDE in path.value)
    val parent = fromFile
        .takeIf { readsInclude }
        ?.let(::includedFiles)
        ?.firstOrNull()
        ?.parent
    val expanded = path
        .value
        .substringBefore('?')
        .replace("\${get_terragrunt_dir()}", own.path)
        .replace(
            "\${get_original_terragrunt_dir()}",
            own.path,
        )
        .replace("\${path.module}", own.path)
        .replace(PARENT_DIR, (parent ?: own).path)
        .replace(REPO_ROOT, (root ?: own).path)
        .replace(
            PATH_FROM_INCLUDE,
            parent?.let { VfsUtilCore.findRelativePath(own, it, '/') } ?: ".",
        )
    if ('$' in expanded) return null
    val normalized = expanded.replace(REPEATED_SLASH, "/")
    if (normalized.startsWith("/")) return own.fileSystem.findFileByPath(normalized)
    return own.findFileByRelativePath(normalized)
}

private fun findHclPath(
    expression: String,
    followIncludes: Boolean,
    fromFile: VirtualFile,
): VirtualFile? {
    val search = FIND_IN_PARENT.find(expression)
    if (search != null) {
        val name = search
            .groupValues[1]
            .ifEmpty { TERRAGRUNT_FILE }
        return generateSequence(fromFile.parent?.parent) { it.parent }.firstNotNullOfOrNull { it.findChild(name) }
    }
    val path = QUOTED
        .find(expression)
        ?.groupValues
        ?.get(1)
        ?: return null
    return findHclLiteralPath(
        followIncludes = followIncludes,
        fromFile = fromFile,
        path = LinkPath(path),
    )
}

// The folder of the module `name` in a `modules.json`, which Terraform writes.
private fun moduleDir(
    manifest: JsonObject,
    name: String,
): LinkPath? {
    return (manifest.get("Modules") as? JsonArray)
        ?.filterIsInstance<JsonObject>()
        ?.firstOrNull { (it.get("Key") as? JsonPrimitive)?.asString == name }
        ?.let { it.get("Dir") as? JsonPrimitive }
        ?.let { LinkPath(it.asString) }
}

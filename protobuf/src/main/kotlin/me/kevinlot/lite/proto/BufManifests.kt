package me.kevinlot.lite.proto

import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.BuildManifests
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.ModuleRoots
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.dirs

/** The roots of a Buf workspace (`buf.yaml`): the `path:` of each of its `modules:` (v2), else its own folder (v1). */
class BufManifests : BuildManifests() {
    private companion object {
        /**
         * The block of `modules:`, up to the next top-level key, with its empty lines and its comments. Possessive, else a long list
         * overflowed the stack.
         */
        val MODULES = Regex("""(?m)^modules:\s*\n((?:(?:[ \t#-].*)?\n)*+(?:[ \t-].*)?)""")
        val PATH = Regex("""\bpath:\s*["']?([^"'\s#]+)""")
    }

    override val manifests = setOf("buf.yaml")

    override fun rootsOf(manifest: VirtualFile): ModuleRoots {
        val ownDir = manifest
            .parent
            .dirs("")
        val own = ModuleRoots(sources = ownDir)
        val text = when (val loaded = LiteFiles.loadText(manifest)) {
            is Outcome.Err -> return own
            is Outcome.Ok -> loaded.value
        }
        val modules = MODULES
            .find(text)
            ?.groupValues
            ?.get(1)
            ?: return own
        val paths = PATH
            .findAll(modules)
            .map { it.groupValues[1].removePrefix("./").trimEnd('/') }
            .toList()
        val moduleDirs = manifest
            .parent
            .dirs(paths)
        return ModuleRoots(sources = moduleDirs)
    }
}

package me.kevinlot.lite.core

import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.vfs.VirtualFile
import javax.swing.Icon

/**
 * A library Lite attaches to the project (the dependencies a manifest declares, a standard library), shown as [title]
 * under External Libraries: [sources] are indexed as code, [binaries] as compiled classes; [exclude] (is a folder, name)
 * leaves files out of it (nested `node_modules`…).
 */
class LiteLibrary(
    private val title: String,
    private val sources: List<VirtualFile>,
    private val binaries: List<VirtualFile> = emptyList(),
    exclude: ((Boolean, String) -> Boolean)? = null,
) : SyntheticLibrary(
        "lite-$title",
        exclude?.let { e ->
            ExcludeFileCondition { isDir, name, _, _, _ -> e(isDir, name) }
        },
    ),
    ItemPresentation {
    override fun getSourceRoots(): Collection<VirtualFile> = sources

    override fun getBinaryRoots(): Collection<VirtualFile> = binaries

    override fun equals(other: Any?): Boolean {
        return other is LiteLibrary && other.title == title && other.sources == sources && other.binaries == binaries
    }

    override fun hashCode() = (title.hashCode() * 31 + sources.hashCode()) * 31 + binaries.hashCode()

    override fun getPresentableText() = title

    override fun getIcon(unused: Boolean): Icon? = null

    companion object {
        /** The library, none when it has no root (an `AdditionalLibraryRootsProvider` returns `listOfNotNull(…)`). */
        fun of(
            title: String,
            sources: List<VirtualFile>,
            binaries: List<VirtualFile> = emptyList(),
            exclude: ((Boolean, String) -> Boolean)? = null,
        ): LiteLibrary? {
            if (sources.isEmpty() && binaries.isEmpty()) return null
            return LiteLibrary(title, sources, binaries, exclude)
        }
    }
}

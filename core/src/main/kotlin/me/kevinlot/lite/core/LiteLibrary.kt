package me.kevinlot.lite.core

import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.vfs.VirtualFile
import javax.swing.Icon

/**
 * A library that Lite attaches, shown as [title] under External Libraries: [sources] as code, [binaries] as classes.
 * [exclude] (a folder, a name) leaves files out of it, for example a nested `node_modules`.
 */
class LiteLibrary(
    private val title: String,
    private val sources: List<VirtualFile>,
    private val binaries: List<VirtualFile> = emptyList(),
    exclude: ((Boolean, String) -> Boolean)? = null,
) : SyntheticLibrary(
    "lite-$title",
    exclude?.let { e -> ExcludeFileCondition { isDir, name, _, _, _ -> e(isDir, name) } },
), ItemPresentation {
    companion object {
        /** The library, none when it has no root (a [LiteEnvironments] returns `listOfNotNull(…)`). */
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

    override fun equals(other: Any?): Boolean {
        return other is LiteLibrary && other.title == title && other.sources == sources && other.binaries == binaries
    }

    override fun getBinaryRoots(): Collection<VirtualFile> {
        return binaries
    }

    override fun getIcon(unused: Boolean): Icon? {
        return null
    }

    override fun getPresentableText(): String {
        return title
    }

    override fun getSourceRoots(): Collection<VirtualFile> {
        return sources
    }

    override fun hashCode(): Int {
        return (title.hashCode() * 31 + sources.hashCode()) * 31 + binaries.hashCode()
    }
}

package me.kevinlot.lite.rust.resolve

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.tree.TokenSet
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.ID
import me.kevinlot.lite.rust.RsFile
import me.kevinlot.lite.rust.RsFileType
import me.kevinlot.lite.rust.cargo.CargoProjects
import me.kevinlot.lite.rust.psi.RS_TYPES
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.descendants
import me.kevinlot.lite.rust.psi.elementType
import me.kevinlot.lite.rust.psi.RsElementTypes as T

abstract class RsKeysIndex : me.kevinlot.lite.core.LiteKeysIndex<RsFile>(RsFileType, RsFile::class.java)

/** Names of items declared anywhere in a file (for imports and name-based fallbacks). */
class RsItemNameIndex : RsKeysIndex() {
    override fun getName(): ID<String, Void> = KEY

    override fun keys(file: RsFile): Collection<String> = indexedItems(file).mapNotNull { it.name }.toSet()

    companion object {
        val KEY = ID.create<String, Void>("lite.rust.itemName")

        private val INDEXED = TokenSet.create(
            T.FUNCTION,
            T.STRUCT_ITEM,
            T.ENUM_ITEM,
            T.TRAIT_ITEM,
            T.TYPE_ALIAS,
            T.CONSTANT,
            T.MACRO,
            T.ENUM_VARIANT,
            T.MOD_ITEM,
        )

        fun indexedItems(file: RsFile): List<RsNamedElement> = file.descendants(INDEXED).filterIsInstance<RsNamedElement>()

        /** Items named [name] visible from [place]'s project (its files + libraries), see [me.kevinlot.lite.core.ProjectLayout]. */
        fun find(
            place: PsiElement,
            name: String,
        ): List<RsNamedElement> = find(place.project, name, me.kevinlot.lite.rust.cargo.CargoProjects.scopeOf(place))

        fun find(
            project: Project,
            name: String,
            scope: GlobalSearchScope,
        ): List<RsNamedElement> {
            val pm = PsiManager.getInstance(project)
            return FileBasedIndex.getInstance().getContainingFiles(KEY, name, scope).flatMap { vf ->
                (pm.findFile(vf) as? RsFile)?.let { f -> itemsByName(f)[name] }.orEmpty()
            }
        }

        private val ITEMS_KEY = com.intellij.openapi.util.Key.create<com.intellij.psi.util.CachedValue<Map<String, List<RsNamedElement>>>>(
            "lite.rs.items",
        )

        private fun itemsByName(file: RsFile): Map<String, List<RsNamedElement>> {
            return ModuleTree.cached(file, ITEMS_KEY) { indexedItems(file).groupBy { it.name.orEmpty() } }
        }
    }
}

/** Last segment of the self type of every `impl` block: `impl<T> Foo<T>` -> "Foo". */
class RsImplIndex : RsKeysIndex() {
    override fun getName(): ID<String, Void> = KEY

    override fun keys(file: RsFile): Collection<String> = file.descendants(T.IMPL_ITEM).mapNotNull { implSelfName(it) }.toSet()

    companion object {
        val KEY = ID.create<String, Void>("lite.rust.impl")

        fun implSelfName(impl: PsiElement): String? = typeName(impl.child(RS_TYPES))

        fun typeName(ty: PsiElement?): String? = when (ty?.elementType) {
            T.PATH_TYPE -> (ty!!.child(T.PATH) as RsPath).let { it.identifier?.text ?: it.child(T.CSELF)?.text }
            T.REF_LIKE_TYPE -> typeName(ty!!.child(RS_TYPES))
            T.ARRAY_TYPE -> "[]"
            T.TUPLE_TYPE, T.UNIT_TYPE -> "()"
            else -> null
        }

        /** Impl blocks for [selfName]; [library] selects dependency/std files or project files. */
        fun find(
            project: Project,
            selfName: String,
            library: Boolean? = null,
        ): List<PsiElement> {
            val pm = PsiManager.getInstance(project)
            val scope = GlobalSearchScope.allScope(project)
            return FileBasedIndex.getInstance().getContainingFiles(KEY, selfName, scope).flatMap { vf ->
                val f = pm.findFile(vf) as? RsFile ?: return@flatMap emptyList()
                if (library != null && ModuleTree.isLibrary(f) != library) return@flatMap emptyList()
                implsByName(f)[selfName].orEmpty()
            }
        }

        private val IMPLS_KEY = com.intellij.openapi.util.Key.create<com.intellij.psi.util.CachedValue<Map<String, List<PsiElement>>>>(
            "lite.rs.impls",
        )

        private fun implsByName(file: RsFile): Map<String, List<PsiElement>> {
            return ModuleTree.cached(
                file,
                IMPLS_KEY,
            ) {
                file.descendants(T.IMPL_ITEM).groupBy { implSelfName(it).orEmpty() }
            }
        }
    }
}

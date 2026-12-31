package me.kevinlot.lite.rust.resolve

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import com.intellij.util.indexing.ID
import me.kevinlot.lite.core.LiteKeysIndex
import me.kevinlot.lite.rust.RsFile
import me.kevinlot.lite.rust.RsFileType
import me.kevinlot.lite.rust.cargo.CargoProjects
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RS_TYPES
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.descendants
import me.kevinlot.lite.rust.psi.elementType

abstract class RsKeysIndex : LiteKeysIndex<RsFile>(
    RsFileType,
    RsFile::class.java,
)

/** Last segment of the self type of every `impl` block: `impl<T> Foo<T>` -> "Foo". */
class RsImplIndex : RsKeysIndex() {
    companion object {
        val KEY = ID.create<String, Void>("lite.rust.impl")

        private val INDEX = RsImplIndex()

        private val IMPLS_KEY = Key.create<CachedValue<Map<String, List<PsiElement>>>>("lite.rs.impls")

        /**
         * Impl blocks for [selfName] in the files of [scope]; [library] selects dependency/std files or project files.
         */
        fun find(
            selfName: String,
            scope: GlobalSearchScope,
            library: Boolean? = null,
        ): List<PsiElement> {
            val project = scope.project ?: return emptyList()
            return INDEX
                .psiFiles(project, selfName, scope)
                .filter { library == null || ModuleTree.isLibrary(it) == library }
                .flatMap { implsByName(it)[selfName].orEmpty() }
        }

        fun implSelfName(impl: PsiElement): String? {
            val selfType = impl.child(RS_TYPES)
            return typeName(selfType)
        }

        private fun implsByName(file: RsFile): Map<String, List<PsiElement>> {
            return ModuleTree.cached(
                file,
                IMPLS_KEY,
            ) { file.descendants(E.IMPL_ITEM).groupBy { implSelfName(it).orEmpty() } }
        }

        private fun typeName(ty: PsiElement?): String? {
            if (ty == null) return null
            return when (ty.elementType) {
                E.ARRAY_TYPE -> "[]"
                E.PATH_TYPE -> (ty.child(E.PATH) as RsPath).let { it.identifier?.text ?: it.child(T.kw("Self"))?.text }
                E.REF_LIKE_TYPE -> {
                    val inner = ty.child(RS_TYPES)
                    typeName(inner)
                }
                E.TUPLE_TYPE,
                E.UNIT_TYPE -> "()"
                else -> null
            }
        }
    }

    override fun getName(): ID<String, Void> {
        return KEY
    }

    override fun keys(file: RsFile): Collection<String> {
        return file
            .descendants(E.IMPL_ITEM)
            .mapNotNull { implSelfName(it) }
            .toSet()
    }
}

/** Names of items declared anywhere in a file (for imports and name-based fallbacks). */
class RsItemNameIndex : RsKeysIndex() {
    companion object {
        val KEY = ID.create<String, Void>("lite.rust.itemName")

        private val INDEXED = TokenSet.create(
            E.FUNCTION,
            E.STRUCT_ITEM,
            E.ENUM_ITEM,
            E.TRAIT_ITEM,
            E.TYPE_ALIAS,
            E.CONSTANT,
            E.MACRO,
            E.ENUM_VARIANT,
            E.MOD_ITEM,
        )

        private val INDEX = RsItemNameIndex()

        private val ITEMS_KEY = Key.create<CachedValue<Map<String, List<RsNamedElement>>>>("lite.rs.items")

        /**
         * Items named [name] visible from [place]'s project (its files + libraries), see
         * [me.kevinlot.lite.core.ProjectLayout].
         */
        fun find(
            place: PsiElement,
            name: String,
        ): List<RsNamedElement> {
            val scope = CargoProjects.scopeOf(place)
            return find(place.project, name, scope)
        }

        fun find(
            project: Project,
            name: String,
            scope: GlobalSearchScope,
        ): List<RsNamedElement> {
            return INDEX
                .psiFiles(project, name, scope)
                .flatMap { itemsByName(it)[name].orEmpty() }
        }

        fun indexedItems(file: RsFile): List<RsNamedElement> {
            return file
                .descendants(INDEXED)
                .filterIsInstance<RsNamedElement>()
        }

        private fun itemsByName(file: RsFile): Map<String, List<RsNamedElement>> {
            return ModuleTree.cached(
                file,
                ITEMS_KEY,
            ) { indexedItems(file).groupBy { it.name.orEmpty() } }
        }
    }

    override fun getName(): ID<String, Void> {
        return KEY
    }

    override fun keys(file: RsFile): Collection<String> {
        return indexedItems(file)
            .mapNotNull { it.name }
            .toSet()
    }
}

package me.kevinlot.lite.kotlin.resolve

import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.vfs.JarFileSystem
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.util.indexing.ID
import me.kevinlot.lite.core.LibraryOracle
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.LiteKeysIndex
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.kotlin.KtFile
import me.kevinlot.lite.kotlin.KtFileType
import me.kevinlot.lite.kotlin.gradle.GradleProjects
import me.kevinlot.lite.kotlin.psi.KtNamedDeclaration
import me.kevinlot.lite.kotlin.psi.KtPackageDirective

/** package name -> files declaring it (`""` for the default package). */
class KtPackageIndex : LiteKeysIndex<KtFile>(
    KtFileType,
    KtFile::class.java,
) {
    companion object {
        val KEY = ID.create<String, Void>("lite.kotlin.package")
    }

    override fun getName(): ID<String, Void> {
        return KEY
    }

    override fun keys(file: KtFile): Collection<String> {
        val name = KtFiles.packageName(file)
        return listOf(name.value)
    }
}

/** short name -> files with a top-level declaration of that name (extension lookup). */
class KtTopLevelNameIndex : LiteKeysIndex<KtFile>(
    KtFileType,
    KtFile::class.java,
) {
    companion object {
        val KEY = ID.create<String, Void>("lite.kotlin.topLevelName")
    }

    override fun getName(): ID<String, Void> {
        return KEY
    }

    override fun keys(file: KtFile): Collection<String> {
        return KtFiles
            .topLevel(file)
            .mapNotNull { it.name }
            .toSet()
    }
}

object KtFiles {
    private val TOP_LEVEL = Key.create<CachedValue<List<KtNamedDeclaration>>>("lite.kt.topLevel")

    private val DEFAULT_PACKAGES_WITH_SOURCES = Key.create<CachedValue<List<PackageName>>>("lite.kt.defaultPackagesWithSources")

    private val PACKAGE_INDEX = KtPackageIndex()

    private val TOP_LEVEL_NAME_INDEX = KtTopLevelNameIndex()

    fun <T> cached(
        e: PsiElement,
        key: Key<CachedValue<T>>,
        compute: () -> T,
    ): T {
        return LiteCache.cached(e, key, KtLibraryOracle, compute)
    }

    fun <T> cachedNonRecursive(
        e: PsiElement,
        key: Key<CachedValue<T>>,
        onCycle: T,
        compute: () -> T,
    ): T {
        return LiteCache.cachedNonRecursive(
            e,
            key,
            KtLibraryOracle,
            onCycle,
            compute,
        )
    }

    /**
     * Default-import packages with Kotlin sources visible from [place]: usually none, which spares an index query per
     * package and name.
     */
    fun defaultPackagesWithSources(place: PsiElement): List<PackageName> {
        val file = place.containingFile?.originalFile ?: return KtJava.DEFAULT_PACKAGES
        return CachedValuesManager.getCachedValue(
            file,
            DEFAULT_PACKAGES_WITH_SOURCES,
        ) {
            val scope = KtProjectScope.of(file)
            val packages = KtJava.DEFAULT_PACKAGES.filter {
                PACKAGE_INDEX
                    .files(file.project, it.value, scope)
                    .isNotEmpty()
            }
            val roots = ProjectRootModificationTracker.getInstance(file.project)
            val libraries = KtLibraryOracle.tracker(file)
            CachedValueProvider.Result.create(
                packages,
                PsiModificationTracker.MODIFICATION_COUNT,
                roots,
                libraries,
            )
        }
    }

    /** Kotlin files of [pkg] visible from [place] (its Gradle project and libraries, see [KtProjectScope]). */
    fun filesInPackage(
        place: PsiElement,
        pkg: PackageName,
    ): List<KtFile> {
        return PACKAGE_INDEX.psiFiles(
            place.project,
            pkg.value,
            KtProjectScope.of(place),
        )
    }

    fun packageName(file: KtFile): PackageName {
        return file
            .children
            .firstNotNullOfOrNull { it as? KtPackageDirective }
            ?.packageName
            ?: PackageName.ROOT
    }

    fun topLevel(file: KtFile): List<KtNamedDeclaration> {
        return cached(
            file,
            TOP_LEVEL,
        ) {
            file.children.filterIsInstance<KtNamedDeclaration>() +
                // `.kts` scripts wrap declarations in a SCRIPT/BLOCK node
                file
                    .children
                    .filter { it !is KtNamedDeclaration }
                    .flatMap { c -> c.children.flatMap { it.children.filterIsInstance<KtNamedDeclaration>() } }
        }
    }

    fun topLevelInPackage(
        place: PsiElement,
        pkg: PackageName,
        name: String,
    ): List<KtNamedDeclaration> {
        return filesInPackage(place, pkg).flatMap { f -> topLevel(f).filter { it.name == name } }
    }

    fun topLevelNamed(
        place: PsiElement,
        name: String,
    ): List<KtNamedDeclaration> {
        return TOP_LEVEL_NAME_INDEX
            .psiFiles(
                place.project,
                name,
                KtProjectScope.of(place),
            )
            .flatMap { f -> topLevel(f).filter { it.name == name } }
    }
}

/** Jars (libraries, JDK) never change during a session; a new classpath invalidates them. */
object KtLibraryOracle : LibraryOracle {
    override fun isLibrary(e: PsiElement): Boolean {
        val vf = e.containingFile?.originalFile?.virtualFile ?: return false
        return vf.fileSystem is JarFileSystem || ProjectFileIndex.getInstance(e.project).isInLibrary(vf)
    }

    override fun tracker(e: PsiElement): ModificationTracker {
        return GradleProjects
            .getInstance(e.project)
            .modificationTracker
    }
}

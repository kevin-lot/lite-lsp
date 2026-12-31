package me.kevinlot.lite.kotlin.resolve

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import me.kevinlot.lite.core.ProjectLayout
import me.kevinlot.lite.core.ProjectRoot

/** Kotlin's project boundaries ([ProjectLayout]): Gradle settings (multi-module), else build script. */
object KtProjectScope {
    val LAYOUT = ProjectLayout(
        moduleManifests = listOf("build.gradle.kts", "build.gradle"),
        outputDirs = setOf(
            "bin",
            "build",
            "out",
            ".gradle",
            ".idea",
            "node_modules",
        ),
        rootManifests = listOf("settings.gradle.kts", "settings.gradle"),
    )
    private val KEY = Key.create<CachedValue<GlobalSearchScope>>("lite.kt.scope")

    fun of(e: PsiElement): GlobalSearchScope {
        return LAYOUT.scopeOf(e, KEY, KtLibraryOracle)
    }

    fun rootOf(
        project: Project,
        file: VirtualFile?,
    ): ProjectRoot? {
        return LAYOUT.rootOf(project, file)
    }
}

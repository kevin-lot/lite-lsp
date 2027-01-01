package me.kevinlot.lite.dart

import com.intellij.openapi.util.ModificationTracker
import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.LibraryOracle

/** The imports of a package depend on the project, so no Dart code keeps its results after a change. */
object DartLibraryOracle : LibraryOracle {
    override fun isLibrary(e: PsiElement): Boolean {
        return false
    }

    override fun tracker(e: PsiElement): ModificationTracker {
        return ModificationTracker.NEVER_CHANGED
    }
}

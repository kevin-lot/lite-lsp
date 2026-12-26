package me.kevinlot.lite.qml.resolve

import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.LiteWordSearcher
import me.kevinlot.lite.qml.QmlFileType
import me.kevinlot.lite.qml.parser.QmlElementTypes as Q
import me.kevinlot.lite.qml.psi.QmlNamed

/**
 * A property `count` is also used as `onCountChanged:` and a signal `moved` as `onMoved:`: words the default search ("count", "moved") does
 * not see. Searched in QML files of the requested scope.
 */
class QmlHandlerSearcher : LiteWordSearcher(
    fileType = QmlFileType,
) {
    override fun words(target: PsiElement): List<String> {
        val name = (target as? QmlNamed)?.name ?: return emptyList()
        val capitalized = name.replaceFirstChar { it.uppercase() }
        return when (target.type) {
            Q.PROPERTY -> listOf("on${capitalized}Changed")
            Q.SIGNAL -> listOf("on$capitalized")
            else -> emptyList()
        }
    }
}

package me.kevinlot.lite.qml

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.Language
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.FileViewProvider
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.qml.psi.QmlImport
import me.kevinlot.lite.qml.psi.QmlObject
import me.kevinlot.lite.qml.resolve.QmlTypes
import me.kevinlot.lite.typescript.resolve.TsHostDecl
import me.kevinlot.lite.typescript.resolve.TsTy
import javax.swing.Icon

/** A QML document: a component whose type name is the file name (`Button.qml` defines `Button`). */
class QmlFile(
    viewProvider: FileViewProvider,
) : PsiFileBase(viewProvider, QmlLanguage),
    TsHostDecl {
    val componentName: String get() = name.substringBefore('.')

    val imports: List<QmlImport> get() = PsiTreeUtil.getChildrenOfTypeAsList(this, QmlImport::class.java)

    val isTypeInfo: Boolean get() = name.endsWith(".qmltypes")

    val rootObject: QmlObject? get() = findChildByClass(QmlObject::class.java)

    override fun getFileType() = when {
        isTypeInfo -> QmlTypesFileType
        else -> QmlFileType
    }

    /** Used as a JavaScript value (`Style.margin` on a singleton, `Panel.Mode` on an enum): its root object. */
    override fun hostType(): TsTy = rootObject?.let { QmlTypes.instance(it) } ?: TsTy.Unknown

    override fun toString(): String = "QML file"
}

object QmlFileType : LanguageFileType(QmlLanguage) {
    private val ICON: Icon by lazy { IconLoader.getIcon("/icons/qml.svg", QmlFileType::class.java) }

    override fun getDefaultExtension(): String = "qml"

    override fun getDescription(): String = "QML document"

    override fun getDisplayName(): String = "QML"

    override fun getIcon(): Icon = ICON

    override fun getName(): String = "QML (Lite)"
}

object QmlLanguage : Language("LiteQml") {
    override fun getDisplayName(): String = "QML"

    private fun readResolve(): Any = QmlLanguage
}

/** `.qmltypes`: Qt's descriptions of C++ types, written in QML syntax (`Component { Property { … } }`). */
object QmlTypesFileType : LanguageFileType(QmlLanguage, true) {
    override fun getDefaultExtension(): String = "qmltypes"

    override fun getDescription(): String = "Qt type description"

    override fun getDisplayName(): String = "QML types"

    override fun getIcon(): Icon = QmlFileType.icon

    override fun getName(): String = "QML types (Lite)"
}

package me.kevinlot.lite.qml

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.Language
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteFileType
import me.kevinlot.lite.qml.psi.QmlImport
import me.kevinlot.lite.qml.psi.QmlObject
import me.kevinlot.lite.qml.resolve.QmlTypes
import me.kevinlot.lite.typescript.resolve.TsHostDecl
import me.kevinlot.lite.typescript.resolve.TsType

/** A QML document: a component whose type name is the file name (`Button.qml` defines `Button`). */
class QmlFile(
    viewProvider: FileViewProvider,
) : PsiFileBase(
    viewProvider,
    QmlLanguage,
), TsHostDecl {
    val componentName: String
        get() {
            return name.substringBefore('.')
        }

    val imports: List<QmlImport>
        get() {
            return PsiTreeUtil.getChildrenOfTypeAsList(this, QmlImport::class.java)
        }

    val isTypeInfo: Boolean
        get() {
            return name.endsWith(".qmltypes")
        }

    val rootObject: QmlObject?
        get() {
            return findChildByClass(QmlObject::class.java)
        }

    override fun getFileType(): FileType {
        return if (isTypeInfo) QmlTypesFileType else QmlFileType
    }

    /** Used as a JavaScript value (`Style.margin` on a singleton, `Panel.Mode` on an enum): its root object. */
    override fun hostType(): TsType {
        return rootObject?.let { QmlTypes.instance(it) } ?: TsType.Unknown
    }

    override fun toString(): String {
        return "QML file"
    }
}

object QmlFileType : LiteFileType(
    QmlLanguage,
    description = "QML document",
    displayName = "QML",
    extension = "qml",
    icon = "/icons/qml.svg",
    name = "QML (Lite)",
)

object QmlLanguage : Language(
    "LiteQml",
) {
    override fun getDisplayName(): String {
        return "QML"
    }

    private fun readResolve(): Any {
        return QmlLanguage
    }
}

/** `.qmltypes`: Qt's descriptions of C++ types, written in QML syntax (`Component { Property { … } }`). */
object QmlTypesFileType : LiteFileType(
    QmlLanguage,
    description = "Qt type description",
    displayName = "QML types",
    extension = "qmltypes",
    icon = "/icons/qml.svg",
    name = "QML types (Lite)",
    secondary = true,
)

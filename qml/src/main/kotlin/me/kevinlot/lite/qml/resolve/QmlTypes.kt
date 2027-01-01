package me.kevinlot.lite.qml.resolve

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.qml.QmlFile
import me.kevinlot.lite.qml.parser.QmlElementTypes as Q
import me.kevinlot.lite.qml.psi.QmlImport
import me.kevinlot.lite.qml.psi.QmlNamed
import me.kevinlot.lite.qml.psi.QmlObject
import me.kevinlot.lite.typescript.resolve.TsHostType
import me.kevinlot.lite.typescript.resolve.TsType
import me.kevinlot.lite.typescript.resolve.TsTypes

/** QML values seen from JavaScript: objects (and Qt types) whose members are QML members. */
object QmlTypes {
    private val COMPONENTS = Key.create<CachedValue<Map<CppTypeName, QmlObject>>>("lite.qml.components")
    private val EXPORTS = Key.create<CachedValue<Map<String, QmlObject>>>("lite.qml.exports")
    private val EXPORTED_NAME = Regex("\"([^\" ]+)[^\"]*\"")

    /** QML basic types and C++ value types → the JavaScript builtin describing their members (jsroot.qmltypes). */
    private val BASIC = mapOf(
        "string" to "String",
        "QString" to "String",
        "url" to "String",
        "QUrl" to "String",
        "int" to "Number",
        "real" to "Number",
        "double" to "Number",
        "number" to "Number",
        "float" to "Number",
        "qreal" to "Number",
        "bool" to "Boolean",
        "list" to "Array",
        "QVariantList" to "Array",
        "QStringList" to "Array",
        "date" to "Date",
        "QDateTime" to "Date",
    )

    /** `Component`s of a `.qmltypes` file by C++ name. */
    fun components(file: QmlFile): Map<CppTypeName, QmlObject> {
        return LiteCache.cached(
            file,
            COMPONENTS,
            QmlLibraryOracle,
        ) {
            file
                .rootObject
                ?.members
                .orEmpty()
                .filterIsInstance<QmlObject>()
                .filter { it.typeName == "Component" }
                .mapNotNull { c -> c.field("name")?.let { CppTypeName(it) to c } }
                .toMap()
        }
    }

    /** `Component`s of a `.qmltypes` file by exported QML name: `QtQuick/Item`. */
    fun exports(file: QmlFile): Map<String, QmlObject> {
        return LiteCache.cached(
            file,
            EXPORTS,
            QmlLibraryOracle,
        ) {
            val out = HashMap<String, QmlObject>()
            for (c in components(file).values) {
                val list = c
                    .binding("exports")
                    ?.value
                    ?.text
                    ?: continue
                EXPORTED_NAME
                    .findAll(list)
                    .forEach { out.putIfAbsent(it.groupValues[1], c) }
            }
            out
        }
    }

    fun instance(obj: QmlObject): TsType {
        return TsType.Host(Instance(obj))
    }

    fun isTypeInfo(
        e: PsiElement,
        kind: String,
    ): Boolean {
        return e is QmlObject && e.typeName == kind && (e.containingFile as? QmlFile)?.isTypeInfo == true
    }

    fun namespace(import: QmlImport): TsType {
        return TsType.Host(Namespace(import))
    }

    /** The object behind a type target: a document's root, an inline component's object, a Qt `Component`. */
    fun objectOf(target: PsiElement): QmlObject? {
        return when {
            target is QmlFile -> target.rootObject
            target is QmlObject -> target
            target.node?.elementType == Q.INLINE_COMPONENT -> PsiTreeUtil.getChildOfType(target, QmlObject::class.java)
            else -> null
        }
    }

    /** Type of a QML declaration used as a JavaScript value. */
    fun ofDeclaration(d: QmlNamed): TsType {
        return when (d.type) {
            Q.ID -> (d.parent?.parent as? QmlObject)?.let { instance(it) } ?: TsType.Unknown
            Q.INLINE_COMPONENT -> objectOf(d)?.let { instance(it) } ?: TsType.Unknown
            Q.PROPERTY -> propertyType(d)
            else -> TsType.Unknown
        }
    }

    /** A Qt description used as a value: a `Property` → its type, a `Component` → itself; a QML object → itself. */
    fun ofObjectValue(obj: QmlObject): TsType {
        if (isTypeInfo(obj, "Property")) {
            val type = obj.field("type") ?: return TsType.Unknown
            BASIC[type]?.let { return builtin(it, obj) }
            return typeComponent(type, obj)?.let { instance(it) } ?: TsType.Unknown
        }
        if (isTypeInfo(obj, "Method") || isTypeInfo(obj, "Signal") || isTypeInfo(obj, "Enum")) return TsType.Unknown
        if (isTypeInfo(obj, "Component")) return TsType.Host(TypeValue(obj))
        return instance(obj)
    }

    /** Type targets of a member (for `anchors.fill`, `font { … }`): a property's type, a Qt property's C++ type. */
    fun typeTargets(member: PsiElement): List<PsiElement> {
        return when {
            member is QmlNamed && member.type == Q.PROPERTY -> {
                (member.value as? QmlObject)?.let { listOf(it) }
                    ?: member.typeRef?.let { QmlResolver.resolveType(it) }.orEmpty()
            }
            isTypeInfo(member, "Property") -> {
                val component = (member as QmlObject)
                    .field("type")
                    ?.let { typeComponent(it, member) }
                listOfNotNull(component)
            }
            else -> emptyList()
        }
    }

    private fun builtin(
        name: String,
        place: PsiElement,
    ): TsType {
        return QmlEnvironment
            .jsRoot(place.project)
            ?.let { components(it)[CppTypeName(name)] }
            ?.let { instance(it) }
            ?: TsType.Unknown
    }

    private fun propertyType(p: QmlNamed): TsType {
        val value = p.value
        if (p.isAlias) return TsTypes.of(value)
        if (value is QmlObject) return instance(value)
        val typeRef = p.typeRef ?: return TsType.Unknown
        val typeName = typeRef.referencedName ?: return TsType.Unknown
        BASIC[typeName]?.let { return builtin(it, p) }
        if (typeName == "var" || typeName == "variant") return TsTypes.of(value)
        return QmlResolver
            .resolveType(typeRef)
            .firstNotNullOfOrNull { objectOf(it) }
            ?.let { instance(it) }
            ?: TsType.Unknown
    }

    /** The Qt description of the C++ type of a `Property` (`QQuickItem*` is `QQuickItem`). */
    private fun typeComponent(
        type: String,
        place: PsiElement,
    ): QmlObject? {
        val cppName = CppTypeName.ofProperty(type)
        return QmlTypeInfo.component(cppName, place.project)
    }

    /** A QML object (or Qt type description) as a JavaScript value. */
    data class Instance(
        val obj: QmlObject,
    ) : TsHostType {
        override fun hostMembers(name: String): List<PsiElement> {
            return QmlResolver.members(obj, name)
        }
    }

    /** `import org.kde.kirigami as Kirigami`: `Kirigami.Units` is a type of that module. */
    data class Namespace(
        val import: QmlImport,
    ) : TsHostType {
        override fun hostMembers(name: String): List<PsiElement> {
            return QmlResolver.typesOf(import, name)
        }
    }

    /** A Qt type named in JavaScript (`Text.AlignLeft`, `Theme.colorSet`). */
    data class TypeValue(
        val component: QmlObject,
    ) : TsHostType {
        override fun hostMembers(name: String): List<PsiElement> {
            return QmlResolver.typeValueMembers(component, name)
        }
    }
}

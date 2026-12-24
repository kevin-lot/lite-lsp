package me.kevinlot.lite.qml.resolve

import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.qml.QmlFile
import me.kevinlot.lite.qml.parser.QmlElementTypes as Q
import me.kevinlot.lite.qml.psi.QmlImport
import me.kevinlot.lite.qml.psi.QmlModuleUri
import me.kevinlot.lite.qml.psi.QmlNamed
import me.kevinlot.lite.qml.psi.QmlObject
import me.kevinlot.lite.qml.psi.QmlPropertyRef
import me.kevinlot.lite.qml.psi.QmlTypeRef
import me.kevinlot.lite.typescript.TsFile
import me.kevinlot.lite.typescript.psi.TsFunction
import me.kevinlot.lite.typescript.psi.TsPsiFactory

/** A property in a binding: renaming `foo` turns `onFooChanged:` into `onBarChanged:`. */
class QmlPropertyReference(
    element: QmlPropertyRef,
) : LiteReference<QmlPropertyRef>(
    element,
    { element.nameElement },
) {
    override fun renameIdentifier(
        nameToken: PsiElement,
        newName: String,
    ): PsiElement {
        val old = nameToken.text
        val factory = TsPsiFactory(element.project)
        if (!QmlResolver.isHandler(old)) return factory.identifier(newName)
        val ofProperty = old.endsWith("Changed")
            && resolveTargets().any { it.node.elementType == Q.PROPERTY || QmlTypes.isTypeInfo(it, "Property") }
        val suffix = if (ofProperty) "Changed" else ""
        val handlerName = "on" + newName.replaceFirstChar { it.uppercase() } + suffix
        return factory.identifier(handlerName)
    }

    override fun resolveTargets(): List<PsiElement> = QmlResolver.resolveProperty(element)
}

/** A type name → its document (`Button.qml`), inline component or Qt type description. */
class QmlTypeReference(
    element: QmlTypeRef,
) : PsiPolyVariantReferenceBase<QmlTypeRef>(
    element,
    element.nameElement?.textRangeInParent ?: TextRange.EMPTY_RANGE,
) {
    private companion object {
        val RESOLVER = ResolveCache.PolyVariantResolver<QmlTypeReference> { ref, _ ->
            QmlResolver
                .resolveType(ref.element)
                .map { PsiElementResolveResult(it) }
                .toTypedArray()
        }
    }

    /** Renaming `Button.qml` renames its uses. */
    override fun handleElementRename(newElementName: String): PsiElement {
        val name = element.nameElement ?: return element
        val typeName = newElementName.removeSuffix(".qml")
        val renamed = TsPsiFactory(element.project).identifier(typeName)
        name.replace(renamed)
        return element
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return ResolveCache
            .getInstance(element.project)
            .resolveWithCaching(this, RESOLVER, true, incompleteCode)
    }
}

/**
 * QML lookup. Types: inline components, the folder (`qmldir`), then imports. Members: the object's own, then its type's. JavaScript names:
 * ids, the scope object, the component root, types, JavaScript imports, then globals.
 */
object QmlResolver {
    private val GUARD = RecursionGuard(40)
    private val TYPE = Key.create<CachedValue<List<PsiElement>>>("lite.qml.type")
    private val PROPERTY = Key.create<CachedValue<List<PsiElement>>>("lite.qml.property")
    private val IDS = Key.create<CachedValue<Map<String, QmlNamed>>>("lite.qml.ids")
    private val INLINE_COMPONENTS = Key.create<CachedValue<Map<String, List<QmlNamed>>>>("lite.qml.inlineComponents")
    private val COMPONENT_MEMBERS = Key.create<CachedValue<Map<String, List<QmlObject>>>>("lite.qml.componentMembers")
    private val HANDLER = Regex("^on[A-Z]")
    private val QUOTED = Regex("\"([^\"]+)\"")

    fun ids(file: PsiFile): Map<String, QmlNamed> {
        return LiteCache.cached(
            file,
            IDS,
            QmlLibraryOracle,
        ) {
            PsiTreeUtil
                .findChildrenOfType(file, QmlNamed::class.java)
                .filter { it.type == Q.ID }
                .mapNotNull { named -> named.name?.let { it to named } }
                .toMap()
        }
    }

    fun isHandler(name: String) = HANDLER.containsMatchIn(name)

    /** An unqualified JavaScript name inside [scope] (the object holding the binding or function). */
    fun javaScriptName(
        name: String,
        scope: QmlObject,
    ): List<PsiElement> {
        return GUARD.run(
            emptyList(),
        ) {
            val file = scope.containingFile as? QmlFile ?: return@run emptyList()
            ids(file)[name]?.let { return@run listOf(it) }
            members(scope, name)
                .ifEmpty { null }
                ?.let { return@run it }
            val root = PsiTreeUtil
                .findFirstParent(scope, true) { it.node?.elementType == Q.INLINE_COMPONENT }
                ?.let { QmlTypes.objectOf(it) }
                ?: file.rootObject
            if (root != null && root != scope)
                members(root, name)
                    .ifEmpty { null }
                    ?.let { return@run it }
            // types: singletons, enums, attached objects (`Units.gridUnit`), and value types in annotations (`x: int`)
            typeNamed(name, null, file)
                .ifEmpty { null }
                ?.let { return@run it }
            javaScriptImport(file, name)?.let { return@run listOf(it) }
            QmlEnvironment
                .jsRoot(file.project)
                ?.let { QmlTypes.components(it)[CppTypeName("GlobalObject")] }
                ?.let { members(it, name) }
                .orEmpty()
        }
    }

    /** Members named [name] of a type target (document, inline component, Qt type) or of an object. */
    fun members(
        target: PsiElement,
        name: String,
    ): List<PsiElement> {
        return GUARD.run(
            emptyList(),
        ) {
            val obj = QmlTypes.objectOf(target) ?: return@run emptyList()
            if (QmlTypes.isTypeInfo(obj, "Component")) return@run componentMembers(obj, name)
            val declared = obj
                .members
                .filter { m ->
                    when (m) {
                        is QmlNamed -> m.type != Q.ID && m.name == name
                        is TsFunction -> m.name == name
                        else -> false
                    }
                }
            val enumMembers = obj
                .members
                .filter { it.node.elementType == Q.ENUM }
                .flatMap { e -> e.children.filter { it is QmlNamed && it.name == name } }
            val own = declared + enumMembers
            own.ifEmpty { obj.typeRef?.let { resolveType(it) }.orEmpty().flatMap { members(it, name) } }
        }
    }

    fun resolveProperty(ref: QmlPropertyRef): List<PsiElement> {
        return LiteCache.cachedNonRecursive(
            ref,
            PROPERTY,
            QmlLibraryOracle,
            emptyList(),
        ) {
            val name = ref.referencedName ?: return@cachedNonRecursive emptyList()
            val q = ref.qualifier
            val file = ref.containingFile as? QmlFile
            when {
                // `Layout` in `Layout.fillWidth`, `QQC2` in `QQC2.ToolTip.text`: a type (or an import alias)
                q == null && ref.parent is QmlPropertyRef && name.first().isUpperCase() && file != null -> {
                    aliasImport(file, name)?.let { listOf(it) } ?: typeNamed(name, null, file)
                }
                q != null -> {
                    resolveProperty(q).flatMap { t ->
                        when {
                            t is QmlImport -> typesOf(t, name)
                            isTypeTarget(t) -> attachedMembers(listOf(t), name)
                            else -> QmlTypes.typeTargets(t).flatMap { memberOrHandler(it, name) }
                        }
                    }
                }
                else -> contextTargets(ref).flatMap { memberOrHandler(it, name) }
            }
        }
    }

    fun resolveType(ref: QmlTypeRef): List<PsiElement> {
        return LiteCache.cachedNonRecursive(
            ref,
            TYPE,
            QmlLibraryOracle,
            emptyList(),
        ) {
            val file = ref.containingFile as? QmlFile ?: return@cachedNonRecursive emptyList()
            val name = ref.referencedName ?: return@cachedNonRecursive emptyList()
            typeNamed(name, ref.qualifier, file)
        }
    }

    /** Targets: a [QmlFile] (a document), an inline component, or a Qt `Component` description. */
    fun typeNamed(
        name: String,
        qualifier: String?,
        file: QmlFile,
    ): List<PsiElement> {
        return GUARD.run(
            emptyList(),
        ) {
            if (file.isTypeInfo) return@run emptyList()
            val imports = file.imports
            if (qualifier != null) {
                // `Controls.Button` (import alias), or `Document.Inline` (inline component of another document)
                val viaAlias = imports
                    .filter { it.alias == qualifier }
                    .flatMap { typesInImport(it, name, file) }
                if (viaAlias.isNotEmpty()) return@run viaAlias
                return@run typeNamed(qualifier, null, file)
                    .filterIsInstance<QmlFile>()
                    .flatMap { inlineComponents(it, name) }
            }
            inlineComponents(file, name)
                .ifEmpty { null }
                ?.let { return@run it }
            val dir = file.originalFile.virtualFile?.parent
            dir
                ?.let { d -> typesInDirectory(d, name, file) }
                ?.ifEmpty { null }
                ?.let { return@run it }
            imports
                .filter { it.alias == null }
                .flatMap { typesInImport(it, name, file) }
                .ifEmpty { null }
                ?.let { return@run it }
            val builtin = QmlEnvironment
                .builtins(file.project)
                ?.let { QmlTypes.exports(it)["QML/$name"] }
            if (builtin != null) return@run listOf(builtin)
            val document = dir
                ?.findChild("$name.qml")
                ?.let { PsiManager.getInstance(file.project).findFile(it) }
            listOfNotNull(document)
        }
    }

    /** Types an import brings, by name (for an aliased import used in JavaScript). */
    fun typesOf(
        import: QmlImport,
        name: String,
    ): List<PsiElement> = (import.containingFile as? QmlFile)?.let { typesInImport(import, name, it) }.orEmpty()

    /** A Qt type used as a JavaScript value: its enums and static members, else its attached object (`Theme.colorSet`). */
    fun typeValueMembers(
        component: QmlObject,
        name: String,
    ): List<PsiElement> = members(component, name).ifEmpty { attachedMembers(listOf(component), name) }

    private fun aliasImport(
        file: QmlFile,
        name: String,
    ): QmlImport? = file.imports.firstOrNull { it.alias == name && it.uri != null }

    /** `Layout.fillWidth`, `Component.onCompleted`: members of the type's attached type. */
    private fun attachedMembers(
        types: List<PsiElement>,
        name: String,
    ): List<PsiElement> {
        return types.flatMap { t ->
            val component = QmlTypes
                .objectOf(t)
                ?.takeIf { QmlTypes.isTypeInfo(it, "Component") }
                ?: return@flatMap emptyList()
            val attachedType = component.field("attachedType") ?: return@flatMap emptyList()
            val attached = QmlTypeInfo.component(CppTypeName(attachedType), component.project) ?: return@flatMap emptyList()
            memberOrHandler(attached, name)
        }
    }

    /** Members of a Qt type description by name, an `Enum` also by each of its values. */
    private fun componentMembers(component: QmlObject): Map<String, List<QmlObject>> {
        return LiteCache.cached(
            component,
            COMPONENT_MEMBERS,
            QmlLibraryOracle,
        ) {
            component
                .members
                .filterIsInstance<QmlObject>()
                .flatMap { m ->
                    val name = m.field("name")
                    (listOfNotNull(name) + enumValues(m))
                        .distinct()
                        .map { it to m }
                }
                .groupBy({ (name, _) -> name }, { (_, member) -> member })
        }
    }

    /** A Qt type description: `Property`/`Signal`/`Method`/`Enum` children, enum values, then the prototype chain. */
    private fun componentMembers(
        component: QmlObject,
        name: String,
    ): List<PsiElement> {
        val own = componentMembers(component)[name].orEmpty()
        if (own.isNotEmpty()) return own
        val project = component.project
        val prototype = component.field("prototype")
        val extension = component.field("extension")
        return listOfNotNull(prototype, extension)
            .mapNotNull { QmlTypeInfo.component(CppTypeName(it), project) }
            .flatMap { members(it, name) }
    }

    /** What a binding's names are members of: its object, or the type of its group (`font { bold: … }`). */
    private fun contextTargets(ref: QmlPropertyRef): List<PsiElement> {
        // `anchors` in `anchors.fill`: the whole path belongs to the binding
        var top: PsiElement = ref
        while (top.parent is QmlPropertyRef) top = top.parent
        // binding / group / `Behavior on x` / `required x` → object body → its object (or group)
        return when (val owner = top.parent?.parent?.parent) {
            is QmlObject -> listOf(owner)
            null -> emptyList()
            else -> {
                (owner.firstChild as? QmlPropertyRef)
                    ?.takeIf { owner.node.elementType == Q.GROUP }
                    ?.let { resolveProperty(it) }
                    .orEmpty()
                    .flatMap { QmlTypes.typeTargets(it) }
            }
        }
    }

    private fun enumValues(member: QmlObject): List<String> {
        if (member.typeName != "Enum") return emptyList()
        val values = member
            .binding("values")
            ?.value
            ?.text
            ?: return emptyList()
        return QUOTED
            .findAll(values)
            .map { it.groupValues[1] }
            .toList()
    }

    private fun inlineComponents(file: QmlFile): Map<String, List<QmlNamed>> {
        return LiteCache.cached(
            file,
            INLINE_COMPONENTS,
            QmlLibraryOracle,
        ) {
            PsiTreeUtil
                .findChildrenOfType(file, QmlNamed::class.java)
                .filter { it.type == Q.INLINE_COMPONENT }
                .mapNotNull { c -> c.name?.let { it to c } }
                .groupBy({ (name, _) -> name }, { (_, member) -> member })
        }
    }

    private fun inlineComponents(
        file: QmlFile,
        name: String,
    ): List<PsiElement> = inlineComponents(file)[name].orEmpty()

    private fun isScript(path: LinkPath) = path.value.endsWith(".js") || path.value.endsWith(".mjs")

    private fun isTypeTarget(t: PsiElement): Boolean {
        return t is QmlFile || t.node?.elementType == Q.INLINE_COMPONENT || QmlTypes.isTypeInfo(t, "Component")
    }

    /** `import "util.js" as Util` (the script), `import QtQuick.Controls as QQC2` (the import: a namespace of types). */
    private fun javaScriptImport(
        file: QmlFile,
        name: String,
    ): PsiElement? {
        val import = file
            .imports
            .firstOrNull { it.alias == name }
            ?: return null
        val path = import
            .path
            ?.takeIf { isScript(it) }
            ?: return import
        val vf = file
            .originalFile
            .virtualFile
            ?.parent
            ?.findFileByRelativePath(path.value)
            ?: return null
        return PsiManager.getInstance(file.project).findFile(vf) as? TsFile
    }

    /** `onClicked` → signal `clicked`; `onWidthChanged` → property `width` (or a `widthChanged` signal). */
    private fun memberOrHandler(
        target: PsiElement,
        name: String,
    ): List<PsiElement> {
        members(target, name)
            .ifEmpty { null }
            ?.let { return it }
        if (!isHandler(name)) return emptyList()
        val signal = name
            .substring(2)
            .replaceFirstChar { it.lowercase() }
        members(target, signal)
            .ifEmpty { null }
            ?.let { return it }
        if (!signal.endsWith("Changed")) return emptyList()
        val property = signal.removeSuffix("Changed")
        return members(target, property)
    }

    /** Types of module [uri]: its `qmldir` documents, its `.qmltypes` exports, and the modules it imports. */
    private fun moduleTypes(
        uri: QmlModuleUri,
        name: String,
        file: QmlFile,
        seen: MutableSet<QmlModuleUri>,
    ): List<PsiElement> {
        if (!seen.add(uri)) return emptyList()
        val from = file.originalFile.virtualFile ?: return emptyList()
        val manager = PsiManager.getInstance(file.project)
        val out = mutableListOf<PsiElement>()
        for (dir in QmlEnvironment.moduleDirs(uri, from, file.project)) {
            val qmldir = QmlDirs.read(dir)
            if (qmldir == null) {
                dir
                    .findChild("$name.qml")
                    ?.let { manager.findFile(it) }
                    ?.let { out += it }
                continue
            }
            qmldir
                .types[name]
                ?.let { dir.findFileByRelativePath(it.value) }
                ?.let { manager.findFile(it) }
                ?.let { out += it }
            for (info in qmldir.typeInfo) {
                val types = dir.findFileByRelativePath(info.value)?.let { manager.findFile(it) } as? QmlFile ?: continue
                QmlTypes
                    .exports(types)["$uri/$name"]
                    ?.let { out += it }
            }
            if (out.isEmpty()) qmldir.imports.forEach { out += moduleTypes(it, name, file, seen) }
        }
        return out.distinct()
    }

    private fun typesInDirectory(
        dir: VirtualFile,
        name: String,
        from: PsiFile,
    ): List<PsiElement> {
        val manager = PsiManager.getInstance(from.project)
        val declared = QmlDirs
            .read(dir)
            ?.types
            ?.get(name)
            ?.let { dir.findFileByRelativePath(it.value) }
        val document = (declared ?: dir.findChild("$name.qml"))?.let { manager.findFile(it) }
        return listOfNotNull(document)
    }

    private fun typesInImport(
        import: QmlImport,
        name: String,
        file: QmlFile,
    ): List<PsiElement> {
        val from = file.originalFile.virtualFile ?: return emptyList()
        import
            .path
            ?.let { path ->
                if (isScript(path)) return emptyList()
                val dir = from
                    .parent
                    ?.findFileByRelativePath(path.value)
                    ?.takeIf { it.isDirectory }
                    ?: return emptyList()
                return typesInDirectory(dir, name, file)
            }
        val uri = import.uri ?: return emptyList()
        return moduleTypes(uri, name, file, HashSet())
    }
}

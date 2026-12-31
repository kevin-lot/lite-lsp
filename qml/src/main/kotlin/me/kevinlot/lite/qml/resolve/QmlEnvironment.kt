package me.kevinlot.lite.qml.resolve

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.LibraryOracle
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.ModificationStamp
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.qml.QmlFile
import me.kevinlot.lite.qml.psi.QmlModuleUri
import me.kevinlot.lite.qml.psi.QmlObject

/** A module's `qmldir`: its QML types, singletons, implied imports and type-info files. */
data class QmlDir(
    val types: Map<String, LinkPath>,
    val singletons: Set<String>,
    val imports: List<QmlModuleUri>,
    val typeInfo: List<LinkPath>,
)

object QmlDirs {
    private val cache = ConcurrentHashMap<FilePath, Read>()
    private val SPACES = Regex("\\s+")
    private val TYPE_LINE = Regex("^(singleton\\s+|internal\\s+)?([A-Z]\\w*)\\s+(?:[\\d.]+\\s+)?(\\S+\\.(?:qml|js|mjs))$")

    fun read(dir: VirtualFile): QmlDir? {
        val file = dir.findChild("qmldir") ?: return null
        val path = FilePath(file.path)
        cache[path]?.let { (stamp, d) -> if (stamp == ModificationStamp.of(file)) return d }
        val text = when (val loaded = LiteFiles.loadText(file)) {
            is Outcome.Err -> return null
            is Outcome.Ok -> loaded.value
        }
        val types = LinkedHashMap<String, LinkPath>()
        val singletons = HashSet<String>()
        val imports = mutableListOf<QmlModuleUri>()
        val typeInfo = mutableListOf<LinkPath>()
        text
            .lineSequence()
            .map { it.trim() }
            .forEach { line ->
                val words = line.split(SPACES)
                when (words.firstOrNull()) {
                    // QtQuick.Controls: `default import QtQuick.Controls.Basic` (the `optional` styles are
                    // alternatives)
                    "default" -> if (words.getOrNull(1) == "import") {
                        words
                            .getOrNull(2)
                            ?.let { imports += QmlModuleUri(it) }
                    }
                    "import" -> words.getOrNull(1)?.let { imports += QmlModuleUri(it) }
                    "typeinfo" -> words.getOrNull(1)?.let { typeInfo += LinkPath(it) }
                    else -> {
                        TYPE_LINE
                            .find(line)
                            ?.let { m ->
                                val name = m.groupValues[2]
                                if (name !in types) types[name] = LinkPath(m.groupValues[3])
                                if (m.groupValues[1].startsWith("singleton")) singletons += name
                            }
                    }
                }
            }
        return QmlDir(types, singletons, imports, typeInfo).also { cache[path] = Read(ModificationStamp.of(file), it) }
    }

    /** The content of a `qmldir` when its modification stamp was [stamp]. */
    private data class Read(
        val stamp: ModificationStamp,
        val dir: QmlDir,
    )
}

/**
 * Where QML modules live: Qt's import paths (`QML_IMPORT_PATH`, then the system Qt), the Quickshell config root for
 * `qs.*` (the folder of `shell.qml`, never above the project), and the project itself.
 */
object QmlEnvironment {
    private val SYSTEM_PATHS = listOf(
        "/usr/lib64/qt6/qml",
        "/usr/lib/qt6/qml",
        "/usr/lib/x86_64-linux-gnu/qt6/qml",
        "/usr/lib/aarch64-linux-gnu/qt6/qml",
        "/usr/local/lib/qt6/qml",
        "/opt/homebrew/share/qt/qml",
    )

    val importPaths: List<VirtualFile> by lazy {
        val env = listOf("QML_IMPORT_PATH", "QML2_IMPORT_PATH")
            .flatMap { System.getenv(it)?.split(':').orEmpty() }
            .filter { it.isNotBlank() }
        val fs = LocalFileSystem.getInstance()
        (env + SYSTEM_PATHS)
            .distinct()
            .mapNotNull { fs.findFileByPath(it) }
            .filter { it.isDirectory }
    }

    fun builtins(project: Project): QmlFile? {
        return typeInfoFile(project, "builtins.qmltypes")
    }

    fun isLibrary(vf: VirtualFile): Boolean {
        return importPaths.any { VfsUtilCore.isAncestor(it, vf, false) }
    }

    fun jsRoot(project: Project): QmlFile? {
        return typeInfoFile(project, "jsroot.qmltypes")
    }

    /**
     * `QtQuick.Layouts` → `<qt>/qml/QtQuick/Layouts`; `qs.Widgets` → `<shell root>/Widgets`; `MyModule` →
     * `<project>/MyModule`.
     */
    fun moduleDirs(
        uri: QmlModuleUri,
        from: VirtualFile,
        project: Project,
    ): List<VirtualFile> {
        val rel = uri
            .value
            .replace('.', '/')
        if (rel == "qs" || rel.startsWith("qs/")) {
            val root = quickshellRoot(from, project) ?: return emptyList()
            if (rel == "qs") return listOf(root)
            val path = rel.removePrefix("qs/")
            val dir = root.findFileByRelativePath(path)
            return listOfNotNull(dir)
        }
        val content = ProjectFileIndex
            .getInstance(project)
            .getContentRootForFile(from)
        return (importPaths + listOfNotNull(content)).mapNotNull {
            it
                .findFileByRelativePath(rel)
                ?.takeIf { d -> d.isDirectory }
        }
    }

    /** The folder holding `shell.qml` above [from], bounded by its content root. */
    fun quickshellRoot(
        from: VirtualFile,
        project: Project,
    ): VirtualFile? {
        val bound = ProjectFileIndex
            .getInstance(project)
            .getContentRootForFile(from)
        var dir: VirtualFile? = if (from.isDirectory) from else from.parent
        while (dir != null) {
            if (dir.findChild("shell.qml") != null) return dir
            if (dir == bound) return null
            dir = dir.parent
        }
        return null
    }

    private fun typeInfoFile(
        project: Project,
        name: String,
    ): QmlFile? {
        return importPaths
            .firstNotNullOfOrNull { it.findChild(name) }
            ?.let { PsiManager.getInstance(project).findFile(it) as? QmlFile }
    }
}

/** Qt's own files never change during a session. */
object QmlLibraryOracle : LibraryOracle {
    override fun isLibrary(e: PsiElement): Boolean {
        return e.containingFile?.originalFile?.virtualFile?.let { QmlEnvironment.isLibrary(it) } == true
    }

    override fun tracker(e: PsiElement): ModificationTracker {
        return ModificationTracker.NEVER_CHANGED
    }
}

/**
 * C++ types of `.qmltypes` files by C++ name (`QQuickItem`), for prototypes, attached types and property types. Built
 * once from the text of every `.qmltypes` under the import paths (Component names sit at 8 spaces).
 */
object QmlTypeInfo {
    private val COMPONENT_NAME = Regex(
        "^ {8}name: \"([^\"]+)\"",
        RegexOption.MULTILINE,
    )

    @Volatile
    private var byName: Map<CppTypeName, FilePath>? = null

    /** The `Component { name: "[cppName]" }` of the Qt type descriptions. */
    fun component(
        cppName: CppTypeName,
        project: Project,
    ): QmlObject? {
        val path = registry()[cppName] ?: return null
        val file = LocalFileSystem
            .getInstance()
            .findFileByPath(path.value)
            ?.let { PsiManager.getInstance(project).findFile(it) } as? QmlFile
            ?: return null
        return QmlTypes.components(file)[cppName]
    }

    @Synchronized
    private fun load(): Map<CppTypeName, FilePath> {
        byName?.let { return it }
        val out = HashMap<CppTypeName, FilePath>()
        // plain files: the import paths hold thousands of files the VFS does not need to know
        for (root in QmlEnvironment.importPaths) {
            File(root.path)
                .walkTopDown()
                .filter { it.isFile && it.name.endsWith(".qmltypes") }
                .forEach { f ->
                    val text = when (val read = LiteFiles.readText(f)) {
                        is Outcome.Err -> return@forEach
                        is Outcome.Ok -> read.value
                    }
                    COMPONENT_NAME
                        .findAll(text)
                        .forEach { out.putIfAbsent(
                            CppTypeName(it.groupValues[1]),
                            FilePath(f.path),
                        ) }
                }
        }
        byName = out
        return out
    }

    private fun registry(): Map<CppTypeName, FilePath> {
        return byName ?: load()
    }
}

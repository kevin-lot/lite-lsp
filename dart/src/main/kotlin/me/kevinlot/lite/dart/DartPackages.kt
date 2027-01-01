package me.kevinlot.lite.dart

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import java.io.File
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.FoldersAbove
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.LiteFiles
import me.kevinlot.lite.core.LiteText
import me.kevinlot.lite.core.Outcome

/** Where `package:` and `dart:` URIs lead: the `lib` folder of each package, the SDK and the Flutter engine. */
class DartPackages(
    val packages: Map<String, VirtualFile>,
    val sdk: VirtualFile?,
    val engine: VirtualFile?,
) {
    companion object {
        private val KNOWN = Key.create<DartPackages>("lite.dart.packages.known")
        private val NAME_LINE = Regex("""(?m)^name:\s*['"]?([\w.]+)""")
        private val NO_PACKAGES = DartPackages(emptyMap(), null, null)
        private val PACKAGES = Key.create<CachedValue<DartPackages>>("lite.dart.packages")

        /**
         * The packages of the nearest `.dart_tool/package_config.json` above [context] (written by `pub get`), plus the
         * packages of the project itself: a `pubspec.yaml` beside or above the file names its `lib` folder.
         */
        fun of(context: PsiFile): DartPackages {
            val dir = context.originalFile.containingDirectory ?: return NO_PACKAGES
            return CachedValuesManager.getCachedValue(
                dir,
                PACKAGES,
            ) {
                val folders = FoldersAbove.all(dir.virtualFile)
                val config = folders.find(LinkPath(
                    ".dart_tool/package_config.json",
                ))
                // the last package of a name wins in the map: it must be the nearest one
                val own = folders
                    .reversed()
                    .mapNotNull { folder ->
                        val name = folder
                            .findChild("pubspec.yaml")
                            ?.let(::nameIn)
                        folder
                            .findChild("lib")
                            ?.let { lib -> name?.let { it to lib } }
                    }
                // a package of the pub cache or the SDK has no configuration of its own, or one without the SDK: the
                // project's last one fills in
                val known = dir
                    .project
                    .getUserData(KNOWN)
                    ?.takeIf { it.isValid }
                val read = config?.let(::read)
                val packages = known?.packages.orEmpty() + own + read?.packages.orEmpty()
                val merged = DartPackages(
                    packages,
                    read?.sdk ?: known?.sdk,
                    read?.engine ?: known?.engine,
                )
                if (read?.sdk != null) dir.project.putUserData(KNOWN, merged)
                CachedValueProvider.Result.create(
                    merged,
                    VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
                    PsiModificationTracker.MODIFICATION_COUNT,
                )
            }
        }

        fun packageFile(
            context: PsiFile,
            path: LinkPath,
        ): VirtualFile? {
            val name = path
                .value
                .substringBefore('/')
            val inside = path
                .value
                .substringAfter('/', "")
            return of(context)
                .packages[name]
                ?.findFileByRelativePath(inside)
        }

        /** `dart:core` is `lib/core/core.dart` of the SDK; `dart:ui` comes with the Flutter engine. */
        fun sdkLibrary(
            context: PsiFile,
            name: String,
        ): VirtualFile? {
            val packages = of(context)
            val sdkLib = packages
                .sdk
                ?.findFileByRelativePath("lib")
            val roots = listOfNotNull(sdkLib, packages.engine)
            return roots.firstNotNullOfOrNull { it.findFileByRelativePath("$name/$name.dart") }
        }

        /** The name of the package that [pubspec] describes; none in a file that cannot be read. */
        private fun nameIn(pubspec: VirtualFile): String? {
            return when (val text = LiteFiles.loadText(pubspec)) {
                is Outcome.Err -> null
                is Outcome.Ok -> NAME_LINE.find(text.value)?.groupValues?.get(1)
            }
        }

        private fun read(config: VirtualFile): DartPackages {
            val json = when (val loaded = LiteFiles.loadJson(config)) {
                is Outcome.Err -> return NO_PACKAGES
                is Outcome.Ok -> loaded.value
            }
            val base = config.parent

            fun folder(uri: String?): VirtualFile? {
                return when {
                    uri == null -> null
                    uri.startsWith("file:") -> {
                        when (val address = LiteText.uri(uri)) {
                            is Outcome.Err -> null
                            // no path in `file:lib`
                            is Outcome.Ok -> {
                                address
                                    .value
                                    .path
                                    ?.let {
                                        config
                                            .fileSystem
                                            .findFileByPath(it)
                                            ?: LocalFileSystem.getInstance().findFileByPath(it)
                                    }
                            }
                        }
                    }
                    else -> base.findFileByRelativePath(uri)
                }
            }
            val packages = (json.get("packages") as? JsonArray)
                ?.mapNotNull { it as? JsonObject }
                .orEmpty()
                .mapNotNull { entry ->
                    val rootUri = textOf(entry, "rootUri")
                    val root = folder(rootUri) ?: return@mapNotNull null
                    val packageUri = textOf(entry, "packageUri")
                        ?.trimEnd('/')
                        ?: ""
                    val lib = root.findFileByRelativePath(packageUri) ?: return@mapNotNull null
                    textOf(entry, "name")
                        ?.let { it to lib }
                }
                .toMap()
            val flutterRoot = textOf(json, "flutterRoot")
            val flutter = folder(flutterRoot)
            val sdk = flutter?.findFileByRelativePath("bin/cache/dart-sdk")
                ?: packages["sky_engine"]?.parent?.parent?.parent?.findChild("dart-sdk")
                ?: sdkFromPath(config)
            val engine = flutter?.findFileByRelativePath("bin/cache/pkg/sky_engine/lib") ?: packages["sky_engine"]
            return DartPackages(packages, sdk, engine)
        }

        /** Without Flutter: the SDK of `DART_SDK`, else the one the `dart` of the `PATH` belongs to. */
        private fun sdkFromPath(config: VirtualFile): VirtualFile? {
            val home = System
                .getenv("DART_SDK")
                ?.let(::FilePath)
                ?: System.getenv("PATH")
                    .orEmpty()
                    .split(File.pathSeparator)
                    .map { File(it, "dart") }
                    .firstOrNull { it.isFile }
                    ?.let(::sdkOf)
                ?: return null
            return config
                .fileSystem
                .findFileByPath(home.value)
                ?.takeIf { it.findFileByRelativePath("lib/core/core.dart") != null }
        }

        /** The SDK whose `bin/dart` the links of [dart] lead to. */
        private fun sdkOf(dart: File): FilePath? {
            return when (val real = LiteFiles.canonical(dart)) {
                is Outcome.Err -> null
                is Outcome.Ok -> real.value.parentFile?.parentFile?.let { FilePath(it.path) }
            }
        }

        /** The text of [key] in [json]; null for another JSON value. */
        private fun textOf(
            json: JsonObject,
            key: String,
        ): String? {
            return (json.get(key) as? JsonPrimitive)?.asString
        }
    }

    val isValid: Boolean
        get() {
            return (packages.values + listOfNotNull(sdk, engine)).all { it.isValid }
        }
}

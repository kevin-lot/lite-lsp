package me.kevinlot.lite.typescript.resolve

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValue
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.typescript.TsFile
import me.kevinlot.lite.typescript.lexer.TsTokens as T
import me.kevinlot.lite.typescript.parser.TsElementTypes as E
import me.kevinlot.lite.typescript.psi.ModuleSpecifier
import me.kevinlot.lite.typescript.psi.TsElement
import me.kevinlot.lite.typescript.psi.TsModuleSpecifier
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import me.kevinlot.lite.typescript.psi.TsReferenceExpr
import me.kevinlot.lite.typescript.psi.TsSpecifier

/** Nearest `tsconfig.json`/`jsconfig.json`: `baseUrl` and `paths` (with one level of `extends`). */
data class TsConfig(
    val baseUrl: VirtualFile?,
    val pathsBase: VirtualFile,
    val paths: List<TsPath>,
)

/** An entry of `paths`: the files [targets] of the specifiers that match [pattern]. */
data class TsPath(
    val pattern: String,
    val targets: List<String>,
)

object TsConfigs {
    fun of(
        project: Project,
        file: VirtualFile,
    ): TsConfig? {
        val root = TsEnvironments
            .getInstance(project)
            .projectRoot(file)
        var dir = file.parent
        while (dir != null) {
            (dir.findChild("tsconfig.json") ?: dir.findChild("jsconfig.json"))?.let { return parse(it) }
            if (root == null || dir.path == root.value) return null
            dir = dir.parent
        }
        return null
    }

    private fun parse(config: VirtualFile): TsConfig? {
        val json = TsJsonFiles.read(config) ?: return null
        var options = TsJsonFiles.obj(json, "compilerOptions")
        var optionsDir = config.parent
        if (options?.has("paths") != true && options?.has("baseUrl") != true) {
            TsJsonFiles
                .string(json, "extends")
                ?.takeIf { it.startsWith(".") }
                ?.let { ext ->
                    val parent = config
                        .parent
                        .findFileByRelativePath(ext)
                        ?: config.parent.findFileByRelativePath("$ext.json")
                    parent
                        ?.let { TsJsonFiles.read(it) }
                        ?.let { TsJsonFiles.obj(it, "compilerOptions") }
                        ?.let {
                            options = it
                            optionsDir = parent.parent
                        }
                }
        }
        val o = options ?: return null
        val baseUrl = TsJsonFiles
            .string(o, "baseUrl")
            ?.let { optionsDir.findFileByRelativePath(it) }
        val paths = TsJsonFiles
            .obj(o, "paths")
            ?.entrySet()
            ?.map { (k, v) ->
                val targets = if (v.isJsonArray) {
                    v
                        .asJsonArray
                        .mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }
                } else {
                    emptyList()
                }
                TsPath(k, targets)
            }
            .orEmpty()
        if (baseUrl == null && paths.isEmpty()) return null
        return TsConfig(baseUrl, baseUrl ?: optionsDir, paths)
    }
}

/**
 * Module specifiers → files (Node/TypeScript resolution, bounded by the project root) and module exports (ES `export`,
 * re-exports, `export =`, CommonJS `module.exports`/`exports.x`).
 */
object TsModules {
    private val GUARD = RecursionGuard(32)
    private val TARGETS = Key.create<CachedValue<List<PsiElement>>>("lite.ts.module")
    private val IS_MODULE = Key.create<CachedValue<Boolean>>("lite.ts.isModule")
    private val EXPORTS = Key.create<CachedValue<ExportIndex>>("lite.ts.exports")
    private val COMPUTED_EXPORTS = setOf(
        E.EXPORT_DECLARATION,
        E.EXPORT_STAR,
        E.EXPORT_ASSIGNMENT,
        E.EXPRESSION_STATEMENT,
    )

    private val SOURCE_EXTENSIONS = listOf(
        ".ts",
        ".tsx",
        ".d.ts",
        ".mts",
        ".d.mts",
        ".cts",
        ".d.cts",
        ".js",
        ".jsx",
        ".mjs",
        ".cjs",
    )

    /** ESM TypeScript writes `./a.js` for `./a.ts`. */
    private val JS_TO_TS = mapOf(
        ".js" to listOf(".ts", ".tsx", ".d.ts"),
        ".mjs" to listOf(".mts", ".d.mts"),
        ".cjs" to listOf(".cts", ".d.cts"),
        ".jsx" to listOf(".tsx"),
    )

    private val CONDITIONS = listOf(
        "types",
        "typings",
        "import",
        "module",
        "node",
        "require",
        "default",
    )

    /** The statements of a module: a file, an ambient module or a namespace (their block). */
    fun body(module: PsiElement): PsiElement? {
        return if (module is PsiFile) module else (module as? TsElement)?.child(E.MODULE_BLOCK)
    }

    /** Declarations of [module] exported as [name] (`"default"` for the default export). */
    fun exports(
        module: PsiElement,
        name: String,
    ): List<PsiElement> {
        return GUARD.run(
            emptyList(),
        ) {
            val index = exportIndex(module)
            val out = mutableListOf<PsiElement>()
            for ((_, e) in (index.declared[name].orEmpty() + index.computed).sortedBy { it.index }) {
                when (e.node.elementType) {
                    E.EXPORT_ASSIGNMENT -> exportAssignment(e as TsElement, name, out)
                    E.EXPORT_DECLARATION -> exportSpecifiers(e as TsElement, name, module, out)
                    E.EXPORT_STAR -> exportStar(e as TsElement, name, out)
                    E.EXPRESSION_STATEMENT -> commonJs(e as TsElement, name, out)
                    else -> out += e
                }
            }
            // a plain script without CommonJS exports (e.g. a QML JavaScript resource): its top-level declarations
            if (out.isEmpty() && module is PsiFile && !isModule(module)) out += TsScopes
                .declarations(module)[name]
                .orEmpty()
            out
        }
    }

    /** A file with top-level `import`/`export` is a module; otherwise its declarations are global. */
    fun isModule(file: PsiFile): Boolean {
        return LiteCache.cached(
            file,
            IS_MODULE,
            TsLibraryOracle,
        ) {
            file
                .children
                .any { c ->
                    val t = c.node.elementType
                    t == E.IMPORT_DECLARATION
                        || t == E.IMPORT_EQUALS
                        || t == E.EXPORT_DECLARATION
                        || t == E.EXPORT_STAR
                        || t == E.EXPORT_ASSIGNMENT
                        || (c as? TsElement)?.hasModifier("export") == true
                }
        }
    }

    fun resolve(
        from: PsiFile,
        spec: ModuleSpecifier,
    ): List<PsiElement> {
        val vf = from.originalFile.virtualFile ?: return emptyList()
        val dir = vf.parent ?: return emptyList()
        val manager = PsiManager.getInstance(from.project)
        val file = when {
            spec.isRelative -> resolvePath(dir, spec.value)
            spec.value.startsWith("/") -> {
                vf
                    .fileSystem
                    .findFileByPath(spec.value)
                    ?.let { if (it.isDirectory) directory(it) else it }
                    ?: resolvePath(dir, spec.value)
            }
            else -> configured(from, vf, spec) ?: bare(from, dir, spec)
        }
        file?.let { f -> manager.findFile(f)?.let { return listOf(it) } }
        // `declare module "fs" { … }` (@types/node), `declare module "*.css"`
        return TsGlobals.ambientModules(from, spec)
    }

    /** Files (or `declare module "x"` blocks) a specifier designates. */
    fun targets(spec: TsModuleSpecifier): List<PsiElement> {
        return LiteCache.cached(
            spec,
            TARGETS,
            TsLibraryOracle,
        ) { resolve(spec.containingFile, spec.path) }
    }

    /**
     * `pkg`, `pkg/sub`, `@scope/pkg/sub`: `node_modules` from the file's folder up to its project root, then `@types`.
     */
    private fun bare(
        from: PsiFile,
        dir: VirtualFile,
        spec: ModuleSpecifier,
    ): VirtualFile? {
        val written = spec
            .value
            .removePrefix("node:")
        val parts = written.split('/')
        val name = NpmPackageName.parseOrNull(parts.take(if (written.startsWith("@")) 2 else 1).joinToString("/"))
            ?: return null
        val sub = written
            .removePrefix(name.value)
            .removePrefix("/")
        val file = from.originalFile.virtualFile ?: return null
        val root = TsEnvironments
            .getInstance(from.project)
            .projectRoot(file)
        val typesPackage = name
            .value
            .removePrefix("@")
            .replace("/", "__")
        val typesName = NpmPackageName("@types/$typesPackage")
        var d: VirtualFile? = dir
        while (d != null) {
            // typings first: the package's own, else its @types package, else its JavaScript
            val js = d
                .findFileByRelativePath("node_modules/$name")
                ?.takeIf { it.isDirectory }
                ?.let { packageFile(it, sub) }
            if (js != null && isDeclaration(js)) return js
            d
                .findFileByRelativePath("node_modules/$typesName")
                ?.takeIf { it.isDirectory }
                ?.let { pkg -> packageFile(pkg, sub)?.let { return it } }
            if (js != null) return js
            if (root == null || d.path == root.value) break
            d = d.parent
        }
        return null
    }

    /** `module.exports = …`, `module.exports.x = …`, `exports.x = …`. */
    private fun commonJs(
        st: TsElement,
        name: String,
        out: MutableList<PsiElement>,
    ) {
        val assign = st
            .firstChild
            ?.takeIf { it.node.elementType == E.ASSIGNMENT_EXPRESSION }
            ?: return
        val left = assign.firstChild as? TsReferenceExpr ?: return
        val right = assign
            .children
            .lastOrNull { it is TsElement && it != left }
            ?: return
        val path = left
            .text
            .replace(" ", "")
        when {
            path == "module.exports" && name == "default" -> out += valueTargets(right)
            path == "module.exports" -> {
                val rightTy = TsTypes.exprTy(right)
                out += TsTypes
                    .members(rightTy, name)
                    .map { TsTypes.declarationOf(it.element) }
            }
            path == "module.exports.$name" || path == "exports.$name" -> out += left
        }
    }

    private fun condition(e: JsonElement): String? {
        return when {
            e.isJsonPrimitive -> e.asString
            e.isJsonArray -> e.asJsonArray.firstNotNullOfOrNull { condition(it) }
            e.isJsonObject -> {
                e
                    .asJsonObject
                    .let { o ->
                        CONDITIONS.firstNotNullOfOrNull { c -> o.get(c)?.let { condition(it) } }
                            ?: o.entrySet().firstNotNullOfOrNull { condition(it.value) }
                    }
            }
            else -> null
        }
    }

    /** `compilerOptions.paths` / `baseUrl` of the nearest `tsconfig.json`/`jsconfig.json` (project root at most). */
    private fun configured(
        from: PsiFile,
        vf: VirtualFile,
        spec: ModuleSpecifier,
    ): VirtualFile? {
        val config = TsConfigs.of(from.project, vf) ?: return null
        for ((pattern, targets) in config.paths) {
            val exact = '*' !in pattern && spec.value == pattern
            val captured = if (exact) "" else starMatch(pattern, spec.value) ?: continue
            for (t in targets) {
                val target = t.replace("*", captured)
                resolvePath(config.pathsBase, target)?.let { return it }
            }
        }
        return config
            .baseUrl
            ?.let { resolvePath(it, spec.value) }
    }

    private fun directory(dir: VirtualFile): VirtualFile? {
        dir
            .findChild("package.json")
            ?.let { TsJsonFiles.read(it) }
            ?.let { json -> packageEntry(dir, json, "")?.let { return it } }
        for (ext in SOURCE_EXTENSIONS) dir.findChild("index$ext")?.let { return it }
        return null
    }

    /** `export default x` / `export = x`. */
    private fun exportAssignment(
        st: TsElement,
        name: String,
        out: MutableList<PsiElement>,
    ) {
        val expr = st
            .children
            .lastOrNull { it is TsElement }
            ?: return
        when {
            name == "default" -> out += valueTargets(expr)
            !st.hasToken(T.kw("default")) -> {
                val exprTy = TsTypes.exprTy(expr)
                out += TsTypes
                    .members(exprTy, name)
                    .map { it.element }
            }
        }
    }

    /** The declarations [st] exports, with the name they are exported as. */
    private fun exportedBy(
        st: TsElement,
        implicit: Boolean,
    ): List<Export> {
        if (!implicit && !st.hasModifier("export")) return emptyList()
        val default = st.hasModifier("default")
        return TsScopes
            .declaredBy(st)
            .mapNotNull { d ->
                val key = "default".takeIf { default } ?: (d as? TsNamedDecl)?.name?.takeIf { it != "default" }
                key?.let { Export(it, d) }
            }
    }

    private fun exportIndex(module: PsiElement): ExportIndex {
        return LiteCache.cached(
            module,
            EXPORTS,
            TsLibraryOracle,
        ) {
            val implicit = (module !is PsiFile && (module.containingFile as? TsFile)?.isDeclarationFile == true)
                || isAmbient(module)
            val statements = body(module)
                ?.children
                .orEmpty()
                .withIndex()
                .filter { it.value is TsElement }
            val (computed, declaring) = statements.partition { it.value.node.elementType in COMPUTED_EXPORTS }
            val declared = declaring.flatMap { (i, st) -> exportedBy(st as TsElement, implicit).map { IndexedValue(
                i,
                it,
            ) } }
            val byName = declared.groupBy(
                { it.value.name },
                { IndexedValue(it.index, it.value.declaration) },
            )
            ExportIndex(byName, computed)
        }
    }

    private fun exportSpecifiers(
        st: TsElement,
        name: String,
        module: PsiElement,
        out: MutableList<PsiElement>,
    ) {
        val from = st.child(E.MODULE_SPECIFIER) as? TsModuleSpecifier
        for (spec in st.children.filterIsInstance<TsSpecifier>()) {
            if (spec.name != name) continue
            val source = spec.sourceName ?: continue
            out += from?.let { f -> targets(f).flatMap { exports(it, source) } }
                ?: spec.ref?.let { TsResolver.resolve(it) }.orEmpty()
        }
    }

    private fun exportStar(
        st: TsElement,
        name: String,
        out: MutableList<PsiElement>,
    ) {
        val from = st.child(E.MODULE_SPECIFIER) as? TsModuleSpecifier ?: return
        val alias = (st as? TsNamedDecl)?.name
        when {
            alias != null -> if (alias == name) out += targets(from)
            name != "default" -> out += targets(from).flatMap { exports(it, name) }
        }
    }

    private fun exportTarget(
        exports: JsonElement,
        sub: String,
    ): String? {
        if (exports.isJsonPrimitive) return exports.asString.takeIf { sub == "." }
        if (!exports.isJsonObject) return null
        val obj = exports.asJsonObject
        if (obj.keySet().any { it.startsWith(".") }) {
            obj
                .get(sub)
                ?.let { return condition(it) }
            for ((key, value) in obj.entrySet()) {
                val captured = starMatch(key, sub) ?: continue
                return condition(value)?.replace("*", captured)
            }
            return null
        }
        if (sub != ".") return null
        return condition(obj)
    }

    private fun isAmbient(module: PsiElement): Boolean {
        if (module.node.elementType == E.AMBIENT_MODULE) return true
        return generateSequence(module) { it.parent }.any { (it as? TsElement)?.hasModifier("declare") == true }
    }

    private fun isDeclaration(f: VirtualFile): Boolean {
        return f.name.endsWith(".d.ts") || f.name.endsWith(".d.mts") || f.name.endsWith(".d.cts")
    }

    private fun isSource(f: VirtualFile): Boolean {
        return SOURCE_EXTENSIONS.any { f.name.endsWith(it) }
    }

    /** `exports` (conditions: types first), then `types`/`typings`, then `module`/`main`. */
    private fun packageEntry(
        pkg: VirtualFile,
        json: JsonObject,
        sub: String,
    ): VirtualFile? {
        val subpath = if (sub.isEmpty()) "." else "./$sub"
        json
            .get("exports")
            ?.let { exports -> exportTarget(exports, subpath)?.let { t -> resolvePath(pkg, t)?.let { return it } } }
        if (sub.isNotEmpty()) return resolvePath(pkg, sub)
        for (key in listOf("types", "typings", "module", "main")) {
            TsJsonFiles
                .string(json, key)
                ?.let { t ->
                    val relative = "./" + t.removePrefix("./")
                    resolvePath(pkg, relative)?.let { return it }
                }
        }
        return null
    }

    private fun packageFile(
        pkg: VirtualFile,
        sub: String,
    ): VirtualFile? {
        val json = pkg
            .findChild("package.json")
            ?.let { TsJsonFiles.read(it) }
        if (json != null)
            packageEntry(pkg, json, sub)?.let { return it }
        if (sub.isEmpty()) return directory(pkg)
        return resolvePath(pkg, sub)
    }

    private fun resolvePath(
        base: VirtualFile,
        rel: String,
    ): VirtualFile? {
        // `./a.js` is `./a.ts` when it exists (TypeScript sources and typings first)
        for ((js, tsList) in JS_TO_TS) {
            if (rel.endsWith(js)) {
                for (ts in tsList) {
                    val candidate = rel.removeSuffix(js) + ts
                    base
                        .findFileByRelativePath(candidate)
                        ?.let { return it }
                }
            }
        }
        val exact = base.findFileByRelativePath(rel)
        if (exact != null && !exact.isDirectory && isSource(exact)) return exact
        for (ext in SOURCE_EXTENSIONS) base
            .findFileByRelativePath(rel + ext)
            ?.takeIf { !it.isDirectory }
            ?.let { return it }
        return exact
            ?.takeIf { it.isDirectory }
            ?.let { directory(it) }
    }

    /** What the one `*` of [pattern] matches in [text]; null when [pattern] has no `*` or [text] does not match it. */
    private fun starMatch(
        pattern: String,
        text: String,
    ): String? {
        val star = pattern.indexOf('*')
        if (star < 0) return null
        val prefix = pattern.substring(0, star)
        val suffix = pattern.substring(star + 1)
        val isLongEnough = text.length >= prefix.length + suffix.length
        if (!isLongEnough || !text.startsWith(prefix) || !text.endsWith(suffix)) return null
        return text.substring(
            prefix.length,
            text.length - suffix.length,
        )
    }

    private fun valueTargets(expr: PsiElement): List<PsiElement> {
        return (expr as? TsReferenceExpr)
            ?.takeIf { it.qualifier == null }
            ?.let { TsResolver.resolve(it) }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(expr)
    }

    /** A [declaration], and the [name] that it is exported as. */
    private data class Export(
        val name: String,
        val declaration: PsiElement,
    )

    /**
     * The statements of a module with their position: exported declarations by name (`"default"` for the default one),
     * and the statements whose exports depend on the name asked ([computed]: re-exports, CommonJS).
     */
    private class ExportIndex(
        val declared: Map<String, List<IndexedValue<PsiElement>>>,
        val computed: List<IndexedValue<PsiElement>>,
    )
}

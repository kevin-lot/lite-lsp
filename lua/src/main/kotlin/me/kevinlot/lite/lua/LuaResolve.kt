package me.kevinlot.lite.lua

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.search.FileTypeIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.lua.upstream.LuaTypes as T

/*
 * Lua resolution:
 * - names: lexical scopes (locals declared before the use, parameters, loop variables, `local function` inside its
 *   own body), else globals (`x = …`, `function x()`, `_G.x = …`: this file, then the files it requires, then the
 *   project);
 * - fields: tables are followed through locals, `require`, `return M`, `setmetatable(t, { __index = M })`, function
 *   returns and `self` in `function T:m()`; a table's fields are its constructor's and every `T.f = …` /
 *   `function T.f()` / `self.f = …` of its file. The first definition is the target. A name whose value is unknown
 *   owns the fields assigned through it;
 * - annotations: `---@type` / `---@param` / `---@return` give a `---@class`, which owns its `---@field` lines, the
 *   fields of the definition it documents and those of its parent classes.
 */
object LuaResolve {
    private val TYPING = ThreadLocal.withInitial { HashSet<PsiElement>() }
    private val CHOICE_OPERATORS = TokenSet.create(T.OR, T.AND)

    // ------------------------------------------------------------ names

    fun resolveName(ref: LuaNameRef): List<PsiElement> {
        if (ref.isGoto) return listOfNotNull(label(ref))
        local(ref, ref.name)?.let { return listOf(it) }
        return listOfNotNull(global(ref.containingFile, ref.name))
    }

    /** The local [name] visible at [place]. */
    fun local(
        place: PsiElement,
        name: String,
    ): LuaNameDecl? {
        var child: PsiElement = place
        var p = place.parent
        while (p != null) {
            when {
                // the statements of a block, and those of the file
                p is PsiFile || p.isA(T.BLOCK) -> {
                    var s = child.prevSibling
                    while (s != null) {
                        declsOf(s).lastOrNull { it.name == name }?.let { return it }
                        s = s.prevSibling
                    }
                }
                p.isA(T.FUNC_BODY) -> (p as LuaFuncBody).params.lastOrNull { it.name == name }?.let { return it }
                p.isA(T.FOR_A_STAT) || p.isA(T.FOR_B_STAT) -> {
                    if (child is LuaBlock) p.children.filterIsInstance<LuaNameDecl>().lastOrNull { it.name == name }?.let { return it }
                }
                p.isA(T.LOCAL_FUNC_DEF) -> if (child is LuaFuncBody && (p as LuaNameDecl).name == name) return p
                p.isA(T.REPEAT_STAT) -> {
                    if (child !is LuaBlock) {
                        p.children.filterIsInstance<LuaBlock>().firstOrNull()?.let { b ->
                            b.children.reversed().forEach { s -> declsOf(s).lastOrNull { it.name == name }?.let { return it } }
                        }
                    }
                }
            }
            if (p is PsiFile) return null
            child = p
            p = p.parent
        }
        return null
    }

    private fun declsOf(stmt: PsiElement): List<LuaNameDecl> = when (stmt.node?.elementType) {
        T.LOCAL_DEF -> stmt.children.firstOrNull { it.isA(T.NAME_LIST) }?.children?.filterIsInstance<LuaNameDecl>().orEmpty()
        T.LOCAL_FUNC_DEF -> listOf(stmt as LuaNameDecl)
        else -> emptyList()
    }

    private fun label(ref: LuaNameRef): LuaNameDecl? {
        val function = functionOf(ref)
        return PsiTreeUtil
            .findChildrenOfType(function ?: ref.containingFile, LuaNameDecl::class.java)
            .firstOrNull { it.isLabel && it.name == ref.name && functionOf(it) == function }
    }

    fun functionOf(e: PsiElement): LuaFuncBody? = PsiTreeUtil.getParentOfType(e, LuaFuncBody::class.java)

    private val GLOBALS = Key.create<CachedValue<Map<String, List<PsiNameIdentifierOwner>>>>("lite.lua.globals")

    /** Global definitions of a file (`x = …`, `function x()`, `_G.x = …`), in source order. */
    fun globals(file: PsiFile): Map<String, List<PsiNameIdentifierOwner>> {
        return CachedValuesManager.getCachedValue(
            file,
            GLOBALS,
        ) {
            val defs = PsiTreeUtil
                .findChildrenOfAnyType(file, LuaNameRef::class.java, LuaFieldAccess::class.java)
                .filter(::isGlobalDefinition)
            CachedValueProvider.Result.create(defs.groupBy { it.name.orEmpty() }, file)
        }
    }

    private fun isGlobalDefinition(e: PsiElement): Boolean = when (e) {
        is LuaNameRef -> e.isGlobalDefinition
        is LuaFieldAccess -> e.isGlobalDefinition
        else -> false
    }

    /** The Lua files of the project, in path order. */
    private fun projectFiles(project: Project): List<PsiFile> {
        val manager = PsiManager.getInstance(project)
        return FileTypeIndex
            .getFiles(LuaFileType, GlobalSearchScope.projectScope(project))
            .sortedBy { it.path }
            .mapNotNull { manager.findFile(it) }
    }

    private val PROJECT_GLOBALS = Key.create<CachedValue<Map<String, PsiNameIdentifierOwner>>>("lite.lua.projectGlobals")

    /** First definition of every global of the project, its files taken in path order. */
    private fun projectGlobals(project: Project): Map<String, PsiNameIdentifierOwner> {
        return CachedValuesManager.getManager(project).getCachedValue(project, PROJECT_GLOBALS, {
            val first = projectFiles(project).flatMap { globals(it).entries }.distinctBy { it.key }.associate { it.key to it.value.first() }
            CachedValueProvider.Result.create(first, PsiModificationTracker.MODIFICATION_COUNT)
        }, false)
    }

    /** First definition of global [name]: this file, the files it requires (transitively), then the project. */
    fun global(
        from: PsiFile,
        name: String,
    ): PsiNameIdentifierOwner? {
        val seen = LinkedHashSet<PsiFile>()
        val queue = ArrayDeque(listOf(from.originalFile))
        while (queue.isNotEmpty() && seen.size < 200) {
            val f = queue.removeFirst()
            if (!seen.add(f)) continue
            globals(f)[name]?.firstOrNull()?.let { return it }
            queue += LuaRequire.requiredFiles(f)
        }
        return projectGlobals(from.project)[name]
    }

    // ------------------------------------------------------------ fields

    fun resolveField(e: LuaFieldAccess): List<PsiElement> {
        val name = e.fieldName ?: return emptyList()
        if (e.isGlobalAccess) return listOfNotNull(global(e.containingFile, name))
        val tables = typeOf(e.base)
        for (t in tables) fieldDefs(t, name).firstOrNull()?.let { return listOf(it) }
        return emptyList()
    }

    private val FIELD_SITES = Key.create<CachedValue<Map<String, List<LuaFieldAccess>>>>("lite.lua.fieldSites")

    /** `T.f = …` / `T["f"] = …` / `function T.f()` sites of a file by field name, in source order. */
    private fun fieldSites(file: PsiFile): Map<String, List<LuaFieldAccess>> {
        return CachedValuesManager.getCachedValue(
            file,
            FIELD_SITES,
        ) {
            val sites = PsiTreeUtil.findChildrenOfType(file, LuaFieldAccess::class.java).filter {
                it.isDefinitionSite && it.fieldName != null
            }
            CachedValueProvider.Result.create(sites.groupBy { it.fieldName.orEmpty() }, file)
        }
    }

    /** Definitions of field [name] of [t] (its constructor or `---@field` lines, then assignments in its file), in source order. */
    fun fieldDefs(
        t: PsiElement,
        name: String,
    ): List<PsiElement> {
        val own = when (t) {
            is LuaTable -> t.children.filterIsInstance<LuaTableField>()
            is LuaDocDeclaration -> docFields(t)
            else -> emptyList()
        }
            .filter { it.name == name }
        val file = t.containingFile ?: return own
        val assigned = fieldSites(file)[name].orEmpty().filter { t in typeOf(it.base) }
        return own + assigned
    }

    /** Tables an expression may be (constructors, classes, or definitions whose value is unknown but which own fields). */
    fun typeOf(e: PsiElement?): List<PsiElement> {
        e ?: return emptyList()
        val typing = TYPING.get()
        if (!typing.add(e)) return emptyList()
        try {
            return when (e) {
                is LuaTable -> listOf(e)
                is LuaNameRef -> nameType(e)
                is LuaFieldAccess -> {
                    val name = e.fieldName ?: return emptyList()
                    if (e.isGlobalAccess) return globalType(e.containingFile, name)
                    typeOf(e.base).flatMap { t -> fieldDefs(t, name).flatMap { valueTypes(it) } }.distinct()
                }
                is LuaCall -> callType(e)
                else -> {
                    when (e.node.elementType) {
                        T.PAREN_EXPR, T.EXPR_LIST -> typeOf(e.children.firstOrNull { it is LuaElement })
                        T.BINARY_EXPR -> {
                            val choice = e.children.any { it.isA(T.BINARY_OP) && it.node.findChildByType(CHOICE_OPERATORS) != null }
                            if (!choice) return emptyList()
                            e.children.filter { it is LuaElement && !it.isA(T.BINARY_OP) }.flatMap { typeOf(it) }.distinct()
                        }
                        else -> emptyList()
                    }
                }
            }
        } finally {
            typing.remove(e)
        }
    }

    private fun nameType(ref: LuaNameRef): List<PsiElement> {
        val local = local(ref, ref.name)
        if (local != null) return valueTypes(local).ifEmpty { listOf(local) }
        if (ref.name == "self") methodOwner(ref)?.let { return typeOf(it) }
        return globalType(ref.containingFile, ref.name)
    }

    /** A global table: its value, or the definition itself (`M = M or {}` resolves to the constructor). */
    private fun globalType(
        from: PsiFile,
        name: String,
    ): List<PsiElement> {
        val global = global(from, name) ?: return emptyList()
        return valueTypes(global).ifEmpty { listOf(global) }
    }

    /** `self` inside `function T:m()`: `T`. */
    private fun methodOwner(place: PsiElement): PsiElement? {
        var body = functionOf(place)
        while (body != null) {
            val target = body.parent?.children?.firstNotNullOfOrNull { it as? LuaIndexExpr }?.takeIf { it.isFunctionName }
            if (target?.isMethod == true) return target.base
            body = functionOf(body)
        }
        return null
    }

    /** Types of the value a definition holds: the annotated ones, then those of the expression assigned. */
    fun valueTypes(def: PsiElement): List<PsiElement> = (declaredTypes(def) + valueOf(def)?.let(::typeOf).orEmpty()).distinct()

    /** The expression assigned by a definition (local, global, field), or null. */
    fun valueOf(def: PsiElement): PsiElement? {
        if (def is LuaTableField) return def.value
        val parent = def.parent ?: return null
        val stmt = parent.parent ?: return null
        val names = when (parent.node.elementType) {
            T.NAME_LIST -> parent.children.filterIsInstance<LuaNameDecl>() // local a, b = …
            T.VAR_LIST -> parent.children.filter { it is LuaElement } // a, t.b = …
            else -> return null
        }
        val values = stmt.children.firstOrNull { it.isA(T.EXPR_LIST) }?.children?.filter { it is LuaElement }.orEmpty()
        return values.getOrNull(names.indexOf(def))
    }

    private fun callType(call: LuaCall): List<PsiElement> {
        val callee = call.callee
        if (callee is LuaNameRef && local(callee, callee.name) == null) {
            when (callee.name) {
                "require" -> {
                    val module = (call.args.firstOrNull() as? LuaLiteral)?.stringValue ?: return emptyList()
                    return LuaRequire.target(call.containingFile, module, true)?.let(::moduleType).orEmpty()
                }
                "setmetatable" -> {
                    val args = call.args
                    val meta = typeOf(args.getOrNull(1)).flatMap { mt -> fieldDefs(mt, "__index").flatMap { valueTypes(it) } }
                    return (typeOf(args.firstOrNull()) + meta).distinct()
                }
            }
        }
        val function = functionDefinition(callee) ?: return emptyList()
        return (declaredReturn(function) + returnsOf(function).flatMap { typeOf(it) }).distinct()
    }

    /** The table a module file returns (`return M`). */
    fun moduleType(file: PsiFile): List<PsiElement> {
        val ret = file.children.lastOrNull { it.isA(T.RETURN_STAT) } ?: return emptyList()
        return typeOf(ret.children.firstOrNull { it is LuaElement })
    }

    /** The body of the function a callee designates, followed through aliases (`local new = M.new`). */
    private fun functionDefinition(
        callee: PsiElement?,
        aliases: Int = 0,
    ): LuaFuncBody? {
        val defs: List<PsiElement> = when (callee) {
            is LuaNameRef -> resolveName(callee)
            is LuaFieldAccess -> resolveField(callee)
            else -> emptyList()
        }
        return defs.firstNotNullOfOrNull { d ->
            bodyOf(d) ?: valueOf(d)?.takeIf { aliases < MAX_ALIASES }?.let { functionDefinition(it, aliases + 1) }
        }
    }

    private const val MAX_ALIASES = 8

    fun bodyOf(def: PsiElement): LuaFuncBody? {
        // `local function f`, `function f()`: the definition holds its body; `function a.b()`: its statement does
        if (def.isA(T.LOCAL_FUNC_DEF) || def.isA(T.FUNC_DEF)) return PsiTreeUtil.getChildOfType(def, LuaFuncBody::class.java)
        if (def is LuaIndexExpr && def.isFunctionName) return PsiTreeUtil.getChildOfType(def.parent, LuaFuncBody::class.java)
        val function = valueOf(def)?.takeIf { it.isA(T.CLOSURE_EXPR) } ?: return null
        return PsiTreeUtil.getChildOfType(function, LuaFuncBody::class.java)
    }

    private fun returnsOf(body: LuaFuncBody): List<PsiElement> {
        return PsiTreeUtil
            .findChildrenOfType(body, LuaElement::class.java)
            .filter { it.isA(T.RETURN_STAT) && functionOf(it) == body }
            .mapNotNull { r -> r.children.firstOrNull { it is LuaElement } }
    }

    // ------------------------------------------------------------ annotations

    private val CLASSES = Key.create<CachedValue<Map<String, LuaDocDeclaration>>>("lite.lua.classes")

    /** First `---@class` of every name in a file. */
    private fun classes(file: PsiFile): Map<String, LuaDocDeclaration> {
        return CachedValuesManager.getCachedValue(
            file,
            CLASSES,
        ) {
            val declared = PsiTreeUtil.findChildrenOfType(file, LuaDocDeclaration::class.java).filter { it.tag == LuaTag.CLASS }
            CachedValueProvider.Result.create(declared.reversed().associateBy { it.name.orEmpty() }, file)
        }
    }

    private val PROJECT_CLASSES = Key.create<CachedValue<Map<String, LuaDocDeclaration>>>("lite.lua.projectClasses")

    private fun projectClasses(project: Project): Map<String, LuaDocDeclaration> {
        return CachedValuesManager.getManager(project).getCachedValue(project, PROJECT_CLASSES, {
            val first = projectFiles(project).flatMap { classes(it).entries }.distinctBy { it.key }.associate { it.key to it.value }
            CachedValueProvider.Result.create(first, PsiModificationTracker.MODIFICATION_COUNT)
        }, false)
    }

    /** The `---@class` [name]: of this file, else the first of the project. */
    fun classOf(
        from: PsiFile,
        name: String,
    ): LuaDocDeclaration? = classes(from.originalFile)[name] ?: projectClasses(from.project)[name]

    /** Comments and line ends: what may separate the lines of one annotation block, and the block from its statement. */
    private fun inDocBlock(leaf: PsiElement): Boolean = leaf is PsiComment || (leaf is PsiWhiteSpace && leaf.text.count { it == '\n' } < 2)

    /** The annotation lines right above a statement, nearest first (the parser binds the last of them to the statement). */
    private fun docAbove(stmt: PsiElement?): Sequence<LuaDocComment> {
        val code = stmt?.let { s ->
            generateSequence(PsiTreeUtil.firstChild(s)) { PsiTreeUtil.nextLeaf(it) }.firstOrNull { !inDocBlock(it) }
        }
        return generateSequence(
            code?.let {
                PsiTreeUtil.prevLeaf(it)
            },
        ) { PsiTreeUtil.prevLeaf(it) }
            .takeWhile(::inDocBlock)
            .filterIsInstance<LuaDocComment>()
    }

    private fun leavesBelow(doc: LuaDocComment): Sequence<PsiElement> {
        return generateSequence(PsiTreeUtil.nextLeaf(doc)) { PsiTreeUtil.nextLeaf(it) }
    }

    /** The `---@field` lines under a `---@class` line. */
    private fun docFields(cls: LuaDocDeclaration): List<LuaDocDeclaration> {
        return leavesBelow(cls).takeWhile(::inDocBlock).filterIsInstance<LuaDocDeclaration>().takeWhile { it.tag == LuaTag.FIELD }.toList()
    }

    /** The definition a `---@class` line documents: the first name of the statement right below its block. */
    private fun documented(cls: LuaDocDeclaration): PsiElement? {
        val stmt = leavesBelow(cls).firstOrNull { !inDocBlock(it) }?.takeIf { it !is PsiWhiteSpace }?.let(::statementOf) ?: return null
        return when (stmt.node.elementType) {
            T.LOCAL_DEF -> declsOf(stmt).firstOrNull()
            T.ASSIGN_STAT -> stmt.children.firstOrNull { it.isA(T.VAR_LIST) }?.children?.firstOrNull { it is LuaElement }
            else -> null
        }
    }

    private fun statementOf(e: PsiElement): PsiElement? {
        return generateSequence(e) { it.parent }.firstOrNull { it.parent is LuaBlock || it.parent is PsiFile }
    }

    /** The class [name], the value of the definition it documents, then its parent classes likewise. */
    private fun classTypes(
        name: String?,
        from: PsiFile,
        seen: MutableSet<String> = HashSet(),
    ): List<PsiElement> {
        val cls = name?.takeIf(seen::add)?.let { classOf(from, it) } ?: return emptyList()
        val value = documented(cls)?.let(::valueOf)?.let(::typeOf).orEmpty()
        return (listOf(cls) + value + classTypes(cls.typeName, cls.containingFile, seen)).distinct()
    }

    /** Annotated types of a definition: `---@type` / `---@class` above its statement, `---@param` above its function, a `---@field`'s own. */
    private fun declaredTypes(def: PsiElement): List<PsiElement> {
        if (def is LuaDocComment) return classTypes(def.typeName.takeIf { def.tag == LuaTag.FIELD }, def.containingFile)
        val parent = def.parent ?: return emptyList()
        val doc = when {
            def is LuaNameDecl && def.isParameter -> {
                docAbove(statementOf(parent)).firstOrNull {
                    it.tag == LuaTag.PARAM && it.annotatedName == def.name
                }
            }
            parent.isA(T.NAME_LIST) -> docAbove(parent.parent).firstOrNull { it.tag in VALUE_TAGS }
            parent.isA(T.VAR_LIST) -> docAbove(parent.parent).firstOrNull { it.tag in VALUE_TAGS }
            else -> null
        }
        ?:
        return emptyList()
        val name = when (doc.tag) {
            LuaTag.CLASS -> doc.annotatedName
            else -> doc.typeName
        }
        return classTypes(name, def.containingFile)
    }

    private val VALUE_TAGS = setOf(LuaTag.TYPE, LuaTag.CLASS)

    private fun declaredReturn(body: LuaFuncBody): List<PsiElement> {
        return classTypes(docAbove(statementOf(body)).lastOrNull { it.tag == LuaTag.RETURN }?.typeName, body.containingFile)
    }
}

/** `require("a.b")` → `a/b.lua` or `a/b/init.lua` under the project's Lua roots; `dofile`/`loadfile` → a path. */
object LuaRequire {
    private val CALLS = mapOf("require" to true, "dofile" to false, "loadfile" to false)
    private val ROOT_FOLDERS = listOf("lua", "src", "lib")

    fun referenceOf(literal: LuaLiteral): LuaRequireReference? {
        val call = literal.parent?.parent as? LuaCall ?: return null
        if (call.argList != literal.parent || call.args.firstOrNull() != literal) return null
        val callee = call.callee as? LuaNameRef ?: return null
        val dotted = CALLS[callee.name] ?: return null
        val value = literal.stringValue?.takeIf { it.isNotEmpty() } ?: return null
        return LuaRequireReference(literal, value, dotted)
    }

    /** Folders a module name is searched from: the content root (and its `lua/`, `src/`), then the file's folders. */
    private fun roots(from: PsiFile): List<VirtualFile> {
        val vf = from.originalFile.virtualFile ?: return emptyList()
        val root = ProjectFileIndex.getInstance(from.project).getContentRootForFile(vf)
        val out = LinkedHashSet<VirtualFile>()
        root?.let { r ->
            out += r
            ROOT_FOLDERS.mapNotNullTo(out) { r.findChild(it) }
        }
        var dir = vf.parent
        while (dir != null) {
            out += dir
            dir.findChild("lua")?.let { out += it }
            if (dir == root) break
            dir = dir.parent
        }
        return out.toList()
    }

    fun target(
        from: PsiFile,
        module: String,
        dotted: Boolean,
    ): PsiFile? {
        val manager = PsiManager.getInstance(from.project)
        val candidates = candidates(module, dotted)
        for (r in roots(from)) {
            for (c in candidates) {
                r.findFileByRelativePath(c)?.takeIf { !it.isDirectory }?.let { f -> manager.findFile(f)?.let { return it } }
            }
        }
        return null
    }

    private fun candidates(
        module: String,
        dotted: Boolean,
    ): List<String> {
        if (!dotted) return listOf(module)
        val path = module.replace('.', '/')
        return listOf("$path.lua", "$path/init.lua")
    }

    private val REQUIRED = Key.create<CachedValue<List<PsiFile>>>("lite.lua.required")

    fun requiredFiles(file: PsiFile): List<PsiFile> {
        return CachedValuesManager.getCachedValue(
            file,
            REQUIRED,
        ) {
            val files = PsiTreeUtil
                .findChildrenOfType(file, LuaLiteral::class.java)
                .mapNotNull { referenceOf(it) }
                .mapNotNull { it.targets().firstOrNull() as? PsiFile }
                .distinct()
            CachedValueProvider.Result.create(files, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }
}

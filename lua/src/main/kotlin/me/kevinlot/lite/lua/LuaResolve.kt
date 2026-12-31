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
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.core.withIncluded
import me.kevinlot.lite.lua.LuaElementTypes as E
import me.kevinlot.lite.lua.LuaTokens as T

/** `require("a.b")` → `a/b.lua` or `a/b/init.lua` under the project's Lua roots; `dofile`/`loadfile` → a path. */
object LuaRequire {
    private val ROOT_FOLDERS = listOf("lua", "src", "lib")

    private val REQUIRED = Key.create<CachedValue<List<PsiFile>>>("lite.lua.required")

    fun referenceOf(literal: LuaLiteral): LuaRequireReference? {
        val call = literal.parent?.parent as? LuaCall ?: return null
        if (call.argList != literal.parent || call.args.firstOrNull() != literal) return null
        val callee = call.callee as? LuaNameRef ?: return null
        val value = literal
            .stringValue
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        val required = when (callee.name) {
            "dofile",
            "loadfile" -> LuaRequired.File(LinkPath(value))
            "require" -> LuaRequired.Module(LuaModuleName(value))
            else -> return null
        }
        return LuaRequireReference(literal, required)
    }

    fun requiredFiles(file: PsiFile): List<PsiFile> {
        return CachedValuesManager.getCachedValue(
            file,
            REQUIRED,
        ) {
            val files = PsiTreeUtil
                .findChildrenOfType(file, LuaLiteral::class.java)
                .mapNotNull { referenceOf(it) }
                .mapNotNull { it.resolveTargets().firstOrNull() as? PsiFile }
                .distinct()
            CachedValueProvider.Result.create(
                files,
                PsiModificationTracker.MODIFICATION_COUNT,
            )
        }
    }

    fun target(
        from: PsiFile,
        required: LuaRequired,
    ): PsiFile? {
        val manager = PsiManager.getInstance(from.project)
        for (root in roots(from)) {
            for (path in required.files) {
                val file = root.findFileByRelativePath(path.value) ?: continue
                if (file.isDirectory) continue
                manager
                    .findFile(file)
                    ?.let { return it }
            }
        }
        return null
    }

    /** Folders a module name is searched from: the content root (and its `lua/`, `src/`), then the file's folders. */
    private fun roots(from: PsiFile): List<VirtualFile> {
        val vf = from.originalFile.virtualFile ?: return emptyList()
        val root = ProjectFileIndex
            .getInstance(from.project)
            .getContentRootForFile(vf)
        val out = LinkedHashSet<VirtualFile>()
        if (root != null) {
            out += root
            ROOT_FOLDERS.mapNotNullTo(out) { root.findChild(it) }
        }
        var dir = vf.parent
        while (dir != null) {
            out += dir
            dir
                .findChild("lua")
                ?.let { out += it }
            if (dir == root) break
            dir = dir.parent
        }
        return out.toList()
    }
}

/*
 * Lua resolution: lexical scopes, then globals of the file, the required files and the project. Fields follow tables
 * and `---@class`. The first definition is the target. doc/languages.md has the full rules.
 */
object LuaResolve {
    private const val MAX_ALIASES = 8

    private val TYPING = ThreadLocal.withInitial { HashSet<PsiElement>() }

    private val CHOICE_OPERATORS = TokenSet.create(T.kw("and"), T.kw("or"))

    private val GLOBALS = Key.create<CachedValue<Map<String, List<PsiNameIdentifierOwner>>>>("lite.lua.globals")

    private val PROJECT_GLOBALS = Key.create<CachedValue<Map<String, PsiNameIdentifierOwner>>>("lite.lua.projectGlobals")

    private val FIELD_SITES = Key.create<CachedValue<Map<String, List<LuaFieldAccess>>>>("lite.lua.fieldSites")

    private val CLASSES = Key.create<CachedValue<Map<String, LuaDocDeclaration>>>("lite.lua.classes")

    private val PROJECT_CLASSES = Key.create<CachedValue<Map<String, LuaDocDeclaration>>>("lite.lua.projectClasses")

    private val VALUE_TAGS = setOf(LuaTag.TYPE, LuaTag.CLASS)

    fun bodyOf(def: PsiElement): LuaFuncBody? {
        // `local function f`, `function f()`: the definition holds its body; `function a.b()`: its statement does
        if (def.isA(E.LOCAL_FUNCTION) || def.isA(E.FUNCTION)) return PsiTreeUtil.getChildOfType(
            def,
            LuaFuncBody::class.java,
        )
        if (def is LuaIndexExpr && def.isFunctionName) return PsiTreeUtil.getChildOfType(
            def.parent,
            LuaFuncBody::class.java,
        )
        val function = valueOf(def)?.takeIf { it.isA(E.CLOSURE_EXPRESSION) } ?: return null
        return PsiTreeUtil.getChildOfType(function, LuaFuncBody::class.java)
    }

    /** The `---@class` [name]: of this file, else the first of the project. */
    fun classOf(
        from: PsiFile,
        name: String,
    ): LuaDocDeclaration? {
        return classes(from.originalFile)[name] ?: projectClasses(from.project)[name]
    }

    /**
     * Definitions of field [name] of [t] (its constructor or `---@field` lines, then assignments in its file), in
     * source order.
     */
    fun fieldDefs(
        t: PsiElement,
        name: String,
    ): List<PsiElement> {
        val own = when (t) {
            is LuaTable -> t.children.filterIsInstance<LuaTableField>()
            is LuaDocDeclaration -> docFields(t)
            else -> emptyList()
        }.filter { it.name == name }
        val file = t.containingFile ?: return own
        val assigned = fieldSites(file)[name]
            .orEmpty()
            .filter { t in typeOf(it.base) }
        return own + assigned
    }

    fun functionOf(e: PsiElement): LuaFuncBody? {
        return PsiTreeUtil.getParentOfType(e, LuaFuncBody::class.java)
    }

    /** First definition of global [name]: this file, the files it requires (transitively), then the project. */
    fun global(
        from: PsiFile,
        name: String,
    ): PsiNameIdentifierOwner? {
        return from
            .originalFile
            .withIncluded(LuaRequire::requiredFiles)
            .take(200)
            .firstNotNullOfOrNull { globals(it)[name]?.firstOrNull() }
            ?: projectGlobals(from.project)[name]
    }

    /** Global definitions of a file (`x = …`, `function x()`, `_G.x = …`), in source order. */
    fun globals(file: PsiFile): Map<String, List<PsiNameIdentifierOwner>> {
        return CachedValuesManager.getCachedValue(
            file,
            GLOBALS,
        ) {
            val defs = PsiTreeUtil
                .findChildrenOfAnyType(
                    file,
                    LuaNameRef::class.java,
                    LuaFieldAccess::class.java,
                )
                .filter(::isGlobalDefinition)
            val byName = defs.groupBy { it.name.orEmpty() }
            CachedValueProvider.Result.create(byName, file)
        }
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
                p is PsiFile || p.isA(E.BLOCK) -> {
                    val before = generateSequence(child.prevSibling) { it.prevSibling }
                    lastDecl(before, name)?.let { return it }
                }
                p is LuaFuncBody ->
                    p.params
                        .lastOrNull { it.name == name }
                        ?.let { return it }
                p.isA(E.FOR_STATEMENT) -> {
                    if (child is LuaBlock)
                        p.children
                            .filterIsInstance<LuaNameDecl>()
                            .lastOrNull { it.name == name }
                            ?.let { return it }
                }
                p is LuaNameDecl && p.isLocalFunction -> if (child is LuaFuncBody && p.name == name) return p
                p.isA(E.REPEAT_STATEMENT) && child !is LuaBlock -> {
                    val body = PsiTreeUtil.getChildOfType(p, LuaBlock::class.java)
                    val statements = body
                        ?.children
                        ?.reversed()
                        .orEmpty()
                        .asSequence()
                    lastDecl(statements, name)?.let { return it }
                }
            }
            if (p is PsiFile) return null
            child = p
            p = p.parent
        }
        return null
    }

    /** The table a module file returns (`return M`). */
    fun moduleType(file: PsiFile): List<PsiElement> {
        val ret = file
            .children
            .lastOrNull { it.isA(E.RETURN_STATEMENT) }
            ?: return emptyList()
        val value = ret
            .children
            .firstOrNull { it is LuaElement }
        return typeOf(value)
    }

    fun resolveField(e: LuaFieldAccess): List<PsiElement> {
        val name = e.fieldName ?: return emptyList()
        if (e.isGlobalAccess) {
            val definition = global(e.containingFile, name)
            return listOfNotNull(definition)
        }
        val tables = typeOf(e.base)
        val first = tables.firstNotNullOfOrNull { fieldDefs(it, name).firstOrNull() }
        return listOfNotNull(first)
    }

    fun resolveName(ref: LuaNameRef): List<PsiElement> {
        if (ref.isGoto) {
            val label = label(ref)
            return listOfNotNull(label)
        }
        local(ref, ref.name)?.let { return listOf(it) }
        val definition = global(ref.containingFile, ref.name)
        return listOfNotNull(definition)
    }

    /**
     * Tables an expression may be (constructors, classes, or definitions whose value is unknown but which own fields).
     */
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
                    val tables = typeOf(e.base)
                    fieldTypes(tables, name).distinct()
                }
                is LuaCall -> callType(e)
                else -> {
                    when (e.node.elementType) {
                        E.BINARY_EXPRESSION -> {
                            if (e.node.findChildByType(CHOICE_OPERATORS) == null) return emptyList()
                            e
                                .children
                                .filter { it is LuaElement }
                                .flatMap { typeOf(it) }
                                .distinct()
                        }
                        E.PARENTHESIZED_EXPRESSION,
                        E.EXPRESSION_LIST -> {
                            val inner = e
                                .children
                                .firstOrNull { it is LuaElement }
                            typeOf(inner)
                        }
                        else -> emptyList()
                    }
                }
            }
        } finally {
            typing.remove(e)
        }
    }

    /** The expression assigned by a definition (local, global, field), or null. */
    fun valueOf(def: PsiElement): PsiElement? {
        if (def is LuaTableField) return def.value
        val parent = def.parent ?: return null
        val stmt = parent.parent ?: return null
        val names = when (parent.node.elementType) {
            E.NAME_LIST -> parent.children.filterIsInstance<LuaNameDecl>() // local a, b = …
            E.TARGET_LIST -> parent.children.filter { it is LuaElement } // a, t.b = …
            else -> return null
        }
        val values = stmt
            .children
            .firstOrNull { it.isA(E.EXPRESSION_LIST) }
            ?.children
            ?.filter { it is LuaElement }
            .orEmpty()
        val index = names.indexOf(def)
        return values.getOrNull(index)
    }

    /** Types of the value a definition holds: the annotated ones, then those of the expression assigned. */
    fun valueTypes(def: PsiElement): List<PsiElement> {
        return (declaredTypes(def) + valueOf(def)?.let(::typeOf).orEmpty()).distinct()
    }

    private fun callType(call: LuaCall): List<PsiElement> {
        val callee = call.callee
        if (callee is LuaNameRef && local(callee, callee.name) == null) {
            when (callee.name) {
                "require" -> {
                    val module = (call.args.firstOrNull() as? LuaLiteral)?.stringValue ?: return emptyList()
                    val required = LuaRequired.Module(LuaModuleName(module))
                    return LuaRequire
                        .target(call.containingFile, required)
                        ?.let(::moduleType)
                        .orEmpty()
                }
                "setmetatable" -> {
                    val args = call.args
                    val table = args.firstOrNull()
                    val metatable = args.getOrNull(1)
                    val metatables = typeOf(metatable)
                    val meta = fieldTypes(metatables, "__index")
                    return (typeOf(table) + meta).distinct()
                }
            }
        }
        val function = functionDefinition(callee) ?: return emptyList()
        return (declaredReturn(function) + returnsOf(function).flatMap { typeOf(it) }).distinct()
    }

    /** First `---@class` of every name in a file. */
    private fun classes(file: PsiFile): Map<String, LuaDocDeclaration> {
        return CachedValuesManager.getCachedValue(
            file,
            CLASSES,
        ) {
            val declared = PsiTreeUtil
                .findChildrenOfType(file, LuaDocDeclaration::class.java)
                .filter { it.tag == LuaTag.CLASS }
            val firstByName = declared
                .reversed()
                .associateBy { it.name.orEmpty() }
            CachedValueProvider.Result.create(firstByName, file)
        }
    }

    /** The class [name], the value of the definition it documents, then its parent classes likewise. */
    private fun classTypes(
        name: String?,
        from: PsiFile,
        seen: MutableSet<String> = HashSet(),
    ): List<PsiElement> {
        val cls = name
            ?.takeIf(seen::add)
            ?.let { classOf(from, it) }
            ?: return emptyList()
        val value = documented(cls)
            ?.let(::valueOf)
            ?.let(::typeOf)
            .orEmpty()
        return (listOf(cls) + value + classTypes(cls.typeName, cls.containingFile, seen)).distinct()
    }

    private fun declaredReturn(body: LuaFuncBody): List<PsiElement> {
        val statement = statementOf(body)
        val returnType = docAbove(statement)
            .lastOrNull { it.tag == LuaTag.RETURN }
            ?.typeName
        return classTypes(returnType, body.containingFile)
    }

    /**
     * Annotated types of a definition: `---@type` / `---@class` above its statement, `---@param` above its function, a
     * `---@field`'s own.
     */
    private fun declaredTypes(def: PsiElement): List<PsiElement> {
        if (def is LuaDocComment) {
            val fieldType = def
                .typeName
                .takeIf { def.tag == LuaTag.FIELD }
            return classTypes(fieldType, def.containingFile)
        }
        val parent = def.parent ?: return emptyList()
        val doc = when {
            def is LuaNameDecl && def.isParameter -> {
                val statement = statementOf(parent)
                docAbove(statement).firstOrNull { it.tag == LuaTag.PARAM && it.annotatedName == def.name }
            }
            parent.isA(E.NAME_LIST) || parent.isA(E.TARGET_LIST) -> docAbove(parent.parent)
                .firstOrNull { it.tag in VALUE_TAGS }
            else -> null
        } ?: return emptyList()
        val name = if (doc.tag == LuaTag.CLASS) doc.annotatedName else doc.typeName
        return classTypes(name, def.containingFile)
    }

    private fun declsOf(stmt: PsiElement): List<LuaNameDecl> {
        return when (stmt.node?.elementType) {
            E.LOCAL_FUNCTION -> listOf(stmt as LuaNameDecl)
            E.LOCAL_STATEMENT -> stmt
                .children
                .firstOrNull { it.isA(E.NAME_LIST) }
                ?.children
                ?.filterIsInstance<LuaNameDecl>()
                .orEmpty()
            else -> emptyList()
        }
    }

    /** The annotation lines right above a statement, nearest first. */
    private fun docAbove(stmt: PsiElement?): Sequence<LuaDocComment> {
        stmt ?: return emptySequence()
        val first = PsiTreeUtil.firstChild(stmt)
        val code = generateSequence(first) { PsiTreeUtil.nextLeaf(it) }
            .firstOrNull { !inDocBlock(it) }
            ?: return emptySequence()
        val above = PsiTreeUtil.prevLeaf(code)
        return generateSequence(above) { PsiTreeUtil.prevLeaf(it) }
            .takeWhile(::inDocBlock)
            .filterIsInstance<LuaDocComment>()
    }

    /** The `---@field` lines under a `---@class` line. */
    private fun docFields(cls: LuaDocDeclaration): List<LuaDocDeclaration> {
        return leavesBelow(cls)
            .takeWhile(::inDocBlock)
            .filterIsInstance<LuaDocDeclaration>()
            .takeWhile { it.tag == LuaTag.FIELD }
            .toList()
    }

    /** The definition a `---@class` line documents: the first name of the statement right below its block. */
    private fun documented(cls: LuaDocDeclaration): PsiElement? {
        val stmt = leavesBelow(cls)
            .firstOrNull { !inDocBlock(it) }
            ?.takeIf { it !is PsiWhiteSpace }
            ?.let(::statementOf)
            ?: return null
        return when (stmt.node.elementType) {
            E.ASSIGNMENT -> stmt
                .children
                .firstOrNull { it.isA(E.TARGET_LIST) }
                ?.children
                ?.firstOrNull { it is LuaElement }
            E.LOCAL_STATEMENT -> declsOf(stmt).firstOrNull()
            else -> null
        }
    }

    /** `T.f = …` / `T["f"] = …` / `function T.f()` sites of a file by field name, in source order. */
    private fun fieldSites(file: PsiFile): Map<String, List<LuaFieldAccess>> {
        return CachedValuesManager.getCachedValue(
            file,
            FIELD_SITES,
        ) {
            val sites = PsiTreeUtil
                .findChildrenOfType(file, LuaFieldAccess::class.java)
                .filter { it.isDefinitionSite && it.fieldName != null }
            val byName = sites.groupBy { it.fieldName.orEmpty() }
            CachedValueProvider.Result.create(byName, file)
        }
    }

    /** Types of the values that field [name] of [tables] holds. */
    private fun fieldTypes(
        tables: List<PsiElement>,
        name: String,
    ): List<PsiElement> {
        return tables.flatMap { t -> fieldDefs(t, name).flatMap { valueTypes(it) } }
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

    /** A global table: its value, or the definition itself (`M = M or {}` resolves to the constructor). */
    private fun globalType(
        from: PsiFile,
        name: String,
    ): List<PsiElement> {
        val global = global(from, name) ?: return emptyList()
        return valueTypes(global).ifEmpty { listOf(global) }
    }

    /**
     * Comments and line ends: what may separate the lines of one annotation block, and the block from its statement.
     */
    private fun inDocBlock(leaf: PsiElement): Boolean {
        return leaf is PsiComment || (leaf is PsiWhiteSpace && leaf.text.count { it == '\n' } < 2)
    }

    private fun isGlobalDefinition(e: PsiElement): Boolean {
        return when (e) {
            is LuaNameRef -> e.isGlobalDefinition
            is LuaFieldAccess -> e.isGlobalDefinition
            else -> false
        }
    }

    private fun label(ref: LuaNameRef): LuaNameDecl? {
        val function = functionOf(ref)
        return PsiTreeUtil
            .findChildrenOfType(
                function ?: ref.containingFile,
                LuaNameDecl::class.java,
            )
            .firstOrNull { it.isLabel && it.name == ref.name && functionOf(it) == function }
    }

    /** The local [name] that [statements] declare, the nearest statement first. */
    private fun lastDecl(
        statements: Sequence<PsiElement>,
        name: String,
    ): LuaNameDecl? {
        return statements.firstNotNullOfOrNull { s -> declsOf(s).lastOrNull { it.name == name } }
    }

    private fun leavesBelow(doc: LuaDocComment): Sequence<PsiElement> {
        val next = PsiTreeUtil.nextLeaf(doc)
        return generateSequence(next) { PsiTreeUtil.nextLeaf(it) }
    }

    /** `self` inside `function T:m()`: `T`. */
    private fun methodOwner(place: PsiElement): PsiElement? {
        var body = functionOf(place)
        while (body != null) {
            val target = body
                .parent
                ?.children
                ?.firstNotNullOfOrNull { it as? LuaIndexExpr }
                ?.takeIf { it.isFunctionName }
            if (target?.isMethod == true) return target.base
            body = functionOf(body)
        }
        return null
    }

    private fun nameType(ref: LuaNameRef): List<PsiElement> {
        val local = local(ref, ref.name)
        if (local != null) return valueTypes(local).ifEmpty { listOf(local) }
        if (ref.name == "self")
            methodOwner(ref)?.let { return typeOf(it) }
        return globalType(ref.containingFile, ref.name)
    }

    private fun projectClasses(project: Project): Map<String, LuaDocDeclaration> {
        return CachedValuesManager
            .getManager(project)
            .getCachedValue(
                project,
                PROJECT_CLASSES,
                {
                    val first = projectFiles(project)
                        .flatMap { classes(it).entries }
                        .distinctBy { it.key }
                        .associate { it.key to it.value }
                    CachedValueProvider.Result.create(
                        first,
                        PsiModificationTracker.MODIFICATION_COUNT,
                    )
                },
                false,
            )
    }

    /** The Lua files of the project, in path order. */
    private fun projectFiles(project: Project): List<PsiFile> {
        val manager = PsiManager.getInstance(project)
        val scope = GlobalSearchScope.projectScope(project)
        return FileTypeIndex
            .getFiles(LuaFileType, scope)
            .sortedBy { it.path }
            .mapNotNull { manager.findFile(it) }
    }

    /** First definition of every global of the project, its files taken in path order. */
    private fun projectGlobals(project: Project): Map<String, PsiNameIdentifierOwner> {
        return CachedValuesManager
            .getManager(project)
            .getCachedValue(
                project,
                PROJECT_GLOBALS,
                {
                    val first = projectFiles(project)
                        .flatMap { globals(it).entries }
                        .distinctBy { it.key }
                        .associate { it.key to it.value.first() }
                    CachedValueProvider.Result.create(
                        first,
                        PsiModificationTracker.MODIFICATION_COUNT,
                    )
                },
                false,
            )
    }

    private fun returnsOf(body: LuaFuncBody): List<PsiElement> {
        return PsiTreeUtil
            .findChildrenOfType(body, LuaElement::class.java)
            .filter { it.isA(E.RETURN_STATEMENT) && functionOf(it) == body }
            .mapNotNull { r -> r.children.firstOrNull { it is LuaElement } }
    }

    private fun statementOf(e: PsiElement): PsiElement? {
        return generateSequence(e) { it.parent }.firstOrNull { it.parent is LuaBlock || it.parent is PsiFile }
    }
}

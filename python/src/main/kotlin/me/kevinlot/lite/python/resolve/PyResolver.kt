package me.kevinlot.lite.python.resolve

import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.LibraryOracle
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.LiteChain
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.python.PyFile
import me.kevinlot.lite.python.lexer.PyTokens as T
import me.kevinlot.lite.python.parser.PyElementTypes as E
import me.kevinlot.lite.python.psi.PyClass
import me.kevinlot.lite.python.psi.PyElement
import me.kevinlot.lite.python.psi.PyFunction
import me.kevinlot.lite.python.psi.PyImportElement
import me.kevinlot.lite.python.psi.PyNamedDecl
import me.kevinlot.lite.python.psi.PyReferenceExpr
import me.kevinlot.lite.python.psi.PyTarget

/** Types: instances of classes and collections of them (from annotations, constructors, `self`). */
sealed class PyTy {
    data class Coll(
        val elem: PyTy,
    ) : PyTy()

    data class Inst(
        val cls: PyClass,
    ) : PyTy()

    data object Unknown : PyTy()
}

class PyNameReference(
    element: PyReferenceExpr,
) : LiteReference<PyReferenceExpr>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return PyResolver.resolve(element)
    }

    /** A module has the name of its file. */
    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String {
        return newName.substringBefore('.')
    }
}

/** Interpreter libraries are read-only for the session; the environment tracker invalidates them. */
object PyLibraryOracle : LibraryOracle {
    override fun tracker(e: PsiElement): ModificationTracker {
        return PyEnvironments
            .getInstance(e.project)
            .modificationTracker
    }
}

object PyResolver {
    private val CHAIN = LiteChain(::receiver)
    private val GUARD = RecursionGuard(48)
    private val SPACES = Regex("\\s")
    private val RESOLVE = Key.create<CachedValue<List<PsiElement>>>("lite.py.resolve")
    private val TYPE = Key.create<CachedValue<PyTy>>("lite.py.type")
    private val IMPORT_ROOTS = Key.create<CachedValue<List<VirtualFile>>>("lite.py.importRoots")
    private val SELF_ATTRIBUTES = Key.create<CachedValue<Map<String, PyTarget>>>("lite.py.selfAttributes")
    private val IMPORT_STATEMENTS = TokenSet.create(
        E.IMPORT_STATEMENT,
        E.FROM_IMPORT_STATEMENT,
    )
    private val TYPING_ONE = setOf(
        "Optional",
        "Final",
        "ClassVar",
        "Annotated",
        "Type",
        "type",
    )
    private val TYPING_COLL = setOf(
        "list",
        "List",
        "set",
        "Set",
        "frozenset",
        "Sequence",
        "Iterable",
        "Iterator",
        "Collection",
        "tuple",
        "Tuple",
        "MutableSequence",
        "Generator",
        "deque",
    )

    /** `Foo`, `"Foo"`, `Optional[Foo]`, `Foo | None`, `list[Foo]`, `Self`. */
    fun annotationType(
        a: PsiElement?,
        ctx: PsiElement,
    ): PyTy {
        a ?: return PyTy.Unknown
        return when (a.node.elementType) {
            E.BINARY_EXPRESSION -> {
                a
                    .children
                    .filter { it is PyElement && it.text != "None" }
                    .map { annotationType(it, ctx) }
                    .firstOrNull { it != PyTy.Unknown }
                    ?: PyTy.Unknown
            }
            E.REFERENCE_EXPRESSION -> {
                when (val r = resolve(a as PyReferenceExpr).firstOrNull()) {
                    is PyClass -> PyTy.Inst(r)
                    else -> selfType(a, ctx)
                }
            }
            E.STRING_LITERAL_EXPRESSION -> {
                val name = a
                    .text
                    .trim('"', '\'')
                lexical(name, a)
                    .firstNotNullOfOrNull { it as? PyClass }
                    ?.let { PyTy.Inst(it) }
                    ?: PyTy.Unknown
            }
            E.SUBSCRIPTION_EXPRESSION -> {
                val head = (a.firstChild as? PyReferenceExpr)?.referencedName
                val arg = a
                    .children
                    .drop(1)
                    .firstOrNull { it is PyElement }
                    ?.let { firstTypeArgument(it) }
                when (head) {
                    in TYPING_ONE,
                    "Union" -> annotationType(arg, ctx)
                    in TYPING_COLL -> {
                        val elem = annotationType(arg, ctx)
                        PyTy.Coll(elem)
                    }
                    else -> annotationType(a.firstChild, ctx)
                }
            }
            else -> PyTy.Unknown
        }
    }

    /** Class body bindings, `self.name = …` in methods, then base classes (MRO approximated depth-first). */
    fun classMembers(
        cls: PyClass,
        name: String,
        seen: MutableSet<PyClass>,
    ): List<PsiElement> {
        if (!seen.add(cls)) return emptyList()
        val own = PyScopes
            .named(cls, name)
            .flatMap { follow(it) }
        if (own.isNotEmpty()) return own
        selfAttributes(cls)[name]?.let { return listOf(it) }
        return cls
            .superClassExpressions
            .flatMap { base ->
                val ref = (base as? PyReferenceExpr)
                    ?: base.children.firstOrNull { it is PyReferenceExpr } as? PyReferenceExpr
                ref
                    ?.let { resolve(it) }
                    .orEmpty()
                    .filterIsInstance<PyClass>()
                    .flatMap { classMembers(it, name, seen) }
            }
    }

    /** `a.b.c` -> `a/b/c.py`, `a/b/c/__init__.py` or the namespace package directory, in the import roots. */
    fun findModule(
        place: PsiElement,
        dotted: String,
        base: VirtualFile? = null,
    ): PsiElement? {
        val rel = dotted.replace('.', '/')
        val candidates = base?.let { listOf(it) } ?: importRoots(place.containingFile.originalFile)
        val pm = PsiManager.getInstance(place.project)
        for (root in candidates) {
            val file = root.findFileByRelativePath("$rel.py") ?: root.findFileByRelativePath("$rel/__init__.py")
            if (file != null) return pm.findFile(file)
            root
                .findFileByRelativePath(rel)
                ?.takeIf { it.isDirectory }
                ?.let { return pm.findDirectory(it) }
        }
        return null
    }

    fun inferType(e: PsiElement?): PyTy {
        e ?: return PyTy.Unknown
        return CHAIN.read(e, ::cached)
    }

    fun lexical(
        name: String,
        place: PsiElement,
    ): List<PsiElement> {
        var cur: PsiElement? = place.parent
        var from = place
        var insideFunction = false // class bodies are not visible from their methods
        while (cur != null) {
            val scope: PsiElement? = when {
                // a decorator runs before the name that it decorates, out of it
                from.isA(E.DECORATOR_LIST) -> null
                cur is PyFunction -> cur
                cur is PyClass -> cur.takeIf { !insideFunction }
                cur is PsiFile -> cur
                cur.node?.elementType == E.LAMBDA_EXPRESSION -> cur
                cur.node?.elementType in E.COMPREHENSIONS -> cur
                else -> null
            }
            if (scope != null) {
                val found = bindingsNamed(scope, name, place)
                if (found.isNotEmpty()) return found
                if (scope is PsiFile) return starImports(scope, name, place)
            }
            // the decorators, the default values and the annotations of a method read the names of its class
            if (cur is PyFunction && from.isA(E.STATEMENT_LIST)) insideFunction = true
            from = cur
            cur = cur.parent
        }
        return emptyList()
    }

    /** `qualifier.name`: module attribute, class attribute, or instance attribute via the inferred type. */
    fun members(
        qualifier: PsiElement,
        name: String,
    ): List<PsiElement> {
        val targets = (qualifier as? PyReferenceExpr)
            ?.let { resolve(it) }
            .orEmpty()
        targets
            .filter { it is PyFile || it is PsiDirectory }
            .flatMap { moduleMember(it, name, qualifier) }
            .takeIf { it.isNotEmpty() }
            ?.let { return it }
        targets
            .filterIsInstance<PyClass>()
            .flatMap { classMembers(it, name, HashSet()) }
            .takeIf { it.isNotEmpty() }
            ?.let { return it }
        return when (val t = inferType(qualifier)) {
            is PyTy.Inst -> classMembers(t.cls, name, HashSet())
            else -> emptyList()
        }
    }

    fun resolve(ref: PyReferenceExpr): List<PsiElement> {
        return GUARD.run(
            emptyList(),
        ) { LiteCache.cachedNonRecursive(
            ref,
            RESOLVE,
            PyLibraryOracle,
            emptyList(),
        ) { doResolve(ref).distinct() } }
    }

    /** `x = Foo()`, `for x in xs`, `with open() as f` (value side of the binding). */
    private fun assignedType(t: PyTarget): PyTy {
        val p = t.parent ?: return PyTy.Unknown
        return when (p.node.elementType) {
            E.ASSIGNMENT_STATEMENT -> {
                val value = p
                    .children
                    .lastOrNull { it is PyElement && it !is PyTarget }
                inferType(value)
            }
            E.FOR_PART -> {
                // `for target in iterable:` — the expression right after `in`
                var n = p
                    .node
                    .findChildByType(T.kw("in"))
                    ?.treeNext
                while (n != null && n.psi !is PyElement) n = n.treeNext
                (inferType(n?.psi) as? PyTy.Coll)?.elem ?: PyTy.Unknown
            }
            E.WITH_ITEM -> {
                val value = p
                    .children
                    .firstOrNull { it is PyElement && it !is PyTarget }
                inferType(value)
            }
            else -> PyTy.Unknown
        }
    }

    private fun bindingsNamed(
        scope: PsiElement,
        name: String,
        place: PsiElement,
    ): List<PsiElement> {
        val named = named(scope, name)
        if (named.isEmpty()) return emptyList()
        // nearest binding before the use, else the first one (assigned later in the same scope). The place of its name
        // counts: a decorator is in the function that it decorates, before the name.
        val before = named.filter { it.textOffset <= place.textRange.startOffset }
        val nearest = before.lastOrNull() ?: named.first()
        return listOf(nearest)
    }

    private fun cached(e: PsiElement): PyTy {
        return GUARD.run(
            PyTy.Unknown,
        ) { LiteCache.cachedNonRecursive(
            e,
            TYPE,
            PyLibraryOracle,
            PyTy.Unknown,
        ) { infer(e) } }
    }

    private fun dirOf(
        path: FilePath,
        hint: VirtualFile?,
    ): VirtualFile? {
        return hint
            ?.fileSystem
            ?.findFileByPath(path.value)
            ?: LocalFileSystem.getInstance().findFileByPath(path.value)
    }

    private fun doResolve(ref: PyReferenceExpr): List<PsiElement> {
        val name = ref.referencedName ?: return emptyList()
        importPath(ref)?.let { return it }
        val q = ref.qualifier ?: return lexical(name, ref).flatMap { follow(it) }
        return members(q, name)
    }

    private fun exposed(
        module: PsiElement,
        name: String,
        place: PsiElement,
        visiting: MutableSet<Lookup>,
    ): List<PsiElement> {
        val file = module as? PyFile ?: (module as? PsiDirectory)?.findFile("__init__.py") as? PyFile
        val bound = file
            ?.let { f -> PyScopes.named(f, name).flatMap { follow(it, visiting) } }
            .orEmpty()
        if (bound.isNotEmpty()) return bound
        val dir = module as? PsiDirectory
            ?: (module as? PyFile)?.takeIf { it.name == "__init__.py" }?.containingDirectory
        dir?.let { d ->
            d
                .findFile("$name.py")
                ?.let { return listOf(it) }
            d
                .findSubdirectory(name)
                ?.let { s ->
                    val subModule = s.findFile("__init__.py") ?: s
                    return listOf(subModule)
                }
        }
        // `from m import *` in the module itself
        return file
            ?.let { starImports(it, name, place, visiting) }
            .orEmpty()
    }

    private fun firstTypeArgument(arg: PsiElement): PsiElement? {
        return when (arg.node.elementType) {
            E.TUPLE_EXPRESSION -> arg.children.firstOrNull { it is PyElement }
            else -> arg
        }
    }

    /** An import binding navigates to what it imports. */
    private fun follow(
        e: PsiElement,
        visiting: MutableSet<Lookup> = HashSet(),
    ): List<PsiElement> {
        if (e !is PyImportElement) return listOf(e)
        val stmt = e.parent ?: return listOf(e)
        val path = e
            .importedPath
            ?.text
            ?.replace(SPACES, "")
            ?: return listOf(e)
        if (stmt.node.elementType == E.FROM_IMPORT_STATEMENT) {
            return fromModule(stmt, e)
                ?.let { moduleMember(it, path, e, visiting) }
                .orEmpty()
                .ifEmpty { listOf(e) }
        }
        // `import a.b` binds `a`; `import a.b as c` binds `a.b`
        val target = if (e.alias != null) path else path.substringBefore('.')
        val module = findModule(e, target)
        return listOfNotNull(module).ifEmpty { listOf(e) }
    }

    /** Module of a `from ... import` statement. */
    private fun fromModule(
        stmt: PsiElement,
        place: PsiElement,
    ): PsiElement? {
        val modRef = stmt.children.firstOrNull { it is PyReferenceExpr } as? PyReferenceExpr
        val base = relativeBase(stmt, place)
        modRef ?: return base?.let { PsiManager.getInstance(place.project).findDirectory(it) }
        val path = modRef
            .text
            .replace(SPACES, "")
        return findModule(place, path, base)
    }

    /** `import a.b`, `from a.b import c`, `from . import x`: resolved as module paths, never lexically. */
    private fun importPath(ref: PyReferenceExpr): List<PsiElement>? {
        val stmt = PsiTreeUtil.findFirstParent(
            ref,
        ) { it.node?.elementType in IMPORT_STATEMENTS } ?: return null
        val path = ref
            .text
            .replace(SPACES, "")
        if (stmt.node.elementType == E.IMPORT_STATEMENT) {
            val module = findModule(ref, path)
            return listOfNotNull(module)
        }
        if (PsiTreeUtil.getParentOfType(ref, PyImportElement::class.java) == null) {
            val base = relativeBase(stmt, ref)
            val module = findModule(ref, path, base)
            return listOfNotNull(module)
        }
        // `from m import name`: name is an attribute of m (or a submodule)
        val module = fromModule(stmt, ref) ?: return emptyList()
        return moduleMember(module, path, ref)
    }

    /**
     * Import root directories of [file]: they only move with the directory layout, the content roots or the
     * environment.
     */
    private fun importRoots(file: PsiFile): List<VirtualFile> {
        return CachedValuesManager.getCachedValue(
            file,
            IMPORT_ROOTS,
        ) {
            val vf = file.virtualFile
            val envs = PyEnvironments.getInstance(file.project)
            val roots = envs
                .rootsFor(vf)
                .mapNotNull { dirOf(it, vf) }
            val rootTracker = ProjectRootModificationTracker.getInstance(file.project)
            CachedValueProvider.Result.create(
                roots,
                VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
                rootTracker,
                envs.modificationTracker,
            )
        }
    }

    private fun infer(e: PsiElement): PyTy {
        return when (e.node.elementType) {
            E.CALL_EXPRESSION -> {
                when (val callee = (e.firstChild as? PyReferenceExpr)?.let { resolve(it).firstOrNull() }) {
                    is PyClass -> PyTy.Inst(callee)
                    is PyFunction -> annotationType(callee.returnAnnotation, callee)
                    else -> PyTy.Unknown
                }
            }
            E.LIST_COMP_EXPRESSION,
            E.LIST_LITERAL_EXPRESSION,
            E.SET_LITERAL_EXPRESSION,
            E.TUPLE_EXPRESSION -> {
                val first = e
                    .children
                    .firstOrNull { it is PyElement }
                val elem = inferType(first)
                PyTy.Coll(elem)
            }
            E.PARENTHESIZED_EXPRESSION -> {
                val inner = e
                    .children
                    .firstOrNull { it is PyElement }
                inferType(inner)
            }
            E.REFERENCE_EXPRESSION -> {
                val target = resolve(e as PyReferenceExpr).firstOrNull()
                valueType(target, e)
            }
            E.SUBSCRIPTION_EXPRESSION -> {
                val collection = e
                    .children
                    .firstOrNull { it is PyElement }
                (inferType(collection) as? PyTy.Coll)?.elem ?: PyTy.Unknown
            }
            else -> PyTy.Unknown
        }
    }

    /** First parameter of a method (not `@staticmethod`; `cls` of a `@classmethod` is treated alike). */
    private fun isSelf(param: PyNamedDecl): Boolean {
        val fn = PsiTreeUtil.getParentOfType(param, PyFunction::class.java) ?: return false
        return fn.containingClass != null && fn.parameters.firstOrNull() == param && "staticmethod" !in fn.decorators
    }

    /** What a module (file or package directory) exposes as [name]: bindings, then submodules. */
    private fun moduleMember(
        module: PsiElement,
        name: String,
        place: PsiElement,
        visiting: MutableSet<Lookup> = HashSet(),
    ): List<PsiElement> {
        val entry = Lookup(module, name)
        if (!visiting.add(entry)) return emptyList()
        try {
            return exposed(module, name, place, visiting)
        } finally {
            visiting -= entry
        }
    }

    private fun named(
        scope: PsiElement,
        name: String,
    ): List<PsiElement> {
        if (scope.node?.elementType != E.LAMBDA_EXPRESSION) return PyScopes.named(scope, name)
        return PsiTreeUtil
            .findChildrenOfType(scope, PyNamedDecl::class.java)
            .filter { it.parent?.node?.elementType == E.PARAMETER_LIST && it.name == name }
    }

    /** The expression whose type [e] needs first: `a` for `a.b`, `a()`, `a[0]` and `(a)`. */
    private fun receiver(e: PsiElement): PsiElement? {
        return when (e.node.elementType) {
            E.CALL_EXPRESSION -> e.firstChild
            E.PARENTHESIZED_EXPRESSION,
            E.SUBSCRIPTION_EXPRESSION -> e.children.firstOrNull { it is PyElement }
            E.REFERENCE_EXPRESSION -> (e as PyReferenceExpr).qualifier
            else -> null
        }
    }

    /** `from ..pkg import x`: the directory the dots point to (null for absolute imports). */
    private fun relativeBase(
        stmt: PsiElement,
        place: PsiElement,
    ): VirtualFile? {
        val modRef = stmt
            .children
            .firstOrNull { it is PyReferenceExpr }
        var dots = 0
        var n = stmt.node.firstChildNode
        while (n != null && n.elementType != T.kw("import") && n.psi != modRef) {
            if (n.elementType == T.DOT) dots++
            n = n.treeNext
        }
        if (dots == 0) return null
        var dir = place.containingFile.originalFile.virtualFile?.parent
        repeat(dots - 1) { dir = dir?.parent }
        return dir
    }

    /** First `self.name = …` of each name in the class body. */
    private fun selfAttributes(cls: PyClass): Map<String, PyTarget> {
        return LiteCache.cached(
            cls,
            SELF_ATTRIBUTES,
            PyLibraryOracle,
        ) {
            val out = HashMap<String, PyTarget>()
            PsiTreeUtil
                .findChildrenOfType(cls.body, PyTarget::class.java)
                .filter { (it.qualifier as? PyReferenceExpr)?.referencedName == "self" }
                .forEach { t -> t.name?.let { out.putIfAbsent(it, t) } }
            out
        }
    }

    private fun selfType(
        ref: PyReferenceExpr,
        ctx: PsiElement,
    ): PyTy {
        if (ref.referencedName != "Self") return PyTy.Unknown
        return PsiTreeUtil
            .getParentOfType(ctx, PyClass::class.java)
            ?.let { PyTy.Inst(it) }
            ?: PyTy.Unknown
    }

    private fun starImports(
        file: PsiFile,
        name: String,
        place: PsiElement,
        visiting: MutableSet<Lookup> = HashSet(),
    ): List<PsiElement> {
        return PyScopes
            .starImports(file)
            .flatMap { star ->
                val module = star
                    .parent
                    ?.let { fromModule(it, star) }
                module
                    ?.let { moduleMember(it, name, place, visiting) }
                    .orEmpty()
            }
    }

    private fun valueType(
        target: PsiElement?,
        place: PsiElement,
    ): PyTy {
        return when (target) {
            // The class object itself: `classMembers` finds its members.
            is PyClass -> PyTy.Unknown
            is PyTarget -> target.annotation?.let { annotationType(it, target) } ?: assignedType(target)
            is PyNamedDecl -> {
                when {
                    target.node.elementType != E.NAMED_PARAMETER -> PyTy.Unknown
                    target.annotation != null -> annotationType(target.annotation, target)
                    isSelf(target) -> PsiTreeUtil.getParentOfType(target, PyClass::class.java)
                        ?.let { PyTy.Inst(it) }
                        ?: PyTy.Unknown
                    else -> PyTy.Unknown
                }
            }
            else -> PyTy.Unknown
        }
    }
}

/** Names bound in a scope (module, class body, function), not descending into nested scopes. */
object PyScopes {
    private val NESTED = TokenSet.orSet(
        E.COMPREHENSIONS,
        TokenSet.create(E.LAMBDA_EXPRESSION),
    )
    private val KEY = Key.create<CachedValue<List<PsiElement>>>("lite.py.bindings")

    private val INDEX = Key.create<CachedValue<Index>>("lite.py.bindingIndex")

    fun bindings(scope: PsiElement): List<PsiElement> {
        return LiteCache.cached(
            scope,
            KEY,
            PyLibraryOracle,
        ) {
            val out = mutableListOf<PsiElement>()

            fun walk(e: PsiElement) {
                for (c in e.children) {
                    when {
                        // Its own name: its body is another scope.
                        c is PyFunction || c is PyClass -> out += c
                        c.node.elementType in NESTED -> {}
                        c is PyTarget -> if (c.qualifier == null) out += c
                        c is PyImportElement -> out += c
                        c.node.elementType == E.STAR_IMPORT_ELEMENT -> out += c
                        else -> walk(c)
                    }
                }
            }
            val body = when (scope) {
                is PyFunction -> scope.body
                is PyClass -> scope.body
                else -> scope
            }
            if (scope is PyFunction) out += scope.parameters
            body?.let { walk(it) }
            out
        }
    }

    fun named(
        scope: PsiElement,
        name: String,
    ): List<PsiElement> {
        return index(scope)
            .byName[name]
            .orEmpty()
    }

    fun starImports(scope: PsiElement): List<PsiElement> {
        return index(scope).stars
    }

    private fun index(scope: PsiElement): Index {
        return LiteCache.cached(
            scope,
            INDEX,
            PyLibraryOracle,
        ) {
            val all = bindings(scope)
            val byName = HashMap<String, MutableList<PsiElement>>()
            all.forEach { b -> (b as? PyNamedDecl)?.name?.let { byName.getOrPut(it) { ArrayList() } += b } }
            val stars = all.filter { it.node.elementType == E.STAR_IMPORT_ELEMENT }
            Index(byName, stars)
        }
    }

    private class Index(
        val byName: Map<String, List<PsiElement>>,
        val stars: List<PsiElement>,
    )
}

/** The search of [name] in [module]: cyclic imports meet a search in progress, and stop there. */
private data class Lookup(
    val module: PsiElement,
    val name: String,
)

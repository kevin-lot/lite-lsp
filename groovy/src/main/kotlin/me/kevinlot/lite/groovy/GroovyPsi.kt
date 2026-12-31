package me.kevinlot.lite.groovy

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiReference
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.core.localUseScope
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.core.renamePath
import me.kevinlot.lite.groovy.GroovyElementTypes as E
import me.kevinlot.lite.groovy.GroovyTokens as T

private val QUOTES = listOf("'''", "\"\"\"", "$/", "'", "\"", "/")

/** A declaration: its name is the first name token directly under it. */
abstract class GroovyNamed(
    node: ASTNode,
) : GroovyElement(
    node,
), PsiNameIdentifierOwner {
    val isPrivate: Boolean
        get() {
            return modifierList?.node?.findChildByType(T.kw("private")) != null
        }

    protected open val modifierList: PsiElement?
        get() {
            return children.firstOrNull { it.isA(E.MODIFIERS) }
        }

    override fun getName(): String? {
        return nameIdentifier
            ?.text
            ?.let(::unquote)
    }

    override fun getNameIdentifier(): PsiElement? {
        return node
            .findChildByType(T.NAMES)
            ?.psi
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    override fun setName(name: String): PsiElement {
        nameIdentifier.renameLeaf(name)
        return this
    }
}

open class GroovyElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    val type: IElementType
        get() {
            return node.elementType
        }
}

/** A call: `f(x)`, `f x, y`, `f { … }`, `a.b(x) { … }`. */
class GroovyCall(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    val args: List<PsiElement>
        get() {
            return argList.filter { !it.isA(E.NAMED_ARGUMENT) }
        }

    /** Named arguments travel as one map; closures after the parentheses are arguments too. */
    val argumentCount: Int
        get() {
            return args.size + minOf(namedArgs.size, 1) + children.count { it is GroovyClosure && it != callee }
        }

    val callee: PsiElement?
        get() {
            return firstChild
        }

    val namedArgs: List<PsiElement>
        get() {
            return argList.filter { it.isA(E.NAMED_ARGUMENT) }
        }

    private val argList: List<PsiElement>
        get() {
            return children
                .firstOrNull { it.isA(E.ARGUMENT_LIST) }
                ?.children
                .orEmpty()
                .toList()
        }
}

/** `class`, `interface`, `trait`, `enum`, `record` or `@interface`. */
class GroovyClass(
    node: ASTNode,
) : GroovyNamed(
    node,
) {
    /** Fields, properties, enum constants and record components. */
    val fields: List<GroovyNamed>
        get() {
            return (
                GroovyPsi.paramsOf(this)
                + body?.children.orEmpty().flatMap { member ->
                    when {
                        member is GroovyEnumConstant -> listOf(member)
                        member.isA(E.VARIABLE_DECLARATION) -> member.children.filterIsInstance<GroovyVariable>()
                        else -> emptyList()
                    }
                }
            )
        }

    val innerClasses: List<GroovyClass>
        get() {
            return body
                ?.children
                ?.filterIsInstance<GroovyClass>()
                .orEmpty()
        }

    val methods: List<GroovyMethod>
        get() {
            return body
                ?.children
                ?.filterIsInstance<GroovyMethod>()
                .orEmpty()
        }

    val outerClass: GroovyClass?
        get() {
            return PsiTreeUtil.getParentOfType(this, GroovyClass::class.java)
        }

    val qualifiedName: QualifiedName?
        get() {
            val name = name ?: return null
            val owner = outerClass
                ?.qualifiedName
                ?.asPackage()
                ?: (containingFile as? GroovyFile)?.let(GroovyFiles::packageName)
            return (owner ?: PackageName.ROOT).child(name)
        }

    /** The types after `extends` and `implements`. */
    val superTypes: List<GroovyType>
        get() {
            return children
                .filter { it.isA(E.SUPER_TYPES) }
                .flatMap { it.children.filterIsInstance<GroovyType>() }
        }

    private val body: PsiElement?
        get() {
            return children.firstOrNull { it.isA(E.CLASS_BODY) }
        }

    override fun getNameIdentifier(): PsiElement? {
        return node
            .findChildByType(T.IDENT)
            ?.psi
    }

    override fun getUseScope(): SearchScope {
        val privateFile = containingFile.takeIf { isPrivate }
        return localUseScope(privateFile) ?: super.getUseScope()
    }
}

/** `{ a, b -> … }`, `{ … }` (implicit `it`) or a lambda. */
class GroovyClosure(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    val hasImplicitIt: Boolean
        get() {
            return type == E.CLOSURE && params.isEmpty() && node.findChildByType(T.ARROW) == null
        }

    val params: List<GroovyVariable>
        get() {
            return GroovyPsi.paramsOf(this)
        }
}

class GroovyEnumConstant(
    node: ASTNode,
) : GroovyNamed(
    node,
)

/**
 * `import a.b.C`, `import a.b.*`, `import static a.b.C.m`, `import static a.b.C.*`, each with an optional `as Alias`.
 */
class GroovyImport(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    /** The name the import brings into the file; none for a star import. */
    val importedName: String?
        get() {
            return (alias ?: qualifiedName.name).takeIf { !isStar }
        }

    val isStar: Boolean
        get() {
            return node.findChildByType(T.STAR) != null
        }

    val isStatic: Boolean
        get() {
            return node.findChildByType(T.kw("static")) != null
        }

    val qualifiedName: QualifiedName
        get() {
            return children
                .firstNotNullOfOrNull { it as? GroovyType }
                ?.qualifiedName
                ?: QualifiedName("")
        }

    private val alias: String?
        get() {
            return node
                .findChildByType(E.IMPORT_ALIAS)
                ?.text
        }
}

class GroovyImportReference(
    element: GroovyType,
) : LiteReference<GroovyType>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return (element.parent as? GroovyImport)
            ?.let(GroovyResolve::resolveImport)
            .orEmpty()
    }
}

/** A string, a number, `true`, `false` or `null`; the path of `load` / `apply from:` refers to its file. */
class GroovyLiteral(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    val contentRange: TextRange
        get() {
            return contentRangeOf(text)
        }

    val stringValue: String?
        get() {
            return text
                .takeIf { isString }
                ?.let(::unquote)
        }

    private val isString: Boolean
        get() {
            return node.firstChildNode?.elementType in T.STRINGS
        }

    override fun getReferences(): Array<PsiReference> {
        return GroovyPaths
            .referenceOf(this)
            ?.let { arrayOf(it) }
            ?: PsiReference.EMPTY_ARRAY
    }
}

/** `a.b`, `a?.b`, `a*.b`, `a.&b`, `a::b`, `a.'b'`, and the `c` of the command chain `a b c`. */
class GroovyMember(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    val isCallee: Boolean
        get() {
            return (parent as? GroovyCall)?.callee == this
        }

    val nameElement: PsiElement?
        get() {
            return node
                .lastChildNode
                ?.takeIf { it.elementType in T.MEMBER_NAMES }
                ?.psi
        }

    val qualifier: PsiElement?
        get() {
            return firstChild
        }

    override fun getName(): String? {
        return nameElement
            ?.text
            ?.let(::unquote)
    }

    override fun getReference(): PsiReference? {
        return nameElement?.let { GroovyMemberReference(this) }
    }
}

class GroovyMemberReference(
    element: GroovyMember,
) : LiteReference<GroovyMember>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return GroovyResolve.resolveMember(element)
    }
}

/** A method or a constructor, of a class or of the script. */
class GroovyMethod(
    node: ASTNode,
) : GroovyNamed(
    node,
) {
    val params: List<GroovyVariable>
        get() {
            return GroovyPsi.paramsOf(this)
        }

    val returnType: GroovyType?
        get() {
            return GroovyPsi.typeOf(this)
        }

    /**
     * Whether a call can give [count] arguments: a parameter with a value can stay out, and `T...` takes any number.
     */
    fun accepts(count: Int): Boolean {
        val isOpen = params.lastOrNull()?.node?.findChildByType(T.ELLIPSIS) != null
        val required = params.count { it.initializer == null && it.node.findChildByType(T.ELLIPSIS) == null }
        return count >= required && (isOpen || count <= params.size)
    }

    override fun getUseScope(): SearchScope {
        val privateFile = containingFile.takeIf { isPrivate }
        return localUseScope(privateFile) ?: super.getUseScope()
    }
}

/**
 * A name used: a variable, a member of the enclosing class, a class, a step. The first `x = …` of a script that
 * declares no `x` defines a binding, and is a named element so that Find Usages and rename start from it.
 */
class GroovyNameRef(
    node: ASTNode,
) : GroovyElement(
    node,
), PsiNameIdentifierOwner {
    val isAssigned: Boolean
        get() {
            return parent.isA(E.ASSIGNMENT)
                && parent.firstChild == this
                && parent.node.findChildByType(T.ASSIGN) != null
        }

    val isBindingDefinition: Boolean
        get() {
            return isAssigned && GroovyResolve.bindings(containingFile)[name] == this
        }

    val isCallee: Boolean
        get() {
            return (parent as? GroovyCall)?.callee == this
        }

    val isSuper: Boolean
        get() {
            return node.firstChildNode?.elementType == T.kw("super")
        }

    val isThis: Boolean
        get() {
            return node.firstChildNode?.elementType == T.kw("this")
        }

    override fun getName(): String {
        return text
    }

    override fun getNameIdentifier(): PsiElement? {
        return firstChild?.takeIf { isBindingDefinition }
    }

    override fun getReference(): PsiReference {
        return GroovyNameReference(this)
    }

    override fun getUseScope(): SearchScope {
        return localUseScope(containingFile) ?: super.getUseScope()
    }

    override fun setName(name: String): PsiElement {
        firstChild.renameLeaf(name)
        return this
    }
}

class GroovyNameReference(
    element: GroovyNameRef,
) : LiteReference<GroovyNameRef>(
    element,
    { element.firstChild },
) {
    /** A step is named after its file: it follows a rename of the file, not one of its `call` method. */
    override fun handleElementRename(newElementName: String): PsiElement {
        if (stepFiles().isNotEmpty() && !newElementName.endsWith(GroovySteps.EXTENSION)) return element
        val stepName = newElementName.removeSuffix(GroovySteps.EXTENSION)
        return super.handleElementRename(stepName)
    }

    override fun isReferenceTo(element: PsiElement): Boolean {
        return super.isReferenceTo(element) || (element is PsiFile && element in stepFiles())
    }

    /** A definition is no use of itself (Ctrl+Click on it lists its usages). */
    override fun resolveTargets(): List<PsiElement> {
        return GroovyResolve
            .resolveName(element)
            .filter { it != element }
    }

    private fun stepFiles(): List<PsiFile> {
        return resolveTargets()
            .filter(GroovySteps::isStep)
            .mapNotNull { it.containingFile }
    }
}

/** `load 'ci/deploy.groovy'`, `apply from: 'gradle/lint.gradle'` → the file; a rename of the file changes the path. */
class GroovyPathReference(
    element: GroovyLiteral,
) : LiteReference<GroovyLiteral>(
    element,
    { element.firstChild },
) {
    override fun getRangeInElement(): TextRange {
        return element.contentRange
    }

    override fun handleElementRename(newElementName: String): PsiElement {
        element
            .firstChild
            .renamePath(newElementName, element.contentRange)
        return element
    }

    override fun resolveTargets(): List<PsiElement> {
        val file = GroovyPaths.target(element)
        return listOfNotNull(file)
    }
}

/**
 * A class name in a type, after `new`, `extends`, `@`, or in an `import` or `package`: `a.b.Foo` nests `a.b`, then `a`.
 * Only the whole name refers: to the class, or to what an import imports. A `package` refers to nothing.
 */
class GroovyType(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    val nameElement: PsiElement?
        get() {
            return node
                .findChildByType(T.PLAIN_NAMES)
                ?.psi
        }

    val qualifiedName: QualifiedName?
        get() {
            val name = nameElement?.text ?: return null
            return qualifier
                ?.qualifiedName
                ?.asPackage()
                ?.child(name)
                ?: QualifiedName(name)
        }

    val qualifier: GroovyType?
        get() {
            return children.firstNotNullOfOrNull { it as? GroovyType }
        }

    private val role: Role
        get() {
            return when {
                parent is GroovyType -> Role.QUALIFIER
                parent is GroovyImport -> Role.IMPORT
                parent.isA(E.PACKAGE) -> Role.QUALIFIER
                else -> Role.TYPE
            }
        }

    override fun getReference(): PsiReference? {
        if (nameElement == null) return null
        return when (role) {
            Role.IMPORT -> GroovyImportReference(this)
            Role.QUALIFIER -> null
            Role.TYPE -> GroovyTypeReference(this)
        }
    }

    private enum class Role {
        TYPE,
        IMPORT,
        QUALIFIER,
    }
}

class GroovyTypeReference(
    element: GroovyType,
) : LiteReference<GroovyType>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return GroovyResolve.resolveType(element)
    }
}

/** A local or script variable, a field, a parameter, a loop variable or a catch parameter. */
class GroovyVariable(
    node: ASTNode,
) : GroovyNamed(
    node,
) {
    private companion object {
        /** Nodes around a declaration that are not its scope: a label, the header of a `for` or a `try`. */
        val SCOPE_HEADERS = TokenSet.create(E.LABELED_STATEMENT, E.HEADER)
    }

    val declaredType: GroovyType?
        get() {
            return GroovyPsi.typeOf(this) ?: GroovyPsi.typeOf(declaration)
        }

    /** The value after `=`, of a variable declared alone. */
    val initializer: PsiElement?
        get() {
            return node
                .findChildByType(T.ASSIGN)
                ?.psi
                ?.let { PsiTreeUtil.getNextSiblingOfType(it, GroovyElement::class.java) }
        }

    val isField: Boolean
        get() {
            return type == E.FIELD
        }

    val isParameter: Boolean
        get() {
            return type == E.PARAMETER
        }

    override val modifierList: PsiElement?
        get() {
            return super.modifierList ?: declaration?.children?.firstOrNull { it.isA(E.MODIFIERS) }
        }

    /**
     * Where the name is visible: the closure, method or loop of a parameter, the catch clause, the block (or file) of a
     * local.
     */
    private val container: PsiElement?
        get() {
            return when {
                isField -> containingFile.takeIf { isPrivate }
                isParameter && parent.isA(E.CATCH) -> parent
                isParameter -> parent?.parent
                declaration == null -> parent
                else -> generateSequence(declaration?.parent) { it.parent }
                    .firstOrNull { it.node.elementType !in SCOPE_HEADERS }
            }
        }

    private val declaration: PsiElement?
        get() {
            return parent?.takeIf { it.isA(E.VARIABLE_DECLARATION) }
        }

    override fun getUseScope(): SearchScope {
        return localUseScope(container) ?: super.getUseScope()
    }
}

/**
 * The Groovy tree: the nodes are generic ([GroovyElement]); declarations ([GroovyNamed]) and the nodes resolution reads
 * (calls, closures, references, types, imports, literals) get a class, chosen from the element type by [create].
 */
object GroovyPsi {
    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            E.CALL -> GroovyCall(node)
            E.CLASS -> GroovyClass(node)
            E.CLOSURE,
            E.LAMBDA -> GroovyClosure(node)
            E.ENUM_CONSTANT -> GroovyEnumConstant(node)
            E.FIELD,
            E.PARAMETER,
            E.VARIABLE -> GroovyVariable(node)
            E.IMPORT -> GroovyImport(node)
            E.LITERAL -> GroovyLiteral(node)
            E.MEMBER -> GroovyMember(node)
            E.METHOD -> GroovyMethod(node)
            E.NAME -> GroovyNameRef(node)
            E.TYPE -> GroovyType(node)
            else -> GroovyElement(node)
        }
    }

    /** The parameters of a method or a closure, or the components of a record. */
    fun paramsOf(owner: PsiElement): List<GroovyVariable> {
        return owner
            .children
            .firstOrNull { it.isA(E.PARAMETER_LIST) }
            ?.children
            ?.filterIsInstance<GroovyVariable>()
            .orEmpty()
    }

    /** The type written in [owner] (a declaration, a method), as the reference to its class: `Foo` of `Foo[]`. */
    fun typeOf(owner: PsiElement?): GroovyType? {
        return owner
            ?.children
            ?.firstNotNullOfOrNull { it as? GroovyType }
    }
}

/** The label of `name: value`, when it is a plain name. */
internal fun entryLabel(entry: PsiElement): String? {
    return entry
        .children
        .firstOrNull { it.isA(E.ARGUMENT_LABEL) }
        ?.firstChild
        ?.takeIf { it.isA(T.IDENT) }
        ?.text
}

/** The range of the content of a quoted token, without its delimiters. */
private fun contentRangeOf(text: String): TextRange {
    val quote = quoteLength(text)
    val end = maxOf(quote, text.length - quote)
    return TextRange(quote, end)
}

/** Length of the delimiter that opens a quoted token. */
private fun quoteLength(text: String): Int {
    return QUOTES
        .firstOrNull(text::startsWith)
        ?.length
        ?: 0
}

private fun unquote(text: String): String {
    return contentRangeOf(text).substring(text)
}

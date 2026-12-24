package me.kevinlot.lite.groovy

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiReference
import com.intellij.psi.impl.source.tree.CompositeElement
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
import me.kevinlot.lite.groovy.upstream.parser.IMPORT_ALIAS
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes as G

private val QUOTES = listOf("'''", "\"\"\"", "$/", "'", "\"", "/")

/** A declaration: its name is the first name token directly under it. */
abstract class GroovyNamed(
    node: ASTNode,
) : GroovyElement(
    node,
), PsiNameIdentifierOwner {
    val isPrivate: Boolean
        get() = modifierList?.node?.findChildByType(G.KW_PRIVATE) != null

    protected open val modifierList: PsiElement?
        get() = children.firstOrNull { it.isA(G.MODIFIER_LIST) }

    override fun getName(): String? = nameIdentifier?.text?.let(::unquote)

    override fun getNameIdentifier(): PsiElement? = node.findChildByType(GroovyTokens.NAMES)?.psi

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    override fun setName(name: String): PsiElement {
        renameLeaf(nameIdentifier, name)
        return this
    }
}

abstract class GroovyReference<P : PsiElement>(
    element: P,
    nameElement: () -> PsiElement?,
) : LiteReference<P>(
    element,
    nameElement,
) {
    override fun renameIdentifier(
        nameToken: PsiElement,
        newName: String,
    ): PsiElement? = identifier(nameToken.project, newName)
}

open class GroovyElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    val type: IElementType
        get() = node.elementType
}

/** A call: `f(x)`, `f x, y`, `f { … }`, `a.b(x) { … }`. */
class GroovyCall(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    val args: List<PsiElement>
        get() = argList.filter { !it.isA(G.NAMED_ARGUMENT) }

    /** Named arguments travel as one map; closures after the parentheses are arguments too. */
    val argumentCount: Int
        get() = args.size + minOf(namedArgs.size, 1) + children.count { it is GroovyClosure && it != callee }

    val callee: PsiElement?
        get() = firstChild

    val namedArgs: List<PsiElement>
        get() = argList.filter { it.isA(G.NAMED_ARGUMENT) }

    private val argList: List<PsiElement>
        get() = children.firstOrNull { it.node.elementType in GroovyPsi.ARGUMENT_LISTS }?.children.orEmpty().toList()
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
                        member.isA(G.ENUM_CONSTANTS) -> member.children.filterIsInstance<GroovyEnumConstant>()
                        member.isA(G.VARIABLE_DECLARATION) -> member.children.filterIsInstance<GroovyVariable>()
                        else -> emptyList()
                    }
                }
            )
        }

    val innerClasses: List<GroovyClass>
        get() = body?.children?.filterIsInstance<GroovyClass>().orEmpty()

    val methods: List<GroovyMethod>
        get() = body?.children?.filterIsInstance<GroovyMethod>().orEmpty()

    val outerClass: GroovyClass?
        get() = PsiTreeUtil.getParentOfType(this, GroovyClass::class.java)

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
                .filter { it.isA(G.EXTENDS_CLAUSE) || it.isA(G.IMPLEMENTS_CLAUSE) }
                .flatMap { it.children.filterIsInstance<GroovyType>() }
        }

    private val body: PsiElement?
        get() = children.firstOrNull { it.node.elementType in GroovyPsi.CLASS_BODIES }

    override fun getNameIdentifier(): PsiElement? = node.findChildByType(G.IDENTIFIER)?.psi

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
        get() = type == G.CLOSURE && !isInjection && params.isEmpty() && node.findChildByType(G.T_ARROW) == null

    val params: List<GroovyVariable>
        get() = GroovyPsi.paramsOf(this)

    /** `${…}` of a string is read as a closure, but is an expression: its `it` is that of the closure around the string. */
    private val isInjection: Boolean
        get() = parent.isA(G.STRING_INJECTION)
}

class GroovyEnumConstant(
    node: ASTNode,
) : GroovyNamed(
    node,
)

/** `import a.b.C`, `import a.b.*`, `import static a.b.C.m`, `import static a.b.C.*`, each with an optional `as Alias`. */
class GroovyImport(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    /** The name the import brings into the file; none for a star import. */
    val importedName: String?
        get() = (alias ?: qualifiedName.name).takeIf { !isStar }

    val isStar: Boolean
        get() = node.findChildByType(G.T_STAR) != null

    val isStatic: Boolean
        get() = node.findChildByType(G.KW_STATIC) != null

    val qualifiedName: QualifiedName
        get() = children.firstNotNullOfOrNull { it as? GroovyType }?.qualifiedName ?: QualifiedName("")

    private val alias: String?
        get() = node.findChildByType(IMPORT_ALIAS)?.findChildByType(G.IDENTIFIER)?.text
}

class GroovyImportReference(
    element: GroovyType,
) : GroovyReference<GroovyType>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> = (element.parent as? GroovyImport)?.let(GroovyResolve::resolveImport).orEmpty()
}

/** A string, a number, `true`, `false` or `null`; the path of `load` / `apply from:` refers to its file. */
class GroovyLiteral(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    val contentRange: TextRange
        get() = contentRangeOf(text)

    val stringValue: String?
        get() = text.takeIf { isString }?.let(::unquote)

    private val isString: Boolean
        get() = node.firstChildNode?.elementType in GroovyTokens.STRINGS

    private val quote: Int
        get() = quoteLength(text)

    override fun getReferences(): Array<PsiReference> = GroovyPaths.referenceOf(this)?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY

    fun setStringValue(value: String) {
        val open = text.take(quote)
        renameLeaf(firstChild, open + value + open)
    }
}

/** `a.b`, `a?.b`, `a*.b`, `a.&b`, `a::b`, `a.'b'`, and the `c` of the command chain `a b c`. */
class GroovyMember(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    val isCallee: Boolean
        get() = (parent as? GroovyCall)?.callee == this

    val nameElement: PsiElement?
        get() = node.lastChildNode?.takeIf { it.elementType in GroovyTokens.MEMBER_NAMES }?.psi

    val qualifier: PsiElement?
        get() = firstChild

    override fun getName(): String? = nameElement?.text?.let(::unquote)

    override fun getReference(): PsiReference? = nameElement?.let { GroovyMemberReference(this) }

    override fun getReferences(): Array<PsiReference> = reference?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY
}

class GroovyMemberReference(
    element: GroovyMember,
) : GroovyReference<GroovyMember>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> = GroovyResolve.resolveMember(element)
}

/** A method or a constructor, of a class or of the script. */
class GroovyMethod(
    node: ASTNode,
) : GroovyNamed(
    node,
) {
    val params: List<GroovyVariable>
        get() = GroovyPsi.paramsOf(this)

    val returnType: GroovyType?
        get() = GroovyPsi.typeOf(this)

    override fun getUseScope(): SearchScope {
        val privateFile = containingFile.takeIf { isPrivate }
        return localUseScope(privateFile) ?: super.getUseScope()
    }
}

/**
 * A name used: a variable, a member of the enclosing class, a class, a step. The first `x = …` of a script that declares no `x` defines a
 * binding, and is a named element so that Find Usages and rename start from it.
 */
class GroovyNameRef(
    node: ASTNode,
) : GroovyElement(
    node,
), PsiNameIdentifierOwner {
    val isAssigned: Boolean
        get() = parent.isA(G.ASSIGNMENT_EXPRESSION) && parent.firstChild == this && parent.node.findChildByType(G.T_ASSIGN) != null

    val isBindingDefinition: Boolean
        get() = isAssigned && GroovyResolve.bindings(containingFile)[name] == this

    val isCallee: Boolean
        get() = (parent as? GroovyCall)?.callee == this

    val isSuper: Boolean
        get() = node.firstChildNode?.elementType == G.KW_SUPER

    val isThis: Boolean
        get() = node.firstChildNode?.elementType == G.KW_THIS

    override fun getName(): String = text

    override fun getNameIdentifier(): PsiElement? = firstChild?.takeIf { isBindingDefinition }

    override fun getReference(): PsiReference = GroovyNameReference(this)

    override fun getReferences(): Array<PsiReference> = arrayOf(reference)

    override fun getUseScope(): SearchScope = localUseScope(containingFile) ?: super.getUseScope()

    override fun setName(name: String): PsiElement {
        renameLeaf(firstChild, name)
        return this
    }
}

class GroovyNameReference(
    element: GroovyNameRef,
) : GroovyReference<GroovyNameRef>(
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
    override fun resolveTargets(): List<PsiElement> = GroovyResolve.resolveName(element).filter { it != element }

    private fun stepFiles(): List<PsiFile> = resolveTargets().filter(GroovySteps::isStep).mapNotNull { it.containingFile }
}

/** `load 'ci/deploy.groovy'`, `apply from: 'gradle/lint.gradle'` → the file; a rename of the file changes the path. */
class GroovyPathReference(
    element: GroovyLiteral,
) : GroovyReference<GroovyLiteral>(
    element,
    { element.firstChild },
) {
    override fun getRangeInElement(): TextRange = element.contentRange

    override fun handleElementRename(newElementName: String): PsiElement {
        val folder = element
            .stringValue
            .orEmpty()
            .substringBeforeLast('/', "")
        val path = listOf(folder, newElementName)
            .filter { it.isNotEmpty() }
            .joinToString("/")
        element.setStringValue(path)
        return element
    }

    override fun resolveTargets(): List<PsiElement> {
        val file = GroovyPaths.target(element)
        return listOfNotNull(file)
    }
}

/**
 * A class name in a type, after `new`, `extends`, `@`, or in an `import` or `package`: `a.b.Foo` nests `a.b`, then `a`. Only the whole name
 * refers: to the class, or to what an import imports. A `package` refers to nothing.
 */
class GroovyType(
    node: ASTNode,
) : GroovyElement(
    node,
) {
    val nameElement: PsiElement?
        get() = node.findChildByType(G.IDENTIFIER)?.psi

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
        get() = children.firstNotNullOfOrNull { it as? GroovyType }

    private val role: Role
        get() {
            return when {
                parent is GroovyType -> Role.QUALIFIER
                parent is GroovyImport -> Role.IMPORT
                parent.isA(G.PACKAGE_DEFINITION) -> Role.QUALIFIER
                else -> Role.TYPE
            }
        }

    override fun getReference(): PsiReference? {
        if (nameElement == null) return null
        return when (role) {
            Role.TYPE -> GroovyTypeReference(this)
            Role.IMPORT -> GroovyImportReference(this)
            Role.QUALIFIER -> null
        }
    }

    override fun getReferences(): Array<PsiReference> = reference?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY

    private enum class Role {
        TYPE,
        IMPORT,
        QUALIFIER,
    }
}

class GroovyTypeReference(
    element: GroovyType,
) : GroovyReference<GroovyType>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> = GroovyResolve.resolveType(element)
}

/** A local or script variable, a field, a parameter, a loop variable or a catch parameter. */
class GroovyVariable(
    node: ASTNode,
) : GroovyNamed(
    node,
) {
    private companion object {
        /** Nodes around a declaration that are not its scope: a label, the header of a `for`. */
        val SCOPE_HEADERS = TokenSet.create(G.LABELED_STATEMENT, G.TRADITIONAL_FOR_CLAUSE)
    }

    val declaredType: GroovyType?
        get() = GroovyPsi.typeOf(this) ?: GroovyPsi.typeOf(declaration)

    /** The value after `=`, of a variable declared alone. */
    val initializer: PsiElement?
        get() = node.findChildByType(G.T_ASSIGN)?.psi?.let { PsiTreeUtil.getNextSiblingOfType(it, GroovyElement::class.java) }

    val isField: Boolean
        get() = type == G.FIELD

    val isParameter: Boolean
        get() = type == G.PARAMETER

    override val modifierList: PsiElement?
        get() = super.modifierList ?: declaration?.children?.firstOrNull { it.isA(G.MODIFIER_LIST) }

    /** Where the name is visible: the closure, method or loop of a parameter, the catch clause, the block (or file) of a local. */
    private val container: PsiElement?
        get() {
            return when {
                isField -> containingFile.takeIf { isPrivate }
                isParameter && parent.isA(G.CATCH_CLAUSE) -> parent
                isParameter -> parent?.parent
                declaration == null -> parent
                else -> generateSequence(declaration?.parent) { it.parent }.firstOrNull { it.node.elementType !in SCOPE_HEADERS }
            }
        }

    private val declaration: PsiElement?
        get() = parent?.takeIf { it.isA(G.VARIABLE_DECLARATION) }

    override fun getUseScope(): SearchScope = localUseScope(container) ?: super.getUseScope()
}

/**
 * The Groovy tree: the nodes are generic ([GroovyElement]); declarations ([GroovyNamed]) and the nodes resolution reads (calls, closures,
 * references, types, imports, literals) get a class, chosen from the element type by [create].
 */
object GroovyPsi {
    val CLASSES: TokenSet = TokenSet.create(
        G.CLASS_TYPE_DEFINITION,
        G.INTERFACE_TYPE_DEFINITION,
        G.TRAIT_TYPE_DEFINITION,
        G.ENUM_TYPE_DEFINITION,
        G.RECORD_TYPE_DEFINITION,
        G.ANNOTATION_TYPE_DEFINITION,
    )
    val METHODS: TokenSet = TokenSet.create(G.METHOD, G.CONSTRUCTOR, G.ANNOTATION_METHOD)
    val VARIABLES: TokenSet = TokenSet.create(G.VARIABLE, G.FIELD, G.PARAMETER)
    val CALLS: TokenSet = TokenSet.create(G.METHOD_CALL_EXPRESSION, G.APPLICATION_EXPRESSION)
    val CLOSURES: TokenSet = TokenSet.create(G.CLOSURE, G.LAMBDA_EXPRESSION)
    val REFERENCES: TokenSet = TokenSet.create(G.REFERENCE_EXPRESSION, G.METHOD_REFERENCE_EXPRESSION)
    val ARGUMENT_LISTS: TokenSet = TokenSet.create(G.ARGUMENT_LIST, G.APPLICATION_ARGUMENT_LIST)
    val TYPE_ELEMENTS: TokenSet = TokenSet.create(
        G.CLASS_TYPE_ELEMENT,
        G.ARRAY_TYPE_ELEMENT,
        G.PRIMITIVE_TYPE_ELEMENT,
        G.DISJUNCTION_TYPE_ELEMENT,
    )
    val CLASS_BODIES: TokenSet = TokenSet.create(G.CLASS_BODY, G.ENUM_BODY)

    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            in CLASSES -> GroovyClass(node)
            in METHODS -> GroovyMethod(node)
            in VARIABLES -> GroovyVariable(node)
            G.ENUM_CONSTANT -> GroovyEnumConstant(node)
            in CALLS -> GroovyCall(node)
            in CLOSURES -> GroovyClosure(node)
            // `a.b` and `b` are both a REFERENCE_EXPRESSION: a qualified one starts with a node, its qualifier
            in REFERENCES -> if (node.firstChildNode is CompositeElement) GroovyMember(node) else GroovyNameRef(node)
            G.CODE_REFERENCE -> GroovyType(node)
            G.IMPORT -> GroovyImport(node)
            G.LITERAL -> GroovyLiteral(node)
            else -> GroovyElement(node)
        }
    }

    /** The parameters of a method or a closure, or the components of a record. */
    fun paramsOf(owner: PsiElement): List<GroovyVariable> {
        return owner
            .children
            .firstOrNull { it.isA(G.PARAMETER_LIST) }
            ?.children
            ?.filterIsInstance<GroovyVariable>()
            .orEmpty()
    }

    /** The type written in [owner] (a declaration, a method), as the reference to its class: `Foo` of `List<Foo>[]`. */
    fun typeOf(owner: PsiElement?): GroovyType? {
        val element = owner
            ?.children
            ?.firstOrNull { it.node.elementType in TYPE_ELEMENTS }
            ?: return null
        return referenceOf(element)
    }

    private fun referenceOf(typeElement: PsiElement): GroovyType? {
        return when (typeElement.node.elementType) {
            G.CLASS_TYPE_ELEMENT -> typeElement.children.firstNotNullOfOrNull { it as? GroovyType }
            G.ARRAY_TYPE_ELEMENT,
            G.DISJUNCTION_TYPE_ELEMENT -> {
                typeElement
                    .children
                    .firstOrNull { it.node.elementType in TYPE_ELEMENTS }
                    ?.let(::referenceOf)
            }
            else -> null
        }
    }
}

/** The label of `name: value`, when it is a plain name. */
internal fun entryLabel(entry: PsiElement): String? {
    return entry
        .children
        .firstOrNull { it.isA(G.ARGUMENT_LABEL) }
        ?.firstChild
        ?.takeIf { it.isA(G.IDENTIFIER) }
        ?.text
}

internal fun identifier(
    project: Project,
    name: String,
): PsiElement? {
    return PsiFileFactory
        .getInstance(project)
        .createFileFromText("name.groovy", GroovyFileType, name)
        .let(PsiTreeUtil::getDeepestFirst)
        .takeIf { it.node.elementType == G.IDENTIFIER && it.textLength == name.length }
}

/** The range of the content of a quoted token, without its delimiters. */
private fun contentRangeOf(text: String): TextRange {
    val quote = quoteLength(text)
    val end = maxOf(quote, text.length - quote)
    return TextRange(quote, end)
}

/** Length of the delimiter that opens a quoted token. */
private fun quoteLength(text: String): Int = QUOTES.firstOrNull(text::startsWith)?.length ?: 0

private fun unquote(text: String): String = contentRangeOf(text).substring(text)

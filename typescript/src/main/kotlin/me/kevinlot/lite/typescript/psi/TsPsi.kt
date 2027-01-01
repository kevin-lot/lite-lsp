package me.kevinlot.lite.typescript.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.util.TextRange
import com.intellij.psi.LiteralTextEscaper
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiReference
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.incorrectOperation
import me.kevinlot.lite.core.localUseScope
import me.kevinlot.lite.core.renameLeaf
import me.kevinlot.lite.typescript.TsFile
import me.kevinlot.lite.typescript.TsFileType
import me.kevinlot.lite.typescript.angular.AngularListedReference
import me.kevinlot.lite.typescript.angular.AngularMetadata
import me.kevinlot.lite.typescript.lexer.TsTokens as T
import me.kevinlot.lite.typescript.parser.TsElementTypes as E
import me.kevinlot.lite.typescript.resolve.TsInheritance
import me.kevinlot.lite.typescript.resolve.TsMemberKeyReference
import me.kevinlot.lite.typescript.resolve.TsModuleReference
import me.kevinlot.lite.typescript.resolve.TsModules
import me.kevinlot.lite.typescript.resolve.TsNameReference
import me.kevinlot.lite.typescript.resolve.TsOverrideReference
import me.kevinlot.lite.typescript.resolve.TsShorthandReference

open class TsElement(
    node: ASTNode,
) : ASTWrapperPsiElement(
    node,
) {
    private companion object {
        val MODIFIER_TOKENS = TokenSet.orSet(
            TokenSet.create(T.SOFT_KEYWORD),
            T.KEYWORD_SET,
        )
    }

    /** The expression after `=` (variables, parameters, properties, enum members). */
    val initializer: PsiElement?
        get() {
            return node
                .getChildren(null)
                .dropWhile { it.elementType != T.EQ }
                .firstNotNullOfOrNull { it.psi as? TsElement }
        }

    val parameters: List<TsNamedDecl>
        get() {
            return child(E.PARAMETER_LIST)
                ?.children
                ?.filterIsInstance<TsNamedDecl>()
                .orEmpty()
        }

    val type: IElementType
        get() {
            return node.elementType
        }

    val typeNode: PsiElement?
        get() {
            return child(E.TYPE_ANNOTATION)?.let { a -> a.children.firstOrNull { it.node.elementType in E.TYPES } }
        }

    val typeParameters: List<TsNamedDecl>
        get() {
            return child(E.TYPE_PARAMETER_LIST)
                ?.children
                ?.filterIsInstance<TsNamedDecl>()
                .orEmpty()
        }

    fun child(t: IElementType): PsiElement? {
        return node
            .findChildByType(t)
            ?.psi
    }

    /** Contextual or reserved modifier among the direct tokens (`export`, `static`, `private`…). */
    fun hasModifier(text: String): Boolean {
        return node
            .getChildren(MODIFIER_TOKENS)
            .any { it.text == text }
    }

    fun hasToken(t: IElementType): Boolean {
        return node.findChildByType(t) != null
    }
}

/** Every declaration with a name: its name is its first identifier-like direct token. */
open class TsNamedDecl(
    node: ASTNode,
) : TsElement(
    node,
), PsiNameIdentifierOwner {
    companion object {
        val NAME_TOKENS = TokenSet.create(
            T.IDENTIFIER,
            T.STRING,
            T.NUMBER,
            T.PRIVATE_NAME,
        )
        val MEMBERS = TokenSet.create(E.PROPERTY, E.METHOD)
        private val PARAMETER_PROPERTY = listOf(
            "override",
            "private",
            "protected",
            "public",
            "readonly",
        )

        fun unquote(s: String): String {
            return if (s.length >= 2 && (s[0] == '"' || s[0] == '\'')) s.substring(1, s.length - 1) else s
        }
    }

    val isDefault: Boolean
        get() {
            return hasModifier("default")
        }

    val isExported: Boolean
        get() {
            return hasModifier("export")
        }

    /** A parameter that a call can leave out. */
    val isOptional: Boolean
        get() {
            return hasToken(T.QUEST) || hasToken(T.EQ) || isRest
        }

    /** `constructor(private readonly x: T)`: the parameter declares a property of the class. */
    val isParameterProperty: Boolean
        get() {
            return type == E.PARAMETER
                && PARAMETER_PROPERTY.any(::hasModifier)
                && (parent?.parent as? TsFunction)?.isConstructor == true
        }

    /** `...args` */
    val isRest: Boolean
        get() {
            return hasToken(T.ELLIPSIS)
        }

    val isStatic: Boolean
        get() {
            return hasModifier("static")
        }

    override fun getName(): String? {
        return nameIdentifier?.let { unquote(it.text) }
    }

    override fun getNameIdentifier(): PsiElement? {
        return node
            .findChildByType(NAME_TOKENS)
            ?.psi
    }

    override fun getReference(): PsiReference? {
        return TsOverrideReference(this).takeIf { TsInheritance.overridden(this).isNotEmpty() }
    }

    override fun getTextOffset(): Int {
        return nameIdentifier?.textOffset ?: super.getTextOffset()
    }

    /**
     * Locals are searched in their function/block, private members in their class, type parameters in their owner,
     * non-exported top-level declarations of a module in their file.
     */
    override fun getUseScope(): SearchScope {
        val isMember = type in MEMBERS || isParameterProperty
        val local = when {
            type == E.TYPE_PARAMETER -> parent?.parent
            isMember && (hasModifier("private") || nameIdentifier?.node?.elementType == T.PRIVATE_NAME) -> {
                PsiTreeUtil.findFirstParent(
                    this,
                    true,
                ) { it.node?.elementType in E.CLASSES }
            }
            isMember || type == E.ENUM_MEMBER -> null
            type == E.PARAMETER -> {
                PsiTreeUtil.findFirstParent(
                    this,
                    true,
                ) { it.node?.elementType in E.FUNCTIONS || it.node?.elementType == E.CATCH_CLAUSE }
            }
            else -> {
                PsiTreeUtil.findFirstParent(
                    this,
                    true,
                ) {
                    it.node?.elementType in E.FUNCTIONS || it.node?.elementType == E.STATIC_BLOCK
                } ?: (containingFile as? TsFile)?.takeIf { isTopLevelPrivate(it) }
            }
        }
        return localUseScope(local) ?: super.getUseScope()
    }

    override fun setName(name: String): PsiElement {
        val id = nameIdentifier ?: incorrectOperation("No name")
        when (id.node.elementType) {
            T.IDENTIFIER -> id.renameLeaf(name)
            // The imports of `declare module 'x'` keep their text, so the module does too
            T.STRING -> if (type != E.AMBIENT_MODULE) id.renameLeaf(name, TextRange(1, id.textLength - 1))
        }
        return this
    }

    private fun isTopLevelPrivate(file: TsFile): Boolean {
        if (isExported || file.isDeclarationFile) return false
        val statement = if (type == E.VARIABLE || type == E.BINDING) {
            PsiTreeUtil.findFirstParent(
                this,
            ) { it.node?.elementType == E.VAR_STATEMENT }
        } else {
            this
        }
        if (statement?.parent != file) return false
        if ((statement as? TsElement)?.hasModifier("export") == true) return false
        return TsModules.isModule(file)
    }
}

/** class, interface (members in CLASS_BODY / OBJECT_TYPE). */
class TsClass(
    node: ASTNode,
) : TsNamedDecl(
    node,
) {
    val body: PsiElement?
        get() {
            return child(E.CLASS_BODY) ?: child(E.OBJECT_TYPE)
        }

    val extendsClause: PsiElement?
        get() {
            return child(E.EXTENDS_CLAUSE)
        }

    val isInterface: Boolean
        get() {
            return type == E.INTERFACE_DECLARATION
        }

    val members: List<PsiElement>
        get() {
            return body
                ?.children
                ?.filter { it is TsElement }
                .orEmpty()
        }
}

/** function, method, arrow, function expression. */
class TsFunction(
    node: ASTNode,
) : TsNamedDecl(
    node,
) {
    /** Block body, or the expression of a concise arrow. */
    val body: PsiElement?
        get() {
            val block = child(E.BLOCK)
            if (block != null || type != E.ARROW_FUNCTION) return block
            return node
                .lastChildNode
                ?.psi
                ?.takeIf {
                    it is TsElement
                        && it.node.elementType != E.TYPE_ANNOTATION
                        && it.node.elementType != E.PARAMETER_LIST
                }
        }

    val isConstructor: Boolean
        get() {
            return type == E.METHOD && name == "constructor"
        }

    val isGetter: Boolean
        get() {
            return hasModifier("get")
        }

    val returnType: PsiElement?
        get() {
            return typeNode
        }
}

/** `"./path"` after `from`, in `import("…")`, `require("…")`: navigates to the module file. */
class TsModuleSpecifier(
    node: ASTNode,
) : TsElement(
    node,
) {
    val path: ModuleSpecifier
        get() {
            return ModuleSpecifier(TsNamedDecl.unquote(text))
        }

    override fun getReference(): PsiReference {
        return TsModuleReference(this)
    }
}

/** `{ key: local }` in a destructuring pattern: `key` is a member of the destructured value. */
class TsPropertyKey(
    node: ASTNode,
) : TsElement(
    node,
) {
    override fun getReference(): PsiReference? {
        return firstChild
            ?.takeIf { it.node.elementType == T.IDENTIFIER }
            ?.let { TsMemberKeyReference(this) }
    }
}

/** A name in an expression or a type, possibly qualified: `a.b.c` is REF(REF(REF(a).b).c). */
class TsReferenceExpr(
    node: ASTNode,
) : TsElement(
    node,
) {
    companion object {
        /** The names of the type language's own types: keywords where a type is named, never references. */
        val BUILTIN_TYPES = setOf(
            "string",
            "number",
            "boolean",
            "bigint",
            "symbol",
            "object",
            "any",
            "unknown",
            "never",
            "undefined",
            "void",
        )

        private val REF_NAMES = TokenSet.create(T.IDENTIFIER, T.PRIVATE_NAME)
    }

    val nameElement: PsiElement?
        get() {
            return node
                .getChildren(REF_NAMES)
                .lastOrNull()
                ?.psi
        }

    val qualifier: PsiElement?
        get() {
            return if (hasToken(T.DOT) || hasToken(T.QUEST_DOT)) firstChild?.takeIf { it is TsElement } else null
        }

    val referencedName: String?
        get() {
            return nameElement?.text
        }

    override fun getReference(): PsiReference? {
        val name = referencedName ?: return null
        if (qualifier == null) {
            // `<div>`: an intrinsic element, not a name in scope
            if (parent?.node?.elementType == E.JSX_ELEMENT && name.first().isLowerCase()) return null
            // `string`, `undefined`…: keywords of the type language
            val isBuiltinType = name in BUILTIN_TYPES && parent?.node?.elementType == E.TYPE_REFERENCE
            if (isBuiltinType || name == "undefined") return null
        }
        return TsNameReference(this)
    }

    /** Navigation lands on the name (`exports.helper = …`, `this.count = …` are declarations too). */
    override fun getTextOffset(): Int {
        return nameElement?.textOffset ?: super.getTextOffset()
    }
}

/** `{ x }` in an object literal: declares property `x` and refers to the variable `x`. */
class TsShorthandProperty(
    node: ASTNode,
) : TsNamedDecl(
    node,
) {
    override fun getReference(): PsiReference? {
        return nameIdentifier?.let { TsShorthandReference(this) }
    }

    /** The property takes [name], and its value keeps the name of the variable: `{ y: x }`. */
    override fun setName(name: String): PsiElement {
        return written(
            property = name,
            variable = this.name.orEmpty(),
        )
    }

    /** The same property in its long form, with the default value of a pattern: `({ x: y = 1 } = o)`. */
    fun written(
        property: String,
        variable: String,
    ): PsiElement {
        val default = text.drop(nameIdentifier?.textLength ?: 0)
        val dummy = PsiFileFactory
            .getInstance(project)
            .createFileFromText(
                "dummy.ts",
                TsFileType,
                "({ $property: $variable$default })",
            )
        val long = PsiTreeUtil
            .findChildrenOfType(dummy, TsNamedDecl::class.java)
            .firstOrNull { it.type == E.PROPERTY_ASSIGNMENT }
            ?: incorrectOperation(property)
        return replace(long)
    }
}

/** `import { a as b }` / `export { a as b }`: the name bound (or exported) is the alias, else the name. */
class TsSpecifier(
    node: ASTNode,
) : TsNamedDecl(
    node,
) {
    private companion object {
        val SOFT_KEYWORDS = TokenSet.create(T.SOFT_KEYWORD)
    }

    /** The original name (in the other module for imports, in this one for local exports). */
    val ref: TsReferenceExpr?
        get() {
            return children.firstOrNull { it is TsReferenceExpr } as? TsReferenceExpr
        }

    val sourceName: String?
        get() {
            return ref?.referencedName ?: node.findChildByType(T.STRING)?.text?.let(::unquote)
        }

    private val alias: PsiElement?
        get() {
            val asToken = node
                .getChildren(SOFT_KEYWORDS)
                .firstOrNull { it.text == "as" }
                ?: return null
            var n = asToken.treeNext
            while (n != null && (n.elementType == T.WHITE_SPACE || n.elementType in T.COMMENTS)) n = n.treeNext
            return n?.psi
        }

    override fun getNameIdentifier(): PsiElement? {
        return alias ?: ref?.nameElement ?: node.findChildByType(T.STRING)?.psi
    }
}

/** A literal; a string without `${…}` can hold another language (an Angular template). */
class TsStringLiteral(
    node: ASTNode,
) : TsElement(
    node,
), PsiLanguageInjectionHost {
    private companion object {
        val HOSTS = TokenSet.create(T.STRING, T.TEMPLATE_FULL)
    }

    override fun createLiteralTextEscaper(): LiteralTextEscaper<TsStringLiteral> {
        return LiteralTextEscaper.createSimple(this)
    }

    /** A string of `inputs: […]` in an Angular decorator names a member. */
    override fun getReference(): PsiReference? {
        return AngularMetadata
            .listed(this)
            ?.let { (member, range) -> AngularListedReference(this, range, member) }
    }

    override fun isValidHost(): Boolean {
        return node.firstChildNode == node.lastChildNode && node.firstChildNode?.elementType in HOSTS
    }

    override fun updateText(text: String): PsiLanguageInjectionHost {
        (node.firstChildNode as LeafElement).replaceWithText(text)
        return this
    }
}

object TsPsiFactoryImpl {
    fun create(node: ASTNode): PsiElement {
        return when (node.elementType) {
            E.CLASS_DECLARATION,
            E.CLASS_EXPRESSION,
            E.INTERFACE_DECLARATION -> TsClass(node)
            E.FUNCTION_DECLARATION,
            E.FUNCTION_EXPRESSION,
            E.ARROW_FUNCTION,
            E.METHOD -> TsFunction(node)
            E.IMPORT_SPECIFIER,
            E.EXPORT_SPECIFIER -> TsSpecifier(node)
            E.LITERAL,
            E.TEMPLATE_EXPRESSION -> TsStringLiteral(node)
            E.MODULE_SPECIFIER -> TsModuleSpecifier(node)
            E.PROPERTY_KEY -> TsPropertyKey(node)
            E.REFERENCE -> TsReferenceExpr(node)
            E.SHORTHAND_PROPERTY -> TsShorthandProperty(node)
            E.VARIABLE,
            E.BINDING,
            E.PARAMETER,
            E.TYPE_PARAMETER,
            E.PROPERTY,
            E.PROPERTY_ASSIGNMENT,
            E.TYPE_ALIAS,
            E.ENUM_DECLARATION,
            E.ENUM_MEMBER,
            E.NAMESPACE_DECLARATION,
            E.AMBIENT_MODULE,
            E.IMPORT_DEFAULT,
            E.IMPORT_NAMESPACE,
            E.IMPORT_EQUALS,
            E.EXPORT_STAR -> TsNamedDecl(node)
            else -> TsElement(node)
        }
    }
}

package me.kevinlot.lite.typescript.ide

import com.intellij.lang.BracePair
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteCStyleCommenter
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.core.color
import me.kevinlot.lite.typescript.TsFile
import me.kevinlot.lite.typescript.TsLanguage
import me.kevinlot.lite.typescript.lexer.TsLexer
import me.kevinlot.lite.typescript.lexer.TsTokens as T
import me.kevinlot.lite.typescript.parser.TsElementTypes as E
import me.kevinlot.lite.typescript.psi.TsElement
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import me.kevinlot.lite.typescript.psi.TsReferenceExpr
import me.kevinlot.lite.typescript.psi.TsSpecifier
import me.kevinlot.lite.typescript.resolve.TsInheritance

open class TsNamesValidator : LiteNamesValidator(
    T.KEYWORDS.keys,
) {
    override fun isIdentifier(
        name: String,
        project: Project?,
    ): Boolean {
        if (super.isIdentifier(name, project)) return true
        return name.isNotEmpty()
            && name.all { it == '$' || it == '_' || it.isLetterOrDigit() }
            && !name[0].isDigit()
            && name !in T.KEYWORDS
    }
}

class TsBraceMatcher : LiteBraceMatcher(
    BracePair(T.LBRACE, T.RBRACE, true),
    BracePair(T.LBRACKET, T.RBRACKET, false),
    BracePair(T.LPAR, T.RPAR, false),
)

class TsCommenter : LiteCStyleCommenter()

class TsFindUsagesProvider : LiteFindUsagesProvider(
    { TsLexer() },
    TokenSet.create(T.IDENTIFIER, T.PRIVATE_NAME),
    T.COMMENTS,
    T.STRINGS,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is TsNamedDecl && element !is TsSpecifier
    }

    override fun kindOf(element: PsiElement): String {
        return when (element.node.elementType) {
            E.CLASS_DECLARATION,
            E.CLASS_EXPRESSION -> "class"
            E.ENUM_DECLARATION -> "enum"
            E.ENUM_MEMBER -> "enum member"
            E.FUNCTION_DECLARATION,
            E.FUNCTION_EXPRESSION -> "function"
            E.INTERFACE_DECLARATION -> "interface"
            E.METHOD -> "method"
            E.NAMESPACE_DECLARATION,
            E.AMBIENT_MODULE -> "namespace"
            E.PARAMETER -> "parameter"
            E.PROPERTY,
            E.PROPERTY_ASSIGNMENT,
            E.SHORTHAND_PROPERTY -> "property"
            E.TYPE_ALIAS -> "type"
            E.TYPE_PARAMETER -> "type parameter"
            else -> "variable"
        }
    }
}

/**
 * Structural coloring: contextual keywords, declarations, calls, JSX, types (type parameters and the file's interfaces
 * told apart). No resolve, cheap.
 */
class TsHighlightingAnnotator : Annotator {
    private companion object {
        val DECLARATION_COLORS = mapOf<IElementType, TextAttributesKey>(
            E.CLASS_DECLARATION to TsColors.CLASS,
            E.CLASS_EXPRESSION to TsColors.CLASS,
            E.ENUM_DECLARATION to TsColors.CLASS,
            E.TYPE_ALIAS to TsColors.CLASS,
            E.NAMESPACE_DECLARATION to TsColors.CLASS,
            E.INTERFACE_DECLARATION to TsColors.INTERFACE,
            E.TYPE_PARAMETER to TsColors.TYPE_PARAMETER,
            E.FUNCTION_DECLARATION to TsColors.FUNCTION_DECL,
            E.FUNCTION_EXPRESSION to TsColors.FUNCTION_DECL,
            E.METHOD to TsColors.METHOD_DECL,
            E.PROPERTY to TsColors.PROPERTY,
            E.PARAMETER to TsColors.PARAMETER,
        )
        val PRIMITIVE_TYPES = TsReferenceExpr.BUILTIN_TYPES - "void"
    }

    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        val t = element.node.elementType
        when {
            // A host language (QML) reusing these tokens colors its own keywords.
            t == T.SOFT_KEYWORD -> if (element.parent?.language?.isKindOf(TsLanguage) != false) holder.color(
                element,
                TsColors.KEYWORD,
            )
            t in DECLARATION_COLORS -> {
                val color = DECLARATION_COLORS.getValue(t)
                holder.color(
                    (element as TsNamedDecl).nameIdentifier,
                    color,
                )
            }
            t == E.DECORATOR -> holder.color(element, TsColors.DECORATOR)
            t == E.JSX_ATTRIBUTE -> holder.color(
                element.firstChild,
                TsColors.JSX_ATTRIBUTE,
            )
            element is TsReferenceExpr -> reference(element, holder)
        }
    }

    /**
     * The interfaces [file] declares (not those it imports: no resolve), but a name also declared as a class stays a
     * class.
     */
    private fun interfaces(file: PsiFile): Set<String> {
        return CachedValuesManager.getCachedValue(
            file,
        ) {
            val declared = PsiTreeUtil.findChildrenOfType(file, TsNamedDecl::class.java)
            val classes = declared
                .filter { it.node.elementType == E.CLASS_DECLARATION }
                .mapNotNull { it.name }
                .toSet()
            val interfaces = declared
                .filter { it.node.elementType == E.INTERFACE_DECLARATION }
                .mapNotNull { it.name }
                .toSet() - classes
            CachedValueProvider.Result.create(interfaces, file)
        }
    }

    /**
     * [name] is a type parameter of a declaration around [ref] (`class Box<T>`, `function f<T>`, `type Pair<A, B>`).
     */
    private fun isTypeParameter(
        ref: PsiElement,
        name: String,
    ): Boolean {
        return generateSequence(ref.parent) { it.parent }
            .takeWhile { it !is PsiFile }
            .any { scope -> (scope as? TsElement)?.typeParameters?.any { it.name == name } == true }
    }

    private fun reference(
        ref: TsReferenceExpr,
        holder: AnnotationHolder,
    ) {
        val parent = ref.parent?.node?.elementType
        val name = ref.referencedName ?: return
        when {
            parent == E.TYPE_REFERENCE && name in PRIMITIVE_TYPES -> holder.color(ref.nameElement, TsColors.KEYWORD)
            parent == E.TYPE_REFERENCE && ref.qualifier == null && isTypeParameter(ref, name) ->
                holder.color(ref.nameElement, TsColors.TYPE_PARAMETER)
            parent == E.TYPE_REFERENCE && ref.qualifier == null && name in interfaces(ref.containingFile) ->
                holder.color(ref.nameElement, TsColors.INTERFACE)
            parent == E.TYPE_REFERENCE -> holder.color(ref.nameElement, TsColors.CLASS)
            parent == E.JSX_ELEMENT && (name.first().isUpperCase() || ref.qualifier != null) -> {
                holder.color(ref.nameElement, TsColors.CLASS)
            }
            parent == E.JSX_ELEMENT -> holder.color(ref.nameElement, TsColors.JSX_TAG)
            parent == E.CALL_EXPRESSION && ref.parent.firstChild == ref -> holder.color(
                ref.nameElement,
                TsColors.FUNCTION_CALL,
            )
            parent == E.NEW_EXPRESSION -> holder.color(ref.nameElement, TsColors.CLASS)
        }
    }
}

class TsRefactoringSupportProvider : LiteRefactoringSupport(
    hierarchy = TsInheritance,
    local = { it is TsNamedDecl && it.useScope is LocalSearchScope },
    member = { it is TsNamedDecl },
)

class TsSyntaxHighlighter(
    private val jsx: Boolean,
) : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer {
        return TsLexer(jsx)
    }

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        val color = when (t) {
            in T.KEYWORD_SET -> TsColors.KEYWORD
            T.NUMBER -> TsColors.NUMBER
            in T.STRINGS -> TsColors.STRING
            T.REGEX -> TsColors.REGEX
            T.LINE_COMMENT -> TsColors.LINE_COMMENT
            T.BLOCK_COMMENT -> TsColors.BLOCK_COMMENT
            T.DOC_COMMENT -> TsColors.DOC_COMMENT
            T.LBRACE,
            T.RBRACE -> TsColors.BRACES
            T.LBRACKET,
            T.RBRACKET -> TsColors.BRACKETS
            T.LPAR,
            T.RPAR -> TsColors.PARENTHESES
            T.COMMA -> TsColors.COMMA
            T.SEMICOLON -> TsColors.SEMICOLON
            T.DOT -> TsColors.DOT
            in T.OPERATORS -> TsColors.OPERATOR
            else -> null
        }
        return pack(color)
    }
}

class TsSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(
        project: Project?,
        virtualFile: VirtualFile?,
    ): SyntaxHighlighter {
        val jsx = TsFile.hasJsx(virtualFile?.name)
        return TsSyntaxHighlighter(jsx)
    }
}

object TsColors : LiteColors(
    "TS",
) {
    val KEYWORD = key("KEYWORD", C.KEYWORD)
    val NUMBER = key("NUMBER", C.NUMBER)
    val STRING = key("STRING", C.STRING)
    val REGEX = key("REGEX", C.VALID_STRING_ESCAPE)
    val LINE_COMMENT = key("LINE_COMMENT", C.LINE_COMMENT)
    val BLOCK_COMMENT = key("BLOCK_COMMENT", C.BLOCK_COMMENT)
    val DOC_COMMENT = key("DOC_COMMENT", C.DOC_COMMENT)
    val OPERATOR = key("OPERATOR", C.OPERATION_SIGN)
    val BRACES = key("BRACES", C.BRACES)
    val BRACKETS = key("BRACKETS", C.BRACKETS)
    val PARENTHESES = key("PARENTHESES", C.PARENTHESES)
    val COMMA = key("COMMA", C.COMMA)
    val SEMICOLON = key("SEMICOLON", C.SEMICOLON)
    val DOT = key("DOT", C.DOT)
    val CLASS = key("CLASS", C.CLASS_NAME)
    val INTERFACE = key("INTERFACE", C.INTERFACE_NAME)
    val TYPE_PARAMETER = key("TYPE_PARAMETER", C.CLASS_REFERENCE)
    val FUNCTION_DECL = key("FUNCTION_DECL", C.FUNCTION_DECLARATION)
    val FUNCTION_CALL = key("FUNCTION_CALL", C.FUNCTION_CALL)
    val METHOD_DECL = key("METHOD_DECL", C.INSTANCE_METHOD)
    val PROPERTY = key("PROPERTY", C.INSTANCE_FIELD)
    val PARAMETER = key("PARAMETER", C.PARAMETER)
    val DECORATOR = key("DECORATOR", C.METADATA)
    val JSX_TAG = key("JSX_TAG", C.MARKUP_TAG)
    val JSX_ATTRIBUTE = key("JSX_ATTRIBUTE", C.MARKUP_ATTRIBUTE)
}

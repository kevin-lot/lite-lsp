package me.kevinlot.lite.dart

import com.intellij.lang.BracePair
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteCStyleCommenter
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.core.color
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.DartElementTypes as E
import me.kevinlot.lite.dart.DartTokens as T

class DartBraceMatcher : LiteBraceMatcher(
    BracePair(T.LBRACE, T.RBRACE, true),
    BracePair(T.LPAREN, T.RPAREN, false),
    BracePair(T.LBRACK, T.RBRACK, false),
)

class DartCommenter : LiteCStyleCommenter()

class DartFindUsagesProvider : LiteFindUsagesProvider(
    ::DartLexer,
    TokenSet.create(T.IDENT),
    T.COMMENTS,
    T.STRINGS,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is DartName
    }

    override fun kindOf(element: PsiElement): String {
        return when ((element as? DartName)?.declaration?.elementType) {
            E.CLASS_DEFINITION -> "class"
            E.ENUM_CONSTANT_DECLARATION -> "enum value"
            E.ENUM_DEFINITION -> "enum"
            E.EXTENSION_DECLARATION -> "extension"
            E.EXTENSION_TYPE_DECLARATION -> "extension type"
            E.FACTORY_CONSTRUCTOR_DECLARATION,
            E.NAMED_CONSTRUCTOR_DECLARATION -> "constructor"
            E.FUNCTION_DECLARATION -> "function"
            E.FUNCTION_TYPE_ALIAS -> "typedef"
            E.GETTER_DECLARATION -> "getter"
            E.IMPORT_STATEMENT -> "import prefix"
            E.METHOD_DECLARATION -> "method"
            E.MIXIN_DECLARATION -> "mixin"
            E.RECORD_FIELD,
            E.RECORD_TYPE_NAMED_FIELD -> "record field"
            E.SETTER_DECLARATION -> "setter"
            E.SIMPLE_FORMAL_PARAMETER,
            E.FUNCTION_FORMAL_PARAMETER -> "parameter"
            E.TYPE_PARAMETER -> "type parameter"
            else -> "variable"
        }
    }
}

/**
 * Structure only (no resolve): declarations, called names, types and constructor calls, members after a dot,
 * annotations, and the keywords Dart also accepts as names.
 */
class DartHighlightingAnnotator : Annotator {
    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when {
            element is DartName -> declarationColor(element)?.let { holder.color(element, it) }
            element is DartRef && element.isName -> referenceColor(element)?.let { holder.color(element, it) }
            element.elementType in T.SOFT_KEYWORD_SET -> holder.color(element, DartColors.KEYWORD)
            element.isA(T.AT) && element.parent.isA(E.METADATA) -> holder.color(element, DartColors.ANNOTATION)
        }
    }

    private fun declarationColor(name: DartName): TextAttributesKey? {
        return when (name.declaration.elementType) {
            in DartResolver.CLASSES,
            E.EXTENSION_DECLARATION,
            E.FUNCTION_TYPE_ALIAS,
            E.TYPE_PARAMETER -> DartColors.CLASS
            E.ENUM_CONSTANT_DECLARATION -> DartColors.CONSTANT
            in DartResolver.FUNCTIONS -> DartColors.FUNCTION_DECL
            E.SIMPLE_FORMAL_PARAMETER,
            E.FUNCTION_FORMAL_PARAMETER -> DartColors.PARAMETER
            E.VAR_ACCESS_DECLARATION,
            E.VAR_DECLARATION_LIST_PART -> DartColors.FIELD.takeIf { !name.isLocal }
            else -> null
        }
    }

    /** `Text`, `_BadgeState`, `T`: an upper-case initial (after `_`), not a constant written `MAX_SIZE`. */
    private fun isTypeName(name: String): Boolean {
        val bare = name.trimStart('_')
        return bare.firstOrNull()?.isUpperCase() == true && (bare.length == 1 || bare.any { it.isLowerCase() })
    }

    /**
     * A qualified name nests: `a.b.c` is a reference holding the reference `a.b`, a dot and `c`. Without resolve, a
     * name written like a type (`Text`, `T`) is one: a constructor call, a static access (`Colors.blue`).
     */
    private fun referenceColor(ref: DartRef): TextAttributesKey? {
        val top = ref.outermost
        val owner = top.parent
        val afterDot = ref.parent.isA(E.REFERENCE_EXPRESSION) && ref.parent.lastChild == ref
        val tail = ref == top || (ref.parent == top && afterDot)
        return when {
            ref.isA(E.ARGUMENT_NAME) -> DartColors.PARAMETER
            owner.isA(E.METADATA) -> DartColors.ANNOTATION
            // a type: `int`, `Widget`, `m.Widget` (import prefix), `EdgeInsets.all` (a named constructor)
            owner.isA(E.SIMPLE_TYPE) -> {
                when {
                    ref == top || isTypeName(ref.text) -> DartColors.TYPE
                    afterDot -> DartColors.FUNCTION_CALL
                    else -> null
                }
            }
            isTypeName(ref.text) -> DartColors.TYPE
            owner.isA(E.CALL_EXPRESSION) && owner.firstChild == top && tail -> DartColors.FUNCTION_CALL
            afterDot -> DartColors.FIELD
            else -> null
        }
    }
}

/** A Dart name has only ASCII letters, digits, `_` and `$`. */
class DartNamesValidator : LiteNamesValidator(
    T.KEYWORDS.keys,
) {
    private companion object {
        val NAME = Regex("""[A-Za-z_$][\w$]*""")
    }

    override fun isIdentifier(
        name: String,
        project: Project?,
    ): Boolean {
        return NAME.matches(name) && name !in T.KEYWORDS
    }
}

class DartRefactoringSupportProvider : LiteRefactoringSupport(
    hierarchy = DartInheritance,
    local = { it is DartName && it.useScope is LocalSearchScope },
    member = { it is DartName },
)

/**
 * The constructors of a class bear its name: they are renamed with it. The label of a record literal renames the field
 * of its type.
 */
class DartRenameProcessor : RenamePsiElementProcessor() {
    override fun canProcessElement(element: PsiElement): Boolean {
        return element is DartName
            && (element.declaration.elementType in DartResolver.CLASSES || element.declaration.isA(E.RECORD_FIELD))
    }

    override fun prepareRenaming(
        element: PsiElement,
        newName: String,
        allRenames: MutableMap<PsiElement, String>,
        scope: SearchScope,
    ) {
        val owner = (element as? DartName)?.declaration ?: return
        DartResolver
            .classMembers(owner)
            .filter {
                it.isA(E.METHOD_DECLARATION)
                    || it.isA(E.NAMED_CONSTRUCTOR_DECLARATION)
                    || it.isA(E.FACTORY_CONSTRUCTOR_DECLARATION)
            }
            .mapNotNull { it.child(E.COMPONENT_NAME) }
            .filter { it.text == element.text }
            .forEach { allRenames[it] = newName }
    }

    override fun substituteElementToRename(
        element: PsiElement,
        editor: Editor?,
    ): PsiElement {
        return (element as? DartName)
            ?.reference
            ?.resolve()
            ?: element
    }
}

class DartSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer {
        return DartLexer()
    }

    override fun getTokenHighlights(type: IElementType): Array<TextAttributesKey> {
        val key = when (type) {
            in T.KEYWORD_SET -> DartColors.KEYWORD
            T.LINE_COMMENT -> DartColors.LINE_COMMENT
            T.BLOCK_COMMENT -> DartColors.BLOCK_COMMENT
            T.DOC_COMMENT -> DartColors.DOC_COMMENT
            in T.STRINGS -> DartColors.STRING
            T.DOLLAR -> DartColors.TEMPLATE
            T.NUMBER -> DartColors.NUMBER
            T.LBRACE,
            T.RBRACE -> DartColors.BRACES
            T.LPAREN,
            T.RPAREN -> DartColors.PARENS
            T.LBRACK,
            T.RBRACK -> DartColors.BRACKETS
            in T.OPERATOR_SET -> DartColors.OPERATOR
            else -> null
        }
        return pack(key)
    }
}

class DartSyntaxHighlighterFactory : LiteHighlighterFactory(
    ::DartSyntaxHighlighter,
)

object DartColors : LiteColors(
    "DART",
) {
    val ANNOTATION = key("ANNOTATION", C.METADATA)
    val BLOCK_COMMENT = key("BLOCK_COMMENT", C.BLOCK_COMMENT)
    val BRACES = key("BRACES", C.BRACES)
    val BRACKETS = key("BRACKETS", C.BRACKETS)
    val CLASS = key("CLASS", C.CLASS_NAME)
    val CONSTANT = key("CONSTANT", C.CONSTANT)
    val DOC_COMMENT = key("DOC_COMMENT", C.DOC_COMMENT)
    val FIELD = key("FIELD", C.INSTANCE_FIELD)
    val FUNCTION_CALL = key("FUNCTION_CALL", C.FUNCTION_CALL)
    val FUNCTION_DECL = key("FUNCTION_DECL", C.FUNCTION_DECLARATION)
    val KEYWORD = key("KEYWORD", C.KEYWORD)
    val LINE_COMMENT = key("LINE_COMMENT", C.LINE_COMMENT)
    val NUMBER = key("NUMBER", C.NUMBER)
    val OPERATOR = key("OPERATOR", C.OPERATION_SIGN)
    val PARAMETER = key("PARAMETER", C.PARAMETER)
    val PARENS = key("PARENS", C.PARENTHESES)
    val STRING = key("STRING", C.STRING)
    val TEMPLATE = key("TEMPLATE", C.VALID_STRING_ESCAPE)
    val TYPE = key("TYPE", C.CLASS_REFERENCE)
}

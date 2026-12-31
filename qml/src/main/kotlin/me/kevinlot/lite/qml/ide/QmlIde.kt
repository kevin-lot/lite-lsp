package me.kevinlot.lite.qml.ide

import com.intellij.lang.BracePair
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.psi.PsiElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteCStyleCommenter
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.core.color
import me.kevinlot.lite.qml.parser.QmlElementTypes as Q
import me.kevinlot.lite.qml.psi.QmlElement
import me.kevinlot.lite.qml.psi.QmlNamed
import me.kevinlot.lite.qml.psi.QmlPropertyRef
import me.kevinlot.lite.qml.psi.QmlTypeRef
import me.kevinlot.lite.qml.resolve.QmlResolver
import me.kevinlot.lite.typescript.ide.TsNamesValidator
import me.kevinlot.lite.typescript.ide.TsSyntaxHighlighter
import me.kevinlot.lite.typescript.lexer.TsLexer
import me.kevinlot.lite.typescript.lexer.TsTokens as T

class QmlBraceMatcher : LiteBraceMatcher(
    BracePair(T.LBRACE, T.RBRACE, true),
    BracePair(T.LBRACKET, T.RBRACKET, false),
    BracePair(T.LPAR, T.RPAR, false),
)

class QmlCommenter : LiteCStyleCommenter()

class QmlFindUsagesProvider : LiteFindUsagesProvider(
    { TsLexer(jsx = false) },
    TokenSet.create(T.IDENTIFIER),
    T.COMMENTS,
    T.STRINGS,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is QmlNamed
    }

    override fun kindOf(element: PsiElement): String {
        return when ((element as? QmlNamed)?.type) {
            Q.ENUM -> "enum"
            Q.ENUM_MEMBER -> "enum value"
            Q.ID -> "id"
            Q.INLINE_COMPONENT -> "component"
            Q.SIGNAL -> "signal"
            Q.SIGNAL_PARAMETER -> "parameter"
            else -> "property"
        }
    }
}

/** Structural coloring, no resolve. */
class QmlHighlightingAnnotator : Annotator {
    private companion object {
        val SOFT_KEYWORDS = TokenSet.create(T.SOFT_KEYWORD)
    }

    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        // The keywords are JavaScript tokens: annotators of this language are not called on them.
        if (element is QmlElement) element.node.getChildren(SOFT_KEYWORDS).forEach { holder.color(
            it.psi,
            QmlColors.KEYWORD,
        ) }
        when {
            element is QmlTypeRef -> holder.color(element, QmlColors.TYPE)
            element is QmlNamed -> {
                val color = when (element.type) {
                    Q.ID -> QmlColors.ID
                    Q.INLINE_COMPONENT,
                    Q.ENUM -> QmlColors.TYPE
                    Q.SIGNAL -> QmlColors.SIGNAL
                    else -> QmlColors.PROPERTY
                }
                holder.color(element.nameIdentifier, color)
            }
            element is QmlPropertyRef -> {
                val name = element.referencedName ?: return
                val attached = element.qualifier == null
                    && name.first().isUpperCase()
                    && element.parent is QmlPropertyRef
                val color = when {
                    QmlResolver.isHandler(name) -> QmlColors.HANDLER
                    attached -> QmlColors.TYPE
                    else -> QmlColors.PROPERTY
                }
                holder.color(element.nameElement, color)
            }
            element.node.elementType == Q.MODULE_URI -> holder.color(element, QmlColors.MODULE)
        }
    }
}

class QmlNamesValidator : TsNamesValidator()

class QmlRefactoringSupportProvider : LiteRefactoringSupport(
    local = { it is QmlNamed && it.useScope is LocalSearchScope },
    member = { it is QmlNamed },
)

/** The JavaScript lexer colors QML too (same tokens); the annotator adds the QML structure. */
class QmlSyntaxHighlighterFactory : LiteHighlighterFactory(
    { TsSyntaxHighlighter(jsx = false) },
)

object QmlColors : LiteColors(
    "QML",
) {
    val KEYWORD = key("KEYWORD", C.KEYWORD)
    val TYPE = key("TYPE", C.CLASS_NAME)
    val ID = key("ID", C.STATIC_FIELD)
    val PROPERTY = key("PROPERTY", C.INSTANCE_FIELD)
    val HANDLER = key("HANDLER", C.INSTANCE_METHOD)
    val SIGNAL = key("SIGNAL", C.FUNCTION_DECLARATION)
    val MODULE = key("MODULE", C.IDENTIFIER)
}

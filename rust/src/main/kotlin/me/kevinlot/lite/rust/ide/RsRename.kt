package me.kevinlot.lite.rust.ide

import com.intellij.psi.PsiElement
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.rust.lexer.RsLexer
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.elementType

/** Needed by rename: finds candidate files through the identifier word index. */
class RsFindUsagesProvider : LiteFindUsagesProvider(
    ::RsLexer,
    TokenSet.create(T.IDENT),
    T.COMMENTS,
    T.STRINGS,
) {
    override fun isDeclaration(element: PsiElement): Boolean = element is RsNamedElement

    override fun kindOf(element: PsiElement): String {
        return when (element.elementType) {
            E.CONSTANT -> "constant"
            E.ENUM_ITEM -> "enum"
            E.ENUM_VARIANT -> "variant"
            E.FUNCTION -> "function"
            E.MACRO -> "macro"
            E.MOD_ITEM,
            E.MOD_DECL_ITEM -> "module"
            E.NAMED_FIELD_DECL -> "field"
            E.PAT_BINDING -> "binding"
            E.STRUCT_ITEM -> "struct"
            E.TRAIT_ITEM -> "trait"
            E.TYPE_ALIAS -> "type alias"
            E.TYPE_PARAMETER -> "type parameter"
            else -> "item"
        }
    }
}

class RsNamesValidator : LiteNamesValidator(
    KEYWORDS,
) {
    private companion object {
        /** The keywords that start a path have no raw form. */
        val PATH_KEYWORDS = setOf("Self", "crate", "self", "super")

        val KEYWORDS = setOf(
            "as",
            "async",
            "await",
            "break",
            "const",
            "continue",
            "crate",
            "dyn",
            "else",
            "enum",
            "extern",
            "false",
            "fn",
            "for",
            "if",
            "impl",
            "in",
            "let",
            "loop",
            "match",
            "mod",
            "move",
            "mut",
            "pub",
            "ref",
            "return",
            "self",
            "Self",
            "static",
            "struct",
            "super",
            "trait",
            "true",
            "type",
            "unsafe",
            "use",
            "where",
            "while",
            "yield",
        )
    }

    override fun isEscaped(name: String): Boolean = name.startsWith("r#")

    override fun isEscapedName(name: String): Boolean = isPlainName(name) && name !in PATH_KEYWORDS

    override fun unescape(name: String): String = name.removePrefix("r#")
}

/** In-place rename (inline in the editor) for all the named elements. */
class RsRefactoringSupportProvider : LiteRefactoringSupport(
    local = { it.elementType == E.PAT_BINDING || it.elementType == E.TYPE_PARAMETER },
    member = { it is RsNamedElement },
)

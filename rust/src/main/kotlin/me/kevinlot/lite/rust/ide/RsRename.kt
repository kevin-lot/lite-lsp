package me.kevinlot.lite.rust.ide

import com.intellij.lang.refactoring.RefactoringSupportProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.rust.parser.RsLexer
import me.kevinlot.lite.rust.psi.RS_ALL_STRING_LITERALS
import me.kevinlot.lite.rust.psi.RS_COMMENTS
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.elementType
import me.kevinlot.lite.rust.psi.RsElementTypes as T

/** Needed by rename: finds candidate files through the identifier word index. */
class RsFindUsagesProvider :
    LiteFindUsagesProvider(
        ::RsLexer,
        TokenSet.create(T.IDENTIFIER),
        RS_COMMENTS,
        RS_ALL_STRING_LITERALS,
    ) {
    override fun isDeclaration(element: PsiElement): Boolean = element is RsNamedElement

    override fun kindOf(element: PsiElement): String = when (element.elementType) {
        T.FUNCTION -> "function"
        T.STRUCT_ITEM -> "struct"
        T.ENUM_ITEM -> "enum"
        T.ENUM_VARIANT -> "variant"
        T.TRAIT_ITEM -> "trait"
        T.TYPE_ALIAS -> "type alias"
        T.CONSTANT -> "constant"
        T.NAMED_FIELD_DECL -> "field"
        T.MOD_ITEM, T.MOD_DECL_ITEM -> "module"
        T.PAT_BINDING -> "binding"
        T.TYPE_PARAMETER -> "type parameter"
        T.MACRO -> "macro"
        else -> "item"
    }
}

class RsNamesValidator : LiteNamesValidator(KEYWORDS) {
    private companion object {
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

    override fun unescape(name: String): String = name.removePrefix("r#")
}

/** In-place rename (inline in the editor) for locals; dialog for everything else. */
class RsRefactoringSupportProvider : RefactoringSupportProvider() {
    override fun isInplaceRenameAvailable(
        element: PsiElement,
        context: PsiElement?,
    ): Boolean = element.elementType == T.PAT_BINDING || element.elementType == T.TYPE_PARAMETER

    override fun isMemberInplaceRenameAvailable(
        element: PsiElement,
        context: PsiElement?,
    ): Boolean = element is RsNamedElement
}

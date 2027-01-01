package me.kevinlot.lite.kotlin.ide

import com.intellij.psi.PsiElement
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.kotlin.lexer.KtLexer
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.psi.KtClass
import me.kevinlot.lite.kotlin.psi.KtDestructuringEntry
import me.kevinlot.lite.kotlin.psi.KtEnumEntry
import me.kevinlot.lite.kotlin.psi.KtFunction
import me.kevinlot.lite.kotlin.psi.KtNamedDeclaration
import me.kevinlot.lite.kotlin.psi.KtNames
import me.kevinlot.lite.kotlin.psi.KtObjectDeclaration
import me.kevinlot.lite.kotlin.psi.KtParameter
import me.kevinlot.lite.kotlin.psi.KtProperty
import me.kevinlot.lite.kotlin.psi.KtTypeAlias
import me.kevinlot.lite.kotlin.psi.KtTypeParameter
import me.kevinlot.lite.kotlin.resolve.KtInheritance

class KtFindUsagesProvider : LiteFindUsagesProvider(
    ::KtLexer,
    TokenSet.create(T.IDENT),
    T.COMMENTS,
    T.STRINGS,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is KtNamedDeclaration
    }

    override fun kindOf(element: PsiElement): String {
        return when (element) {
            is KtClass -> if (element.isInterface) "interface" else "class"
            is KtObjectDeclaration -> "object"
            is KtFunction -> "function"
            is KtProperty -> "property"
            is KtParameter -> "parameter"
            is KtTypeParameter -> "type parameter"
            is KtTypeAlias -> "type alias"
            is KtEnumEntry -> "enum entry"
            else -> "declaration"
        }
    }
}

/** Backticks make any name valid: `` `fun` ``, `` `two words` ``. */
class KtNamesValidator : LiteNamesValidator(
    KtNames.KEYWORDS,
) {
    private companion object {
        /** The JVM refuses them in a name, and Kotlin too, in backticks as well. */
        const val REFUSED = "`\n\r.;:/\\[]<>"
    }

    override fun isEscapedName(name: String): Boolean {
        val inner = name.removeSurrounding("`")
        return inner != name && inner.isNotBlank() && inner.none { it in REFUSED }
    }
}

class KtRefactoringSupportProvider : LiteRefactoringSupport(
    hierarchy = KtInheritance,
    local = { (it is KtProperty && it.isLocal) || it is KtDestructuringEntry || (
        it is KtParameter
        && it.parent?.parent !is KtClass
    ) },
    member = { it is KtNamedDeclaration },
)

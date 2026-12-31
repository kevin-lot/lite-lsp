package me.kevinlot.lite.kotlin.resolve

import com.intellij.psi.PsiArrayType
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiModifier
import com.intellij.psi.PsiPrimitiveType
import com.intellij.psi.PsiType
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.parser.KtElementTypes as E
import me.kevinlot.lite.kotlin.psi.KtClass
import me.kevinlot.lite.kotlin.psi.KtElement
import me.kevinlot.lite.kotlin.psi.KtFunction
import me.kevinlot.lite.kotlin.psi.KtObjectDeclaration
import me.kevinlot.lite.kotlin.types.KtTy
import me.kevinlot.lite.kotlin.types.KtTypes

/**
 * Overloads by argument types: of the candidates with the right count, those that accept each known type; then the most specific. A Java
 * primitive fits its box, an integer literal also fits `Long`, `Short` and `Byte`, and an unknown type fits all.
 */
internal object KtOverloads {
    private const val ANY = 0

    private const val EXACT = 2
    private const val SUBTYPE = 1

    private val NARROWER_INTEGERS = setOf(
        "java.lang.Long",
        "java.lang.Short",
        "java.lang.Byte",
    ).map(::QualifiedName)

    fun byArgumentTypes(
        candidates: List<PsiElement>,
        call: KtElement,
    ): List<PsiElement> {
        if (candidates.size < 2) return candidates
        val arguments = call
            .child(E.VALUE_ARGUMENT_LIST)
            ?.children
            .orEmpty()
            .filter { it.node.elementType == E.VALUE_ARGUMENT }
            .map { arg ->
                val name = (arg as KtElement)
                    .child(E.VALUE_ARGUMENT_NAME)
                    ?.text
                val expression = arg
                    .children
                    .lastOrNull { it is KtElement && it.node.elementType != E.VALUE_ARGUMENT_NAME }
                Argument(name, expression)
            }
        if (arguments.isEmpty()) return candidates
        val scored = candidates.mapNotNull { c -> score(c, arguments, call)?.let { Scored(c, it) } }
        if (scored.isEmpty()) return candidates
        val best = scored.maxOf { it.score }
        return scored
            .filter { it.score == best }
            .map { it.candidate }
    }

    private fun fits(
        arg: Argument,
        param: KtTy,
    ): Int? {
        val expected = param as? KtTy.Cls ?: return ANY
        val actual = arg.type as? KtTy.Cls ?: return ANY
        if (actual.decl == expected.decl) return EXACT
        val kotlin = HashSet<PsiElement>()
        val java = HashSet<QualifiedName>()
        KtResolver.supertypes(actual, kotlin, java)
        val expectedName = KtJava.qualifiedName(expected.decl as? PsiClass)
        if (expected.decl in kotlin || expectedName in java) return SUBTYPE
        if (arg.isIntLiteral && expectedName in NARROWER_INTEGERS) return ANY
        // what the model cannot see (a Kotlin class extending a library one it cannot read) is not a mismatch
        if (kotlin.any { hasUnknownSupertype(it) }) return ANY
        return null
    }

    private fun hasUnknownSupertype(decl: PsiElement): Boolean {
        val refs = (decl as? KtClass)?.superTypeReferences
            ?: (decl as? KtObjectDeclaration)?.superTypeReferences
            ?: return false
        return refs.any { KtTypes.typeOf(it) == KtTy.Unknown }
    }

    private fun javaType(
        type: PsiType,
        place: PsiElement,
    ): KtTy {
        return if (type is PsiPrimitiveType) {
            type
                .boxedTypeName
                ?.let { KtJava.findClass(place, QualifiedName(it)) }
                ?.let { KtTy.Cls(it) }
                ?: KtTy.Unknown
        } else {
            KtTypes.fromPsiType(type, place)
        }
    }

    /** The sum of how well each argument fits, or null when one does not fit. */
    private fun score(
        candidate: PsiElement,
        arguments: List<Argument>,
        call: KtElement,
    ): Int? {
        return when (candidate) {
            is KtFunction -> {
                val params = candidate.valueParameters
                val vararg = params.indexOfFirst { it.hasModifier(T.kw("vararg")) }
                arguments
                    .withIndex()
                    .sumOfOrNull { (i, arg) ->
                        val param = when {
                            arg.name != null -> params.firstOrNull { it.name == arg.name } ?: return@sumOfOrNull null
                            vararg in 0..i -> params[vararg]
                            else -> params.getOrNull(i) ?: return@sumOfOrNull null
                        }
                        val paramType = KtTypes.typeOf(param.typeReference)
                        fits(arg, paramType)
                    }
            }
            is PsiMethod -> {
                val params = candidate.parameterList.parameters
                // a compiled extension (`StringsKt.padStart(String, Int)`) takes its receiver first
                val offset = if (
                    candidate.hasModifierProperty(PsiModifier.STATIC)
                    && KtResolver.receiverOf(call) != null
                    && params.size == arguments.size + 1
                    && !candidate.isVarArgs
                ) {
                    1
                } else {
                    0
                }
                arguments
                    .withIndex()
                    .sumOfOrNull { (i, arg) ->
                        if (arg.name != null) return@sumOfOrNull ANY // Java parameter names are not part of the call
                        val param = params.getOrNull(i + offset)
                            ?: params.lastOrNull()?.takeIf { candidate.isVarArgs }
                            ?: return@sumOfOrNull null
                        val type = param
                            .type
                            .let {
                                if (candidate.isVarArgs && param == params.last() && it is PsiArrayType) {
                                    it.componentType
                                } else {
                                    it
                                }
                            }
                        val paramType = javaType(type, call)
                        fits(arg, paramType)
                    }
            }
            else -> ANY
        }
    }

    private inline fun <T> Iterable<T>.sumOfOrNull(selector: (T) -> Int?): Int? {
        var sum = 0
        for (item in this) sum += selector(item) ?: return null
        return sum
    }

    private data class Scored(
        val candidate: PsiElement,
        val score: Int,
    )

    private class Argument(
        val name: String?,
        val expression: PsiElement?,
    ) {
        val type: KtTy by lazy { KtTypes.inferType(expression) }
        val isIntLiteral: Boolean
            get() {
                return expression?.node?.elementType == E.INTEGER_CONSTANT && type != KtTy.Unknown
            }
    }
}

package me.kevinlot.lite.kotlin.types

import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiTypeParameter
import me.kevinlot.lite.core.LiteType
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.TypeHierarchy
import me.kevinlot.lite.kotlin.psi.KtClass
import me.kevinlot.lite.kotlin.psi.KtObjectDeclaration
import me.kevinlot.lite.kotlin.psi.KtTypeParameter
import me.kevinlot.lite.kotlin.resolve.KtJava

private val ITERATED = setOf(
    "java.lang.Iterable",
    "java.util.Iterator",
    "kotlin.sequences.Sequence",
)

private val MAP = setOf("java.util.Map")

/** Small type model: an array, a class (Kotlin or Java) with arguments, a type parameter, or unknown. */
sealed class KtTy : LiteType<KtTy> {
    override val bindings: TypeBindings<KtTy>
        get() {
            return TypeBindings()
        }

    override val declaration: PsiElement?
        get() {
            return null
        }

    /** Whether the code tells what the value is. The `T` of a Java class is one whose argument was not found. */
    val isKnown: Boolean
        get() {
            return this != Unknown && declaration !is PsiTypeParameter
        }

    override val size: Long
        get() {
            return 1
        }

    /** How a parameter or a receiver of this type takes [value]. */
    abstract fun fit(value: TypeHierarchy<KtTy>): KtFit

    override fun elementType(): KtTy? {
        return null
    }

    override fun supertypes(): List<KtTy> {
        return emptyList()
    }

    /** `Array<T>`, or `IntArray` when [isPrimitive]. No class file declares them. */
    data class Arr(
        val element: KtTy,
        val isPrimitive: Boolean = false,
    ) : KtTy() {
        override val size: Long = 1 + element.size

        override fun elementType(): KtTy {
            return element
        }

        /** An `IntArray` is not an `Array<Int>`. */
        override fun fit(value: TypeHierarchy<KtTy>): KtFit {
            return when (val type = value.type) {
                is Arr -> {
                    when {
                        type.isPrimitive != isPrimitive -> KtFit.NONE
                        // `Array<*>` and `Array<T>` take each array, also one with an element that Lite does not know
                        element is Param || element == Unknown -> KtFit.GENERIC
                        else -> element.fit(TypeHierarchy(type.element))
                    }
                }
                is Cls -> KtFit.NONE
                is Param,
                Unknown -> KtFit.UNKNOWN
            }
        }

        override fun match(actual: KtTy): TypeBindings<KtTy> {
            return (actual as? Arr)?.let { element.match(it.element) } ?: TypeBindings()
        }
    }

    data class Cls(
        val decl: PsiElement,
        val args: List<KtTy> = emptyList(),
    ) : KtTy() {
        override val size: Long = 1 + args.sumOf { it.size }

        override val bindings: TypeBindings<KtTy>
            get() {
                val parameters = when (decl) {
                    is KtClass -> decl.typeParameters
                    is PsiClass -> decl.typeParameters.toList()
                    else -> emptyList()
                }
                return TypeBindings.of(parameters, args)
            }

        override val declaration: PsiElement
            get() {
                return decl
            }

        /** No class writes `Any` as its supertype. */
        private val isAny: Boolean
            get() {
                return KtJava.isObject(decl as? PsiClass)
            }

        /** What a loop gives on a collection, a sequence or a map, in Kotlin and in Java. */
        override fun elementType(): KtTy? {
            val hierarchy = TypeHierarchy<KtTy>(this)
            hierarchy
                .instanceOf(ITERATED)
                ?.let { return it.args.first() }
            if (args.size == 1) return args[0]
            // Map<K, V> iterates over Map.Entry<K, V>
            val map = hierarchy.instanceOf(MAP) ?: return null
            val entry = (map.decl as? PsiClass)?.findInnerClassByName("Entry", false) ?: return null
            return Cls(entry, map.args)
        }

        override fun fit(value: TypeHierarchy<KtTy>): KtFit {
            val type = value.type
            return when {
                !type.isKnown -> KtFit.UNKNOWN
                isSameClass(type) -> KtFit.EXACT
                // an overload that names the array is a better one
                isAny -> if (type is Arr) KtFit.GENERIC else KtFit.SUBTYPE
                value.types.any(::isSameClass) -> KtFit.SUBTYPE
                // the supertype can be in what the model cannot read
                value.types.any { it is Param || it == Unknown } -> KtFit.UNKNOWN
                else -> KtFit.NONE
            }
        }

        override fun supertypes(): List<KtTy> {
            return when (decl) {
                is KtClass -> {
                    val written = decl
                        .superTypeReferences
                        .map { KtTypes.typeOf(it, bindings) }
                    listOfNotNull(enumOf(decl)) + written
                }
                is KtObjectDeclaration -> decl.superTypeReferences.map { KtTypes.typeOf(it) }
                is PsiClass -> decl.superTypes.map { KtTypes.fromPsiType(it, decl, bindings) }
                else -> emptyList()
            }
        }

        /** An enum class does not write that it is an `Enum<E>`: `ordinal`, `name`. */
        private fun enumOf(cls: KtClass): KtTy? {
            if (!cls.isEnum) return null
            return KtJava
                .findClass(cls, QualifiedName("java.lang.Enum"))
                ?.let { Cls(it, listOf(this)) }
        }

        /** Two scopes can give two objects for one Java class: the name decides. */
        private fun isSameClass(other: KtTy): Boolean {
            val declaration = (other as? Cls)?.decl ?: return false
            if (declaration == decl) return true
            val name = KtJava.qualifiedName(decl as? PsiClass) ?: return false
            return name == KtJava.qualifiedName(declaration as? PsiClass)
        }
    }

    data class Param(
        val param: PsiElement,
    ) : KtTy() {
        override val declaration: PsiElement
            get() {
                return param
            }

        override fun fit(value: TypeHierarchy<KtTy>): KtFit {
            if (value.type.isKnown) return KtFit.GENERIC
            return KtFit.UNKNOWN
        }

        override fun match(actual: KtTy): TypeBindings<KtTy> {
            if (actual.isKnown) return TypeBindings.of(listOf(param), listOf(actual))
            return TypeBindings()
        }

        /** `Shape` for `<T : Shape>`. */
        override fun supertypes(): List<KtTy> {
            val bound = (param as? KtTypeParameter)?.boundTypeReference ?: return emptyList()
            return listOf(KtTypes.typeOf(bound))
        }
    }

    data object Unknown : KtTy() {
        override fun fit(value: TypeHierarchy<KtTy>): KtFit {
            return KtFit.UNKNOWN
        }
    }
}

/** How a type takes a value. */
enum class KtFit {
    EXACT,

    /** A type parameter takes each value. */
    GENERIC,
    NONE,
    SUBTYPE,
    UNKNOWN,
    ;

    /** Whether the value surely has the type. */
    val isCertain: Boolean
        get() {
            return this == EXACT || this == GENERIC || this == SUBTYPE
        }
}

/** The type as a map, with its arguments: `Map<K, V>` for `class Users : HashMap<Id, User>()`. */
internal fun TypeHierarchy<KtTy>.asMap(): KtTy.Cls? {
    return instanceOf(MAP)
}

private fun TypeHierarchy<KtTy>.instanceOf(names: Set<String>): KtTy.Cls? {
    return types
        .filterIsInstance<KtTy.Cls>()
        .firstOrNull { it.args.isNotEmpty() && (it.decl as? PsiClass)?.qualifiedName in names }
}

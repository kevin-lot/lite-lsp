package me.kevinlot.lite.kotlin.resolve

import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiMember
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiModifier
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiParameter
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.InheritanceUtil
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.core.QualifiedName
import me.kevinlot.lite.kotlin.psi.KtNames

/** Bridge to Java PSI: JDK, project Java sources and library jars. */
object KtJava {
    private val ANY_MEMBERS = setOf("equals", "hashCode", "toString")

    /** Kotlin built-in types that the JVM represents with a Java class. */
    private val BUILTINS = mapOf(
        "Int" to "java.lang.Integer",
        "Long" to "java.lang.Long",
        "Short" to "java.lang.Short",
        "Byte" to "java.lang.Byte",
        "Double" to "java.lang.Double",
        "Float" to "java.lang.Float",
        "Boolean" to "java.lang.Boolean",
        "Char" to "java.lang.Character",
        "Any" to "java.lang.Object",
        "String" to "java.lang.String",
        "CharSequence" to "java.lang.CharSequence",
        "Throwable" to "java.lang.Throwable",
        "Exception" to "java.lang.Exception",
        "Comparable" to "java.lang.Comparable",
        "Number" to "java.lang.Number",
        "Enum" to "java.lang.Enum",
        "Annotation" to "java.lang.annotation.Annotation",
        "Iterable" to "java.lang.Iterable",
        "MutableIterable" to "java.lang.Iterable",
        "Collection" to "java.util.Collection",
        "MutableCollection" to "java.util.Collection",
        "List" to "java.util.List",
        "MutableList" to "java.util.List",
        "ArrayList" to "java.util.ArrayList",
        "Set" to "java.util.Set",
        "MutableSet" to "java.util.Set",
        "HashSet" to "java.util.HashSet",
        "LinkedHashSet" to "java.util.LinkedHashSet",
        "Map" to "java.util.Map",
        "MutableMap" to "java.util.Map",
        "HashMap" to "java.util.HashMap",
        "LinkedHashMap" to "java.util.LinkedHashMap",
        "Iterator" to "java.util.Iterator",
        "MutableIterator" to "java.util.Iterator",
        "IllegalArgumentException" to "java.lang.IllegalArgumentException",
        "IllegalStateException" to "java.lang.IllegalStateException",
        "RuntimeException" to "java.lang.RuntimeException",
        "IndexOutOfBoundsException" to "java.lang.IndexOutOfBoundsException",
        "NullPointerException" to "java.lang.NullPointerException",
        "UnsupportedOperationException" to "java.lang.UnsupportedOperationException",
        "NumberFormatException" to "java.lang.NumberFormatException",
        "StringBuilder" to "java.lang.StringBuilder",
    )
        .mapValues { (_, name) -> QualifiedName(name) }

    /**
     * The Java members that Kotlin gives another name. `toInt` is one for a number only: `"1".toInt()` is an extension.
     */
    private val RENAMED = listOf(
        RenamedMember(
            QualifiedName("java.lang.CharSequence"),
            "get",
            "charAt",
            isCall = true,
            parameters = listOf("int"),
        ),
        RenamedMember(
            QualifiedName("java.lang.Number"),
            "toByte",
            "byteValue",
            isCall = true,
        ),
        RenamedMember(
            QualifiedName("java.lang.Number"),
            "toDouble",
            "doubleValue",
            isCall = true,
        ),
        RenamedMember(
            QualifiedName("java.lang.Number"),
            "toFloat",
            "floatValue",
            isCall = true,
        ),
        RenamedMember(
            QualifiedName("java.lang.Number"),
            "toInt",
            "intValue",
            isCall = true,
        ),
        RenamedMember(
            QualifiedName("java.lang.Number"),
            "toLong",
            "longValue",
            isCall = true,
        ),
        RenamedMember(
            QualifiedName("java.lang.Number"),
            "toShort",
            "shortValue",
            isCall = true,
        ),
        RenamedMember(
            QualifiedName("java.util.List"),
            "removeAt",
            "remove",
            isCall = true,
            parameters = listOf("int"),
        ),
        RenamedMember(
            QualifiedName("java.util.Map"),
            "entries",
            "entrySet",
            isCall = false,
        ),
        RenamedMember(
            QualifiedName("java.util.Map"),
            "keys",
            "keySet",
            isCall = false,
        ),
    )

    /** Packages imported by default in every Kotlin/JVM file. */
    val DEFAULT_PACKAGES = listOf(
        "kotlin",
        "kotlin.annotation",
        "kotlin.collections",
        "kotlin.comparisons",
        "kotlin.io",
        "kotlin.ranges",
        "kotlin.sequences",
        "kotlin.text",
        "kotlin.jvm",
        "java.lang",
    )
        .map(::PackageName)

    /** `String`, `List`… resolved to their Java class (no Kotlin stdlib sources needed). */
    fun builtin(
        e: PsiElement,
        name: String,
    ): PsiClass? {
        return BUILTINS[name]?.let { findClass(e, it) }
    }

    /**
     * The class of [type], that [member] names. IntelliJ does not resolve the classes of the jars that Lite attaches.
     */
    fun classOf(
        type: PsiClassType,
        member: PsiElement,
    ): PsiClass? {
        type
            .resolve()
            ?.let { return it }
        val name = type
            .rawType()
            .canonicalText
        return KtClasspath
            .of(member.project)
            .findJarClass(QualifiedName(name))
    }

    /** The receiver of a function that Kotlin compiled from `fun T.f()`: `$this$f`, and `$receiver` in old jars. */
    fun extensionReceiver(method: PsiMethod): PsiParameter? {
        return method
            .parameterList
            .parameters
            .firstOrNull()
            ?.takeIf { method.hasModifierProperty(PsiModifier.STATIC) }
            ?.takeIf { it.name.startsWith("\$this") || it.name == "\$receiver" }
    }

    /** Static functions named [name] compiled from Kotlin top-level declarations of [packages]. */
    fun facadeFunctions(
        e: PsiElement,
        packages: Collection<PackageName>,
        name: String,
    ): List<PsiMember> {
        val classpath = KtClasspath.of(e.project)
        val scope = scope(e)
        return packages.flatMap { classpath.facadeFunctions(it, scope)[name].orEmpty() }
    }

    /** The getters of the top-level properties [name] of [packages]: `getIndices` for `val List<*>.indices`. */
    fun facadeProperties(
        e: PsiElement,
        packages: Collection<PackageName>,
        name: String,
    ): List<PsiMember> {
        return facadeFunctions(e, packages, KtNames.getterOf(name)).filter {
            it is PsiMethod && it.parameterList.parametersCount == listOfNotNull(extensionReceiver(it)).size
        }
    }

    fun findClass(
        e: PsiElement,
        name: QualifiedName,
    ): PsiClass? {
        val scope = scope(e)
        return KtClasspath
            .of(e.project)
            .findClass(name, scope)
    }

    fun findPackage(
        e: PsiElement,
        name: PackageName,
    ): PsiElement? {
        return JavaPsiFacade
            .getInstance(e.project)
            .findPackage(name.value)
            ?: KtClasspath.of(e.project).jarDirectories(name).firstOrNull()?.let {
                PsiManager
                    .getInstance(e.project)
                    .findDirectory(it)
            }
    }

    /** [members], without what Kotlin does not show of `java.lang.Object`: `notify`, `wait`, `clone`. */
    fun inheritedMembers(
        cls: PsiClass,
        name: String,
        call: Boolean,
    ): List<PsiElement> {
        return members(cls, name, call).filter { name in ANY_MEMBERS || !isObject((it as? PsiMember)?.containingClass) }
    }

    fun isObject(cls: PsiClass?): Boolean {
        return cls?.qualifiedName == "java.lang.Object"
    }

    /**
     * Members of a Java class as seen from Kotlin: methods for calls; fields, getters (`name` ->
     * `getName()`/`isName()`) and no-arg methods (`length`, `size`) for property access.
     */
    fun members(
        cls: PsiClass,
        name: String,
        call: Boolean,
    ): List<PsiElement> {
        return ownMembers(cls, name, call).ifEmpty {
            jarAncestors(cls)
                .firstNotNullOfOrNull { ancestor -> ownMembers(ancestor, name, call).takeIf { it.isNotEmpty() } }
                .orEmpty()
        }
    }

    fun qualifiedName(cls: PsiClass?): QualifiedName? {
        return cls
            ?.qualifiedName
            ?.let(::QualifiedName)
    }

    /** The name that Kotlin gives to [method]: `keys` for `keySet()` of a map. */
    fun renamed(method: PsiMethod): String? {
        val cls = method.containingClass ?: return null
        return RENAMED
            .firstOrNull {
                it.javaName == method.name
                    && hasParameters(method, it.parameters)
                    && InheritanceUtil.isInheritor(cls, it.owner.value)
            }
            ?.name
    }

    /** Same boundaries as Kotlin lookups: the file's Gradle project + libraries (JDK, jars). */
    fun scope(e: PsiElement): GlobalSearchScope {
        return KtProjectScope.of(e)
    }

    /** Static members and nested classes: `Collections.emptyList()`, `Map.Entry`. */
    fun staticMembers(
        cls: PsiClass,
        name: String,
    ): List<PsiMember> {
        val methods = cls
            .findMethodsByName(name, true)
            .filter { it.hasModifierProperty(PsiModifier.STATIC) }
        val field = cls
            .findFieldByName(name, true)
            ?.takeIf { it.hasModifierProperty(PsiModifier.STATIC) }
        val nested = cls.findInnerClassByName(name, true)
        // Kotlin companion objects compile to a nested `Companion` class: `Result.success(…)`
        val companion = cls
            .findInnerClassByName("Companion", false)
            ?.let { javaMembers(it, name, call = true) + javaMembers(it, name, call = false) }
            .orEmpty()
        return (methods + listOfNotNull(field) + listOfNotNull(nested) + companion).distinct()
    }

    /**
     * Members the JVM view cannot show (inline-only or mangled names of value classes such as `Result.getOrNull`):
     * found by name in IntelliJ's decompiled Kotlin view of the same class file.
     */
    private fun decompiledMembers(
        cls: PsiClass,
        name: String,
    ): List<PsiElement> {
        val vf = cls.containingFile?.virtualFile ?: return emptyList()
        if (vf.extension != "class") return emptyList()
        val decompiled = PsiManager
            .getInstance(cls.project)
            .findFile(vf)
            ?: return emptyList()
        if (decompiled is PsiJavaFile) return emptyList()
        val out = mutableListOf<PsiElement>()
        PsiTreeUtil.processElements(
            decompiled,
        ) { e ->
            if (e !is PsiFile && e is PsiNamedElement && e.name == name) out += e
            out.size < 10
        }
        return out
    }

    private fun hasParameters(
        method: PsiMethod,
        types: List<String>,
    ): Boolean {
        return method.parameterList.parameters.map { it.type.canonicalText } == types
    }

    /** [jarSupers], and theirs. A damaged jar can have a class that extends itself. */
    private fun jarAncestors(cls: PsiClass): Set<PsiClass> {
        val out = LinkedHashSet<PsiClass>()
        val queue = ArrayDeque(jarSupers(cls))
        while (queue.isNotEmpty()) {
            val ancestor = queue.removeFirst()
            if (out.add(ancestor)) queue += jarSupers(ancestor)
        }
        return out
    }

    /** The supertypes of [cls] that IntelliJ does not find. */
    private fun jarSupers(cls: PsiClass): List<PsiClass> {
        return cls
            .superTypes
            .filter { it.resolve() == null }
            .mapNotNull { classOf(it, cls) }
    }

    private fun javaMembers(
        cls: PsiClass,
        name: String,
        call: Boolean,
    ): List<PsiMember> {
        val renamed = renamedMembers(cls, name, call)
        if (renamed.isNotEmpty()) return renamed
        if (call) return methodsNamed(cls, name).toList()
        val cap = name.replaceFirstChar { it.uppercase() }
        val out = mutableListOf<PsiMember>()
        // `url` reads `getURL()`: the name of the getter does not come from the one of the property
        val getters = cls
            .allMethods
            .map { it.name }
            .filter { it.startsWith("get") && KtNames.propertyOf(it) == name }
        for (getter in (listOf("get$cap") + getters + listOf("is$cap", name)).distinct()) {
            out += methodsNamed(cls, getter).filter { it.parameterList.parametersCount <= maxGetterParameters(it) }
        }
        // Kotlin does not see a private field: `p.name` is `getName()`
        cls
            .findFieldByName(name, true)
            ?.takeIf { out.isEmpty() || !it.hasModifierProperty(PsiModifier.PRIVATE) }
            ?.let { out.add(0, it) }
        cls
            .findInnerClassByName(name, true)
            ?.let { out += it }
        return out
    }

    private fun maxGetterParameters(method: PsiMethod): Int {
        if (method.name.contains('-')) return 1
        return 0
    }

    /**
     * Methods by Kotlin name: also the compiler-mangled forms of inline/value classes (`getOrNull-impl`,
     * `copy-7Yh9...`).
     */
    private fun methodsNamed(
        cls: PsiClass,
        name: String,
    ): List<PsiMethod> {
        val mangled = "$name-"
        return cls.findMethodsByName(name, true).toList() + cls.allMethods.filter { it.name.startsWith(mangled) }
    }

    private fun ownMembers(
        cls: PsiClass,
        name: String,
        call: Boolean,
    ): List<PsiElement> {
        return javaMembers(cls, name, call).ifEmpty { decompiledMembers(cls, name) }
    }

    private fun renamedMembers(
        cls: PsiClass,
        name: String,
        call: Boolean,
    ): List<PsiMethod> {
        val member = RENAMED.firstOrNull { it.name == name && it.isCall == call && InheritanceUtil.isInheritor(
            cls,
            it.owner.value,
        ) }
            ?: return emptyList()
        return cls
            .findMethodsByName(member.javaName, true)
            .filter { hasParameters(it, member.parameters) }
    }

    private data class RenamedMember(
        val owner: QualifiedName,
        val name: String,
        val javaName: String,
        val isCall: Boolean,
        val parameters: List<String> = emptyList(),
    )
}

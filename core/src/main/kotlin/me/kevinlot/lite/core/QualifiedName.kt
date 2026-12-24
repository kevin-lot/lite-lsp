package me.kevinlot.lite.core

/** A name with all that holds it: `com.acme.User`. */
@JvmInline
value class QualifiedName(
    val value: String,
) {
    /** `User` of `com.acme.User`. */
    val name: String
        get() = value.substringAfterLast('.')

    /** `com.acme` of `com.acme.User`: a package, or the class that holds a nested one. */
    val owner: PackageName
        get() = PackageName(value.substringBeforeLast('.', ""))

    fun asPackage() = PackageName(value)

    override fun toString() = value
}

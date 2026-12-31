package me.kevinlot.lite.core

/** A name with all that holds it: `com.acme.User`. */
@JvmInline
value class QualifiedName(
    val value: String,
) {
    /** `User` of `com.acme.User`. */
    val name: String
        get() {
            return value.substringAfterLast('.')
        }

    /** `com.acme` of `com.acme.User`: a package, or the class that holds a nested one. */
    val owner: PackageName
        get() {
            return PackageName(value.substringBeforeLast('.', ""))
        }

    fun asPackage(): PackageName {
        return PackageName(value)
    }

    override fun toString(): String {
        return value
    }
}

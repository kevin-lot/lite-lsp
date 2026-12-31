package me.kevinlot.lite.core

/** What holds other names: `com.acme`, or a class read as the owner of its members. Empty: the root package. */
@JvmInline
value class PackageName(
    val value: String,
) {
    companion object {
        val ROOT = PackageName("")
    }

    val isRoot: Boolean
        get() {
            return value.isEmpty()
        }

    fun asQualifiedName(): QualifiedName {
        return QualifiedName(value)
    }

    fun child(name: String): QualifiedName {
        if (isRoot) return QualifiedName(name)
        return QualifiedName("$value.$name")
    }

    override fun toString(): String {
        return value
    }
}

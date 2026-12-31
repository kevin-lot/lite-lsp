package me.kevinlot.lite.qml.resolve

/** The C++ name of a type in a Qt type description: `QQuickItem`. QML exports it with another name, such as `Item`. */
@JvmInline
value class CppTypeName(
    val value: String,
) {
    companion object {
        /** The type behind the type of a property, which can be a pointer: `QQuickItem*`. */
        fun ofProperty(type: String): CppTypeName {
            return CppTypeName(type.removeSuffix("*"))
        }
    }

    override fun toString(): String {
        return value
    }
}

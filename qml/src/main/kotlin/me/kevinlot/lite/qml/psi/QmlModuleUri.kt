package me.kevinlot.lite.qml.psi

/** The name of a QML module: `QtQuick.Controls`. */
@JvmInline
value class QmlModuleUri(
    val value: String,
) {
    override fun toString(): String {
        return value
    }
}

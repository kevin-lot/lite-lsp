package me.kevinlot.lite.qml

import me.kevinlot.lite.qml.resolve.CppTypeName
import org.junit.Assert.assertEquals
import org.junit.Test

class CppTypeNameTest {
    @Test
    fun `the type of a property can be a pointer`() {
        assertEquals(
            CppTypeName("QQuickItem"),
            CppTypeName.ofProperty("QQuickItem*"),
        )
        assertEquals(
            CppTypeName("QColor"),
            CppTypeName.ofProperty("QColor"),
        )
    }
}

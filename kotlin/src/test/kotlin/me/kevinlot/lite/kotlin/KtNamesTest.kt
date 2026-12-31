package me.kevinlot.lite.kotlin

import me.kevinlot.lite.kotlin.psi.KtNames
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** The property that the Kotlin compiler reads for a Java accessor. */
@RunWith(Parameterized::class)
class KtNamesTest(
    private val accessor: String,
    private val property: String?,
) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases(): List<Array<String?>> {
            return listOf(
                arrayOf("get", null),
                arrayOf("getName", "name"),
                arrayOf("getURL", "url"),
                arrayOf("getURL2", "urL2"),
                arrayOf("getURLPath", "urlPath"),
                arrayOf("getX", "x"),
                arrayOf("getXPath", "xPath"),
                arrayOf("get_id", "_id"),
                arrayOf("getter", null),
                arrayOf("getÉtat", "État"),
                arrayOf("isOpen", "isOpen"),
                arrayOf("is_open", "is_open"),
                arrayOf("issue", null),
                arrayOf("setName", "name"),
            )
        }
    }

    @Test
    fun `property of an accessor`() {
        assertEquals(property, KtNames.propertyOf(accessor))
    }
}

package me.kevinlot.lite.dart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ArbKeyTest {
    @Test
    fun `a message and its getter have the same key`() {
        assertEquals(
            ArbKey.of("Button_Cancel"),
            ArbKey.of("buttonCancel"),
        )
        assertNotEquals(
            ArbKey.of("buttonCancel"),
            ArbKey.of("buttonClose"),
        )
    }
}

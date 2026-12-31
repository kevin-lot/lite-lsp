package me.kevinlot.lite.formats

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rainbow
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class RainbowTest : BasePlatformTestCase() {
    @Test
    fun `nested toml brackets`() {
        assertEquals(
            "[1 {2 [3 ]3 }2 ]1",
            myFixture.rainbow("a.toml", "a = [{ b = [1] }]"),
        )
    }
}

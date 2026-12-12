package me.kevinlot.lite.formats

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rainbow

class RainbowTest : BasePlatformTestCase() {
    fun `test nested toml brackets`() = assertEquals("[1 {2 [3 ]3 }2 ]1", myFixture.rainbow("a.toml", "a = [{ b = [1] }]"))
}

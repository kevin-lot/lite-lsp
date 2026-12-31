package me.kevinlot.lite.kotlin

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rainbow
import me.kevinlot.lite.kotlin.ide.KtColors
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class KtHighlightingTest : BasePlatformTestCase() {
    @Test
    fun `brackets are colored by depth`() {
        assertEquals(
            "(1 )1 {1 (2 [3 ]3 )2 }1",
            myFixture.rainbow("a.kt", "fun f() { g(a[0]) }"),
        )
    }

    /** In `"${a}"`, the braces have the color of the braces, as in Groovy and Scala. */
    @Test
    fun `brackets around the code of a string`() {
        assertEquals(
            "{1 (2 )2 }1",
            myFixture.rainbow("a.kt", "val a = \"\${b()}\""),
        )
    }

    @Test
    fun `brackets in strings and comments keep their color`() {
        assertEquals(
            "(1 )1",
            myFixture.rainbow("a.kt", "fun f() = \"([{\" // ([{"),
        )
    }

    @Test
    fun `color keys keep their saved name`() {
        assertEquals(
            "KT_KEYWORD",
            KtColors.KEYWORD.externalName,
        )
    }

    @Test
    fun `colors cycle and a stray closer does not shift the rest`() {
        assertEquals(
            "(1 (2 (3 (4 (5 (1 )1 )5 )4 )3 )2 )1 )1 (1 )1",
            myFixture.rainbow("a.kt", "val x = ((((((1)))))) ) + (2)"),
        )
    }

    @Test
    fun `other languages are left alone`() {
        assertEquals(
            "",
            myFixture.rainbow("A.java", "class A { void f() {} }"),
        )
    }
}

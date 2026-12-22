package me.kevinlot.lite.kotlin

import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class KtRenameTest : LightJavaCodeInsightFixtureTestCase() {
    override fun getProjectDescriptor(): LightProjectDescriptor = JAVA_21

    @Test
    fun `rename class across files and imports`() {
        myFixture.addFileToProject("lib/Thing.kt", "package lib\nclass Thing")
        myFixture.addFileToProject("app/Main.kt", "package app\nimport lib.Thing\nfun f(t: Thing) = Thing()")
        myFixture.configureFromTempProjectFile("lib/Thing.kt")
        myFixture
            .editor
            .caretModel
            .moveToOffset(myFixture.file.text.indexOf("Thing") + 1)
        myFixture.renameElementAtCaret("Item")
        val main = psiManager
            .findFile(myFixture.findFileInTempDir("app/Main.kt"))!!
            .text
        assertEquals("package app\nimport lib.Item\nfun f(t: Item) = Item()", main)
    }

    @Test
    fun `rename function`() {
        myFixture.configureByText("a.kt", "fun gre<caret>et() {}\nfun f() { greet(); ::greet }")
        myFixture.renameElementAtCaret("hello")
        myFixture.checkResult("fun hello() {}\nfun f() { hello(); ::hello }")
    }

    @Test
    fun `rename local keeps shadowed`() {
        myFixture.configureByText("a.kt", "fun f() { val x<caret> = 1; println(x); run { val x = 2; x } }")
        myFixture.renameElementAtCaret("y")
        myFixture.checkResult("fun f() { val y = 1; println(y); run { val x = 2; x } }")
    }

    @Test
    fun `rename property used through receiver and named argument`() {
        myFixture.configureByText(
            "a.kt",
            "class A(val coun<caret>t: Int) { fun twice() = count * 2 }\nfun f(a: A) = a.count + A(count = 1).count",
        )
        myFixture.renameElementAtCaret("size")
        myFixture.checkResult("class A(val size: Int) { fun twice() = size * 2 }\nfun f(a: A) = a.size + A(size = 1).size")
    }
}

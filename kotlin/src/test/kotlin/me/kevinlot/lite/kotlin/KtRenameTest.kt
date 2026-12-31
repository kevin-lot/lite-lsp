package me.kevinlot.lite.kotlin

import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.kotlin.ide.KtNamesValidator
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class KtRenameTest : LightJavaCodeInsightFixtureTestCase() {
    override fun getProjectDescriptor(): LightProjectDescriptor {
        return JAVA_21
    }

    @Test
    fun `names in backticks`() {
        val validator = KtNamesValidator()
        listOf("size", "`fun`", "`two words`", "`a-b`").forEach { assertTrue(it, validator.isIdentifier(it, project)) }
        listOf("two words", "``", "`a.b`", "`a`b`").forEach { assertFalse(it, validator.isIdentifier(it, project)) }
    }

    @Test
    fun `rename a java getter renames the property of kotlin`() {
        val java = myFixture.addClass("package j; public class Person { public String getName() { return \"\"; } }")
        val use = myFixture.addFileToProject(
            "a.kt",
            "import j.Person\nfun f(p: Person) = p.name + p.getName()",
        )
        val getter = java
            .findMethodsByName("getName", false)
            .single()
        myFixture.renameElement(getter, "getTitle")
        assertEquals(
            "import j.Person\nfun f(p: Person) = p.title + p.getTitle()",
            use.text,
        )
    }

    @Test
    fun `rename a java getter with capitals`() {
        val java = myFixture.addClass("package j; public class Page { public String getURL() { return null; } }")
        val use = myFixture.addFileToProject(
            "a.kt",
            "import j.Page\nfun f(p: Page) = p.url",
        )
        val getter = java
            .findMethodsByName("getURL", false)
            .single()
        myFixture.renameElement(getter, "getHTMLPage")
        assertEquals(
            "import j.Page\nfun f(p: Page) = p.htmlPage",
            use.text,
        )
    }

    @Test
    fun `rename a java is getter renames the property and not the calls`() {
        val java = myFixture.addClass("package j; public class Door { public boolean isOpen() { return true; } }")
        val use = myFixture.addFileToProject(
            "a.kt",
            "import j.Door\nfun f(d: Door) = d.isOpen || d.isOpen()",
        )
        val getter = java
            .findMethodsByName("isOpen", false)
            .single()
        myFixture.renameElement(getter, "getOpen")
        assertEquals(
            "import j.Door\nfun f(d: Door) = d.open || d.getOpen()",
            use.text,
        )
    }

    @Test
    fun `rename a java method in backticks to a getter keeps the call`() {
        val java = myFixture.addClass("package j; public class Mock { public void when() {} }")
        val use = myFixture.addFileToProject(
            "a.kt",
            "import j.Mock\nfun f(m: Mock) = m.`when`()",
        )
        val method = java
            .findMethodsByName("when", false)
            .single()
        myFixture.renameElement(method, "getStub")
        assertEquals(
            "import j.Mock\nfun f(m: Mock) = m.getStub()",
            use.text,
        )
    }

    @Test
    fun `rename a java method renames its references`() {
        val java = myFixture.addClass("package j; public class Door { public boolean isOpen() { return true; } }")
        val use = myFixture.addFileToProject(
            "a.kt",
            "import j.Door\nval f = Door::isOpen\nfun g(d: Door) = d::isOpen",
        )
        val method = java
            .findMethodsByName("isOpen", false)
            .single()
        myFixture.renameElement(method, "getOpen")
        assertEquals(
            "import j.Door\nval f = Door::getOpen\nfun g(d: Door) = d::getOpen",
            use.text,
        )
    }

    @Test
    fun `rename class across files and imports`() {
        myFixture.checkRename(
            "Thing",
            "Item",
            TestFile(
                "app/Main.kt",
                "package app\nimport lib.<ref>Thing\nfun f(t: <ref>Thing) = <ref>Thing()",
            ),
            TestFile(
                "lib/Thing.kt",
                "package lib\nclass <caret>Thing",
            ),
        )
    }

    @Test
    fun `rename function`() {
        myFixture.checkRename(
            "greet",
            "hello",
            TestFile(
                "a.kt",
                "fun <caret>greet() {}\nfun f() { <ref>greet(); ::<ref>greet }",
            ),
        )
    }

    @Test
    fun `rename function to a keyword adds backticks`() {
        myFixture.configureByText(
            "a.kt",
            "fun ru<caret>n() {}\nfun g() = run()",
        )
        myFixture.renameElementAtCaret("in")
        myFixture.checkResult("fun `in`() {}\nfun g() = `in`()")
    }

    @Test
    fun `rename local keeps shadowed`() {
        myFixture.checkRename(
            "x",
            "y",
            TestFile(
                "a.kt",
                "fun f() { val <caret>x = 1; println(<ref>x); run { val x = 2; x } }",
            ),
        )
    }

    @Test
    fun `rename property used through receiver and named argument`() {
        myFixture.checkRename(
            "count",
            "size",
            TestFile(
                "a.kt",
                "class A(val <caret>count: Int) { fun twice() = <ref>count * 2 }\n"
                + "fun f(a: A) = a.<ref>count + A(<ref>count = 1).<ref>count",
            ),
        )
    }

    @Test
    fun `rename the java accessors of a field`() {
        val fields = listOf("private", "protected")
        for (visibility in fields) {
            val java = myFixture.addClass(
                "package p$visibility; public class P { $visibility String name; "
                + "public String getName() { return name; } public void setName(String s) { name = s; } }",
            )
            val use = myFixture.addFileToProject(
                "$visibility.kt",
                "fun f(p: p$visibility.P) { p.name = p.getName() }",
            )
            val setter = java
                .findMethodsByName("setName", false)
                .single()
            myFixture.renameElement(setter, "setTitle")
            assertEquals(
                "fun f(p: p$visibility.P) { p.title = p.getName() }",
                use.text,
            )
        }
    }
}

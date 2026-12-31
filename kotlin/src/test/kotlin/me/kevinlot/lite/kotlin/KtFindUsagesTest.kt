package me.kevinlot.lite.kotlin

import com.intellij.psi.PsiClass
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.searches.MethodReferencesSearch
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase
import me.kevinlot.lite.core.firstOf
import me.kevinlot.lite.core.usages
import me.kevinlot.lite.kotlin.psi.KtFunction
import me.kevinlot.lite.kotlin.psi.KtProperty
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class KtFindUsagesTest : LightJavaCodeInsightFixtureTestCase() {
    override fun getProjectDescriptor(): LightProjectDescriptor {
        return JAVA_21
    }

    @Test
    fun `local property has a local use scope`() {
        myFixture.configureByText(
            "a.kt",
            "fun f() { val x = 1; x + x }\nfun g() { val x = 2; x }",
        )
        val x = PsiTreeUtil
            .findChildrenOfType(myFixture.file, KtProperty::class.java)
            .first()
        assertTrue(x.useScope is LocalSearchScope)
        assertEquals(
            2,
            ReferencesSearch.search(x).findAll().size,
        )
    }

    @Test
    fun `project scope finds every usage`() {
        val fn = setup()
        assertEquals(
            listOf("A.kt", "A.kt", "A.kt", "B.kt"),
            usages(
                fn,
                GlobalSearchScope.projectScope(project),
            ),
        )
    }

    @Test
    fun `restricted scope keeps only its files`() {
        val fn = setup()
        val onlyB = GlobalSearchScope.filesScope(
            project,
            listOf(myFixture.findFileInTempDir("src/app/B.kt")),
        )
        assertEquals(listOf("B.kt"), usages(fn, onlyB))
    }

    /** Kotlin reads Java getters as properties: `p.name` is a usage of `getName()`, within the chosen scope. */
    @Test
    fun `usages of a java getter from kotlin`() {
        val java = myFixture.addFileToProject(
            "src/j/Person.java",
            "package j; public class Person { public String getName() { return \"\"; } }",
        )
        myFixture.addFileToProject(
            "src/app/A.kt",
            "package app\nimport j.Person\nfun f(p: Person) = p.name",
        )
        myFixture.addFileToProject(
            "src/app/B.kt",
            "package app\nimport j.Person\nfun g(p: Person) = p.name + p.getName()",
        )
        val getter = java
            .firstOf<PsiClass>()
            .findMethodsByName("getName", false)
            .single()
        assertEquals(
            listOf("A.kt", "B.kt", "B.kt"),
            usages(
                getter,
                GlobalSearchScope.projectScope(project),
            ),
        )
        val onlyA = GlobalSearchScope.filesScope(
            project,
            listOf(myFixture.findFileInTempDir("src/app/A.kt")),
        )
        assertEquals(listOf("A.kt"), usages(getter, onlyA))
        // What the Find Usages of Java asks
        assertEquals(
            3,
            MethodReferencesSearch.search(getter).findAll().size,
        )
    }

    @Test
    fun `usages of a java getter with capitals`() {
        val java = myFixture.addClass("package j; public class Page { public String getURL() { return null; } }")
        myFixture.addFileToProject(
            "a.kt",
            "import j.Page\nfun f(p: Page) = p.url + p.getURL()",
        )
        val getter = java
            .findMethodsByName("getURL", false)
            .single()
        assertEquals(
            2,
            ReferencesSearch.search(getter).findAll().size,
        )
    }

    @Test
    fun `usages of a java method include the calls of its override`() {
        val base = myFixture.addClass("package j; public class A { public void f() {} public int getSize() { return 0; } }")
        myFixture.addClass("package j; public class B extends A { public void f() {} public int getSize() { return 1; } }")
        myFixture.addFileToProject(
            "a.kt",
            "fun g(b: j.B) { b.f(); b.size }",
        )
        for (name in listOf("f", "getSize")) {
            val method = base
                .findMethodsByName(name, false)
                .single()
            assertEquals(
                name,
                1,
                ReferencesSearch.search(method).findAll().count { it.element.containingFile.name == "a.kt" },
            )
        }
    }

    @Test
    fun `usages of a java method that kotlin renames`() {
        val java = myFixture.addClass(
            "package j; public abstract class M extends java.util.AbstractMap<String, String> { public "
            + "java.util.Set<String> keySet() "
            + "{ return null; } }",
        )
        myFixture.addFileToProject(
            "a.kt",
            "import j.M\nfun f(m: M) = m.keys",
        )
        val method = java
            .findMethodsByName("keySet", false)
            .single()
        assertEquals(
            1,
            ReferencesSearch.search(method).findAll().size,
        )
    }

    /** `p.name = x` calls `setName`, and `p.name` does not. */
    @Test
    fun `usages of a java setter from kotlin`() {
        val java = myFixture.addClass(
            "package j; public class P { public String getName() { return null; } public void setName(String s) {} }",
        )
        myFixture.addFileToProject(
            "a.kt",
            "import j.P\nfun f(p: P) { p.name = p.name; p.apply { name = \"\" }; p.name += \"a\"; p.setName(p.name) "
            + "}",
        )
        val setter = java
            .findMethodsByName("setName", false)
            .single()
        assertEquals(
            4,
            ReferencesSearch.search(setter).findAll().size,
        )
    }

    @Test
    fun `usages of a method include the override of an override`() {
        val code = (
            "open class A { open fun f() {} }\nopen class B : A() { override fun f() {} }\nclass C : B() { override "
            + "fun f() {} }\n"
        )
        val file = myFixture.configureByText("a.kt", code)
        assertEquals(
            2,
            ReferencesSearch.search(file.firstOf<KtFunction>()).findAll().size,
        )
    }

    private fun setup(): KtFunction {
        val util = myFixture.addFileToProject(
            "src/lib/Util.kt",
            "package lib\nfun helper() {}",
        )
        myFixture.addFileToProject(
            "src/app/A.kt",
            "package app\nimport lib.helper\nfun f() { helper(); helper() }",
        )
        myFixture.addFileToProject(
            "src/app/B.kt",
            "package app\nfun g() = lib.helper()",
        )
        return util.firstOf<KtFunction>()
    }
}

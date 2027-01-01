package me.kevinlot.lite.kotlin

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.core.firstOf
import me.kevinlot.lite.core.implementations
import me.kevinlot.lite.core.tempPsi
import me.kevinlot.lite.kotlin.psi.KtClass
import me.kevinlot.lite.kotlin.psi.KtFunction
import me.kevinlot.lite.kotlin.psi.KtParameter
import me.kevinlot.lite.kotlin.psi.KtProperty
import me.kevinlot.lite.kotlin.resolve.KtInheritance
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class KtInheritanceTest : LightJavaCodeInsightFixtureTestCase() {
    private val api = """
        package api
        interface Repo {
            val size: Int
            fun find(id: String): String?
            fun find(id: String, strict: Boolean): String?
        }
        """
        .trimIndent()

    private val impl = """
        package impl
        import api.Repo
        abstract class BaseRepo : Repo { override fun find(id: String, strict: Boolean): String? = null }
        class DbRepo(override val size: Int) : BaseRepo() { override fun find(id: String): String? = id }
        class Holder(val repos: List<Repo>)
        val anonymous = object : Repo {
            override val size = 0
            override fun find(id: String): String? = null
            override fun find(id: String, strict: Boolean): String? = null
        }
        """
        .trimIndent()

    @Test
    fun `a member in a cycle of types does not override itself`() {
        val file = myFixture.configureByText(
            "a.kt",
            "open class A : B() { override fun run() {} }\nopen class B : A()",
        )
        assertNull(file.named<KtFunction>("run").reference?.resolve())
    }

    @Test
    fun `click on an override goes to the interface member`() {
        myFixture.configureByText(
            "a.kt",
            "interface Api { fun run() }\nclass Impl : Api { override fun ru<caret>n() {} }",
        )
        val targets = GotoDeclarationAction.findAllTargetElements(
            project,
            myFixture.editor,
            myFixture.caretOffset,
        )
        assertEquals(
            listOf("fun run()"),
            targets.map { it.text },
        )
    }

    override fun getProjectDescriptor(): LightProjectDescriptor {
        return JAVA_21
    }

    @Test
    fun `implementations in a cycle of types`() {
        val file = myFixture.configureByText(
            "a.kt",
            "open class A : B() { override fun run() {} }\nopen class B : A()",
        )
        assertEquals(
            listOf(
                "open class A : B()",
                "open class B : A()",
            ),
            implementations(file.named<KtClass>("A")),
        )
    }

    @Test
    fun `implementations of an interface`() {
        val repo = setup().named<KtClass>("Repo")
        assertEquals(
            listOf(
                "abstract class BaseRepo : Repo",
                "class DbRepo(override val size: Int) : BaseRepo()",
                "object : Repo",
            ),
            implementations(repo),
        )
    }

    @Test
    fun `implementations of an interface function keep the overload`() {
        val find = setup().named<KtFunction>("find")
        assertEquals(
            listOf(
                "override fun find(id: String): String?",
                "override fun find(id: String): String?",
            ),
            implementations(find),
        )
    }

    @Test
    fun `implementations of an interface property`() {
        val size = setup().named<KtProperty>("size")
        assertEquals(
            listOf(
                "override val size",
                "override val size: Int",
            ),
            implementations(size),
        )
    }

    @Test
    fun `kotlin class implementing a java interface`() {
        val java = myFixture.addFileToProject(
            "src/j/Shape.java",
            "package j; public interface Shape { double area(); String getName(); }",
        )
        myFixture.addFileToProject(
            "src/app/Square.kt",
            "package app\nimport j.Shape\nclass Square : Shape {\n    override fun area() = 1.0\n    override val "
            + "name = \"\"\n}",
        )
        val shape = java.firstOf<PsiClass>()
        assertEquals(
            listOf("class Square : Shape"),
            implementations(shape),
        )
        assertEquals(
            listOf("override fun area()"),
            implementations(shape.findMethodsByName("area", false).single()),
        )
        assertEquals(
            listOf("override val name"),
            implementations(shape.findMethodsByName("getName", false).single()),
        )
        val square = myFixture.tempPsi("src/app/Square.kt")
        assertEquals(
            "area",
            (square.named<KtFunction>("area").reference?.resolve() as? PsiNamedElement)?.name,
        )
        assertEquals(
            "getName",
            (square.named<KtProperty>("name").reference?.resolve() as? PsiNamedElement)?.name,
        )
    }

    @Test
    fun `kotlin implementations through a java interface`() {
        val api = myFixture.addClass("interface Api { void run(); }")
        val _ = myFixture.addClass("interface Sub extends Api {}")
        val _ = myFixture.addFileToProject(
            "c.kt",
            "class C : Sub { override fun run() {} }",
        )
        assertEquals(
            listOf("C"),
            KtInheritance.inheritors(api, api.useScope).map { (it as PsiNamedElement).name },
        )
    }

    @Test
    fun `override of a java method that kotlin renames`() {
        val map = myFixture.addClass(
            "package j; public interface M extends java.util.Map<String, String> { java.util.Set<String> keySet(); }",
        )
        myFixture.addFileToProject(
            "a.kt",
            "import j.M\nabstract class C : M { override val keys = TODO() }",
        )
        val method = map
            .findMethodsByName("keySet", false)
            .single()
        assertEquals(
            listOf("override val keys"),
            implementations(method),
        )
    }

    /** The class file of `val URL` has `getURL()`. */
    @Test
    fun `override of a property with capitals`() {
        val page = myFixture.addClass("package j; public interface Page { String getURL(); }")
        myFixture.addFileToProject(
            "a.kt",
            "import j.Page\nclass Home : Page { override val URL = \"\" }",
        )
        val getter = page
            .findMethodsByName("getURL", false)
            .single()
        assertEquals(
            listOf("override val URL"),
            implementations(getter),
        )
    }

    @Test
    fun `override points to the interface member`() {
        setup()
        val file = myFixture.configureFromTempProjectFile("src/impl/Impl.kt")
        val override = file.named<KtFunction>("find", 1)
        val targets = (override.reference as PsiPolyVariantReference)
            .multiResolve(false)
            .mapNotNull { it.element }
        assertEquals(
            listOf("fun find(id: String): String?"),
            targets.map { it.text },
        )
        assertEquals(
            "val size: Int",
            file.named<KtParameter>("size").reference?.resolve()?.text,
        )
        assertNull(file.named<KtClass>("DbRepo").reference)
    }

    @Test
    fun `rename from a class below a java class renames the java interface above`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "Api.java",
                "interface Api { void <ref>run(); }",
            ),
            TestFile(
                "Base.java",
                "abstract class Base implements Api { public void <ref>run() {} }",
            ),
            TestFile(
                "b.kt",
                "class C : Base() { override fun <caret>run() {} }",
            ),
        )
    }

    @Test
    fun `rename from an override renames a java interface and its java classes`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "Api.java",
                "interface Api { void <ref>run(); }",
            ),
            TestFile(
                "JavaImpl.java",
                "class JavaImpl implements Api { public void <ref>run() {} }",
            ),
            TestFile(
                "b.kt",
                "interface B { fun <ref>run() }\nclass C : Api, B { override fun <caret>run() {} }",
            ),
        )
    }

    @Test
    fun `rename from an override renames the interface`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.kt",
                "interface Api { fun <ref>run() }\nclass Impl : Api { override fun <caret>run() {} }\nfun f(a: Api) "
                + "= a.<ref>run()",
            ),
        )
    }

    @Test
    fun `rename from below a java interface that declares nothing`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "Api.java",
                "interface Api { void <ref>run(); }",
            ),
            TestFile(
                "Sub.java",
                "interface Sub extends Api {}",
            ),
            TestFile(
                "b.kt",
                "interface B { fun <ref>run() }\nclass C : Sub, B { override fun <caret>run() {} }",
            ),
        )
    }

    @Test
    fun `rename from the interface renames the overrides`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "Api.kt",
                "package api\ninterface Api { fun <caret>run() }",
            ),
            TestFile(
                "src/impl/Impl.kt",
                "package impl\nimport api.Api\nclass Impl : Api { override fun <ref>run() {} }\nfun f(i: Impl) = "
                + "i.<ref>run()",
            ),
        )
    }

    @Test
    fun `rename in a sealed java interface leaves the members beside it`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "Api.java",
                "sealed interface Api permits Sub {}",
            ),
            TestFile(
                "Sub.java",
                "non-sealed interface Sub extends Api { void <ref>run(); }",
            ),
            TestFile(
                "b.kt",
                "class C : Sub { override fun <caret>run() {} }\nclass D : Api { override fun run() {} }",
            ),
        )
    }

    @Test
    fun `rename of a kotlin interface renames a java interface beside it`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "Api.java",
                "interface Api { void <ref>run(); }",
            ),
            TestFile(
                "JavaImpl.java",
                "class JavaImpl implements Api { public void <ref>run() {} }",
            ),
            TestFile(
                "b.kt",
                "interface B { fun <ref>run() }\nclass C : B, Api { override fun <caret>run() {} }",
            ),
        )
    }

    @Test
    fun `rename of a member of two supertypes renames both`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.kt",
                "interface A { fun <ref>run() }\ninterface B { fun <ref>run() }\nclass C : A, B { override fun "
                + "<caret>run() {} }\n"
                + "class D : B { override fun <ref>run() {} }\nfun f(b: B) = b.<ref>run()",
            ),
        )
    }

    @Test
    fun `rename of a property renames the argument of the class that overrides it`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.kt",
                "interface A { val <caret>run: Int }\nclass B(override val <ref>run: Int) : A\nval b = B(<ref>run = "
                + "1)",
            ),
        )
    }

    @Test
    fun `rename through a java class that declares the member`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "Api.java",
                "interface Api { void <ref>run(); }",
            ),
            TestFile(
                "Base.java",
                "abstract class Base implements Api { public void <ref>run() {} }",
            ),
            TestFile(
                "b.kt",
                "interface B { fun <caret>run() }\nclass C : Base(), B { override fun <ref>run() {} }\nclass D : "
                + "Api { override fun <ref>run() {} }",
            ),
        )
    }

    @Test
    fun `rename through a java interface between two kotlin ones`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "Api.java",
                "interface Api { void <caret>run(); }",
            ),
            TestFile(
                "Sub.java",
                "interface Sub extends Api {}",
            ),
            TestFile(
                "b.kt",
                "interface B { fun <ref>run() }\nclass C : Sub, B { override fun <ref>run() {} }",
            ),
        )
    }

    @Test
    fun `usages of an interface member include its overrides`() {
        val find = setup().named<KtFunction>("find")
        assertEquals(
            2,
            ReferencesSearch.search(find).findAll().size,
        )
    }

    private fun implementations(element: PsiElement): List<String> {
        return implementations(
            element,
        ) { it.text.substringBefore('{').substringBefore('=').trim() }
    }

    @IgnorableReturnValue
    private fun setup(): PsiElement {
        myFixture.addFileToProject("src/impl/Impl.kt", impl)
        return myFixture.addFileToProject("src/api/Repo.kt", api)
    }

    private inline fun <reified T : PsiNamedElement> PsiElement.named(
        name: String,
        index: Int = 0,
    ): T {
        return PsiTreeUtil.findChildrenOfType(this, T::class.java).filter { it.name == name }[index]
    }
}

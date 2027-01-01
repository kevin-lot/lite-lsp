package me.kevinlot.lite.scala

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.core.implementations
import me.kevinlot.lite.core.named
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Go to Implementation, and the overrides: click, Find Usages, rename. */
@RunWith(JUnit4::class)
class ScalaInheritanceTest : ScalaTestCase() {
    private val api = """
        package api
        trait Repo[A] {
          type Key
          def size: Int
          def label: String = "repo"
          def find(id: String): Option[A]
          def find(id: String, strict: Boolean): Option[A]
        }
        abstract class Named(val name: String) { var hits: Int; def describe(): String }
        """
        .trimIndent()

    private val impl = """
        package impl
        import api.{Named, Repo}
        case class User(id: String)
        trait Logging
        abstract class BaseRepo extends Named("base") with Repo[User] with Logging {
          def find(id: String, strict: Boolean): Option[User] = None
        }
        class DbRepo(val size: Int, plain: Int) extends BaseRepo {
          type Key = String
          var hits = 0
          override lazy val label = "db"
          override def describe(): String = name
          def find(id: String): Option[User] = None
          def find(): Option[User] = None
        }
        object Memory extends api.Repo[User] {
          val size = 0
          def find(id: String) = None
          def find(id: String, strict: Boolean) = None
        }
        class Loud(override val name: String) extends Named(name) { var hits = 1; def describe() = name }
        class Holder(val repos: List[Repo[User]]) extends Ordered[Repo[User]]
        object Anonymous {
          val repo = new Repo[User] {
            val size = 1
            def find(id: String) = None
            def find(id: String, strict: Boolean) = None
          }
          val plain = new Named("plain")
        }
        """
        .trimIndent()

    @Test
    fun `a member in a cycle of types does not override itself`() {
        val file = myFixture.configureByText(
            "a.scala",
            "class A extends B { def run(): Unit = () }\nclass B extends A",
        )
        assertNull(named(file, "run").reference?.resolve())
    }

    @Test
    fun `click on an implementation goes to the trait member`() {
        myFixture.configureByText(
            "a.scala",
            "trait Api { def run(): Unit }\nclass Impl extends Api { def ru<caret>n(): Unit = () }",
        )
        val targets = GotoDeclarationAction.findAllTargetElements(
            project,
            myFixture.editor,
            myFixture.caretOffset,
        )
        assertEquals(
            listOf("def run(): Unit"),
            targets.map { it.text },
        )
    }

    @Test
    fun `implementations in a cycle of types`() {
        val file = myFixture.configureByText(
            "a.scala",
            "class A extends B { def run(): Unit = () }\nclass B extends A",
        )
        assertEquals(
            listOf("class A extends B", "class B extends A"),
            implementations(named(file, "A")),
        )
    }

    @Test
    fun `implementations in scala 3`() {
        val file = parses(
            """
            trait Named { def label: String }
            trait Show
            trait Codec
            enum Color(val rgb: Int) extends Named, Show derives Codec:
              case Red extends Color(0xFF0000)
              case Custom(override val rgb: Int) extends Color(rgb)
              def label: String = "color"
            class Plain extends Named, Show derives Codec:
              val label = "plain"
        """,
        )
        val cases = listOf(
            "Custom(override val rgb: Int) extends Color(rgb)",
            "Red extends Color(0xFF0000)",
        )
        val types = listOf(
            "class Plain extends Named, Show derives Codec:",
            "enum Color(val rgb: Int) extends Named, Show derives Codec:",
        )
        assertEquals(
            cases + types,
            implementations(named(file, "Named")),
        )
        assertEquals(
            cases + types,
            implementations(named(file, "Show")),
        )
        assertEmpty(implementations(named(file, "Codec")))
        assertEquals(
            cases,
            implementations(named(file, "Color")),
        )
        assertEquals(
            listOf("def label: String", "label"),
            implementations(named(file, "label")),
        )
        assertEquals(
            listOf("override val rgb: Int"),
            implementations(named(file, "rgb")),
        )
        assertEquals(
            listOf("val rgb: Int"),
            overridden(all(file, "rgb")[1]),
        )
    }

    @Test
    fun `implementations of a def keep the overload`() {
        val find = all(setup(), "find")
        assertEquals(
            listOf(
                "def find(id: String)",
                "def find(id: String)",
                "def find(id: String): Option[User]",
            ),
            implementations(find[0]),
        )
        val strict = "def find(id: String, strict: Boolean)"
        assertEquals(
            listOf(strict, strict, "$strict: Option[User]"),
            implementations(find[1]),
        )
    }

    @Test
    fun `implementations of a member`() {
        val file = setup()
        assertEquals(
            listOf("size", "size", "val size: Int"),
            implementations(named(file, "size")),
        )
        assertEquals(
            listOf("label"),
            implementations(named(file, "label")),
        )
        assertEquals(
            listOf("type Key"),
            implementations(named(file, "Key")),
        )
        assertEquals(
            listOf("override val name: String"),
            implementations(named(file, "name")),
        )
        assertEquals(
            listOf("hits", "hits"),
            implementations(named(file, "hits")),
        )
        assertEquals(
            listOf(
                "def describe()",
                "override def describe(): String",
            ),
            implementations(named(file, "describe")),
        )
    }

    @Test
    fun `implementations of a sealed trait`() {
        val file = parses(
            """
            sealed trait Shape
            final case class Circle(radius: Double) extends Shape
            case object Empty extends Shape
            sealed trait Polygon extends Shape
            case class Square(side: Double) extends Polygon
            object Shape { val unit: Shape = Circle(1) }
        """,
        )
        val expected = listOf(
            "case class Square(side: Double) extends Polygon",
            "case object Empty extends Shape",
            "final case class Circle(radius: Double) extends Shape",
            "sealed trait Polygon extends Shape",
        )
        assertEquals(
            expected,
            implementations(named(file, "Shape")),
        )
        assertEmpty(implementations(named(file, "Empty")))
    }

    @Test
    fun `implementations of a trait are transitive and skip type arguments`() {
        val expected = listOf(
            "abstract class BaseRepo extends Named(\"base\") with Repo[User] with Logging",
            "class DbRepo(val size: Int, plain: Int) extends BaseRepo",
            "new Repo[User]",
            "object Memory extends api.Repo[User]",
        )
        assertEquals(
            expected,
            implementations(named(setup(), "Repo")),
        )
    }

    @Test
    fun `implementations of an abstract class`() {
        val expected = listOf(
            "abstract class BaseRepo extends Named(\"base\") with Repo[User] with Logging",
            "class DbRepo(val size: Int, plain: Int) extends BaseRepo",
            "class Loud(override val name: String) extends Named(name)",
        )
        assertEquals(
            expected,
            implementations(named(setup(), "Named")),
        )
    }

    @Test
    fun `member points to what it overrides`() {
        setup()
        val file = implFile()
        assertEquals(
            listOf("def find(id: String, strict: Boolean): Option[A]"),
            overridden(all(file, "find")[0]),
        )
        assertEquals(
            listOf("def find(id: String): Option[A]"),
            overridden(all(file, "find")[1]),
        )
        assertNull(all(file, "find")[2].reference)
        assertEquals(
            listOf("def size: Int"),
            overridden(all(file, "size")[0]),
        )
        assertEquals(
            listOf("def label: String"),
            overridden(named(file, "label")),
        )
        assertEquals(
            listOf("type Key"),
            overridden(named(file, "Key")),
        )
        assertEquals(
            listOf("hits"),
            overridden(named(file, "hits")),
        )
        assertEquals(
            listOf("val name: String"),
            overridden(all(file, "name").last()),
        )
        assertEquals(
            listOf("def size: Int"),
            overridden(all(file, "size").last()),
        )
    }

    @Test
    fun `names that override nothing keep no reference`() {
        setup()
        val file = implFile()
        assertNull(named(file, "DbRepo").reference)
        assertNull(named(file, "User").reference)
        assertNull(named(file, "id").reference)
        assertNull(named(file, "repos").reference)
        assertNull(all(file, "plain")[0].reference)
        assertNull(all(file, "plain")[1].reference)
        assertNull(named(
            psiManager.findFile(myFixture.findFileInTempDir("src/api/Repo.scala")) as PsiFile,
            "find",
        ).reference)
    }

    @Test
    fun `override across packages`() {
        check(
            TestFile(
                "src/api/Api.scala",
                "package api\ntrait Api { def <def>run(n: Int): Unit; def run(): Unit }",
            ),
            TestFile(
                "src/impl/Impl.scala",
                "package impl\nimport api._\nclass Impl extends Api { def <ref>run(n: Int): Unit = (); def run(): "
                + "Unit = () }",
            ),
        )
    }

    @Test
    fun `rename class with parents still renames its companion`() {
        myFixture.checkRename(
            "Impl",
            "Real",
            TestFile(
                "a.scala",
                "trait Api { def run(): Unit }\nclass <caret>Impl extends Api { def run(): Unit = () }\n"
                + "object <ref>Impl extends Api { def run(): Unit = () }",
            ),
        )
    }

    @Test
    fun `rename from a val renames the def it implements`() {
        myFixture.checkRename(
            "size",
            "count",
            TestFile(
                "Impl.scala",
                "package impl\nimport api.Api\nclass Impl(val <caret>size: Int) extends Api\n"
                + "object Other extends Api { val <ref>size = 0 }\nobject Main { new Impl(<ref>size = 1).<ref>size }",
            ),
            TestFile(
                "src/api/Api.scala",
                "package api\ntrait Api { def <ref>size: Int }\nobject Use { def f(a: Api) = a.<ref>size }",
            ),
        )
    }

    @Test
    fun `rename from an override renames the whole chain`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.scala",
                "abstract class Base { def <ref>run(): Unit }\nclass Middle extends Base { def <ref>run(): Unit = "
                + "() }\n"
                + "class Leaf extends Middle { override def <caret>run(): Unit = super.<ref>run() }\n"
                + "object Main { def f(b: Base, l: Leaf) = { b.<ref>run(); l.<ref>run() } }",
            ),
        )
    }

    @Test
    fun `rename from the trait renames the implementations`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "Api.scala",
                "package api\ntrait Api { def <caret>run(n: Int): Int; def run(): Int; def size: Int }",
            ),
            TestFile(
                "src/impl/Impl.scala",
                "package impl\nimport api.Api\nclass Impl(val size: Int) extends Api { def <ref>run(n: Int) = n; "
                + "def run() = 0 }\n"
                + "object Main { val i = new Impl(size = 1); i.<ref>run(1); i.run(); i.size }",
            ),
        )
    }

    @Test
    fun `rename of a getter renames its setter`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.scala",
                "class A { def <caret>run: Int = 1; def <ref>run_=(v: Int): Unit = {} }\nobject B { val a = new A; "
                + "println(a.<ref>run); a.<ref>run = 2 }",
            ),
        )
    }

    @Test
    fun `rename of a getter renames the argument of the class that overrides it`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.scala",
                "trait A { def <caret>run: Int }\ncase class B(<ref>run: Int) extends A\nobject C { val b = "
                + "B(<ref>run = 1) }",
            ),
        )
    }

    @Test
    fun `rename of a getter to a name in backticks`() {
        val file = myFixture.configureByText(
            "a.scala",
            "class A { def <caret>run: Int = 1; def run_=(v: Int): Unit = {} }",
        )
        myFixture.renameElementAtCaret("`a b`")
        assertEquals(
            "class A { def `a b`: Int = 1; def `a b_=`(v: Int): Unit = {} }",
            file.text,
        )
    }

    @Test
    fun `rename of a member of two supertypes renames both`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.scala",
                "trait A { def <ref>run(): Unit }\ntrait B { def <ref>run(): Unit }\n"
                + "class C extends A with B { def <caret>run(): Unit = {} }\n"
                + "class D extends B { def <ref>run(): Unit = {} }",
            ),
        )
    }

    @Test
    fun `rename of a setter renames its getter`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.scala",
                "trait T { def <ref>run: Int; def <ref>run_=(v: Int): Unit }\nclass A extends T { def <ref>run: Int "
                + "= 1; def <caret>run_=(v: Int): Unit = {}; def run(a: Int, b: Int) = a }",
            ),
        )
    }

    @Test
    fun `the nearest supertype wins`() {
        check(TestFile(
            "Main.scala",
            """
            trait Base { def run(): Unit; def stop(): Unit }
            trait Middle extends Base { def <def>run(): Unit = () }
            class Leaf extends Middle { override def <ref>run(): Unit = (); def stop(): Unit = () }
        """,
        ))
    }

    @Test
    fun `usages of a member include its overrides`() {
        val file = setup()
        assertEquals(
            3,
            ReferencesSearch.search(all(file, "find")[0]).findAll().size,
        )
        assertEquals(
            3,
            ReferencesSearch.search(named(file, "size")).findAll().size,
        )
        assertEquals(
            2,
            ReferencesSearch.search(named(file, "name")).findAll().size,
        )
    }

    private fun all(
        file: PsiFile,
        name: String,
    ): List<ScalaNamed> {
        return PsiTreeUtil
            .findChildrenOfType(file, ScalaNamed::class.java)
            .filter { it.name == name }
    }

    private fun implementations(element: PsiElement): List<String> {
        return implementations(
            element,
        ) { it.text.substringBefore('{').substringBefore('=').substringBefore('\n').trim() }
    }

    private fun implFile(): PsiFile {
        return myFixture.configureFromTempProjectFile("src/impl/Impl.scala")
    }

    private fun overridden(member: PsiElement): List<String> {
        return (member.reference as PsiPolyVariantReference)
            .multiResolve(false)
            .mapNotNull { it.element }
            .map { it.text.substringBefore('=').trim() }
    }

    @IgnorableReturnValue
    private fun setup(): PsiFile {
        myFixture.addFileToProject("src/impl/Impl.scala", impl)
        return myFixture.addFileToProject("src/api/Repo.scala", api)
    }
}

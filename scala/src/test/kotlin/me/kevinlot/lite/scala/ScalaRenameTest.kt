package me.kevinlot.lite.scala

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class ScalaRenameTest : ScalaTestCase() {
    @Test
    fun `name offset is the name leaf`() {
        val file = parses(
            """
            @deprecated sealed abstract class Shape[A](private val limit: Int) { @inline final def label(size: Int): String = "x" }
            case object Empty
            object Tools { lazy val cache = 1; type Id = Int; val (left, right) = (1, 2) }
            enum E { case One }
        """,
        )
        val declarations = PsiTreeUtil.findChildrenOfType(file, ScalaNamed::class.java)
        assertEquals(
            listOf("Shape", "A", "limit", "label", "size", "Empty", "Tools", "cache", "Id", "left", "right", "E", "One"),
            declarations.map { it.name },
        )
        declarations.forEach { assertEquals(it.name, file.text.indexOf(it.name.orEmpty(), it.textRange.startOffset), it.textOffset) }
    }

    @Test
    fun `rename apply keeps the calls through the object`() {
        myFixture.configureByText(
            "Urls.scala",
            "class Urls(env: String)\nobject Urls {\n  def app<caret>ly(env: String): Urls = new Urls(env)\n  val a = Urls(\"dev\")\n  "
            + "val b = Urls.apply(\"dev\")\n}\n",
        )
        myFixture.renameElementAtCaret("of")
        myFixture.checkResult(
            "class Urls(env: String)\nobject Urls {\n  def of(env: String): Urls = new Urls(env)\n  val a = Urls(\"dev\")\n  val b = "
            + "Urls.of(\"dev\")\n}\n",
        )
    }

    @Test
    fun `rename class renames its companion`() {
        val main = myFixture.addFileToProject(
            "Main.scala",
            "import com.acme.Urls\nobject Main {\n  val a = Urls(\"dev\")\n  val b: Urls = new Urls(\"x\")\n  val c = Urls.default\n}\n",
        )
        myFixture.configureByText(
            "Urls.scala",
            "package com.acme\nclass Ur<caret>ls(env: String)\nobject Urls {\n  val default = \"dev\"\n  def apply(env: String): Urls = "
            + "new Urls(env)\n}\n",
        )
        myFixture.renameElementAtCaret("Hosts")
        myFixture.checkResult(
            "package com.acme\nclass Hosts(env: String)\nobject Hosts {\n  val default = \"dev\"\n  def apply(env: String): Hosts = new "
            + "Hosts(env)\n}\n",
        )
        assertEquals(
            "import com.acme.Hosts\nobject Main {\n  val a = Hosts(\"dev\")\n  val b: Hosts = new Hosts(\"x\")\n  val c = "
            + "Hosts.default\n}\n",
            main.text,
        )
    }

    @Test
    fun `rename class updates imports and types`() {
        val main = myFixture.addFileToProject(
            "Main.scala",
            "import com.acme.Deployer\nimport com.acme.{Deployer => D}\nobject Main {\n  val d: Deployer = new Deployer\n  val all: "
            + "List[Deployer] = Nil\n}\n",
        )
        myFixture.configureByText("Deployer.scala", "package com.acme\nclass Deplo<caret>yer { def self: Deployer = this }\n")
        myFixture.renameElementAtCaret("Releaser")
        myFixture.checkResult("package com.acme\nclass Releaser { def self: Releaser = this }\n")
        assertEquals(
            "import com.acme.Releaser\nimport com.acme.{Releaser => D}\nobject Main {\n  val d: Releaser = new Releaser\n  val all: "
            + "List[Releaser] = Nil\n}\n",
            main.text,
        )
    }

    @Test
    fun `rename local`() {
        myFixture.configureByText("a.scala", "def f() = {\n  val co<caret>unt = 0\n  println(s\"\$count \${count * 2}\")\n  count + 1\n}\n")
        myFixture.renameElementAtCaret("total")
        myFixture.checkResult("def f() = {\n  val total = 0\n  println(s\"\$total \${total * 2}\")\n  total + 1\n}\n")
    }

    @Test
    fun `rename method across files`() {
        val main = myFixture.addFileToProject(
            "Main.scala",
            "import com.acme.Deployer\nobject Main {\n  val d = new Deployer\n  d.deploy(\"prod\")\n  d deploy \"dev\"\n}\n",
        )
        myFixture.configureByText(
            "Deployer.scala",
            "package com.acme\nclass Deployer {\n  def dep<caret>loy(env: String) = env\n  def all() = { deploy(\"dev\"); "
            + "this.deploy(\"qa\") }\n}\n",
        )
        myFixture.renameElementAtCaret("release")
        myFixture.checkResult(
            "package com.acme\nclass Deployer {\n  def release(env: String) = env\n  def all() = { release(\"dev\"); "
            + "this.release(\"qa\") }\n}\n",
        )
        assertEquals(
            "import com.acme.Deployer\nobject Main {\n  val d = new Deployer\n  d.release(\"prod\")\n  d release \"dev\"\n}\n",
            main.text,
        )
    }

    @Test
    fun `rename parameter from a use`() {
        myFixture.configureByText(
            "a.scala",
            "object A {\n  def greet(who: String) = println(wh<caret>o)\n  val who = 1\n  greet(who = \"x\")\n}\n",
        )
        myFixture.renameElementAtCaret("name")
        myFixture.checkResult("object A {\n  def greet(name: String) = println(name)\n  val who = 1\n  greet(name = \"x\")\n}\n")
    }

    @Test
    fun `rename pattern variable`() {
        myFixture.configureByText("a.scala", "val r = x match {\n  case Some(va<caret>lue) if value > 0 => value\n  case value => 0\n}\n")
        myFixture.renameElementAtCaret("v")
        myFixture.checkResult("val r = x match {\n  case Some(v) if v > 0 => v\n  case value => 0\n}\n")
    }
}

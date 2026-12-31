package me.kevinlot.lite.scala

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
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
            listOf(
                "Shape",
                "A",
                "limit",
                "label",
                "size",
                "Empty",
                "Tools",
                "cache",
                "Id",
                "left",
                "right",
                "E",
                "One",
            ),
            declarations.map { it.name },
        )
        declarations.forEach { assertEquals(
            it.name,
            file.text.indexOf(
                it.name.orEmpty(),
                it.textRange.startOffset,
            ),
            it.textOffset,
        ) }
    }

    @Test
    fun `names in backticks`() {
        val validator = ScalaNamesValidator()
        listOf("size", "`type`", "`two words`", "`a-b`").forEach { assertTrue(it, validator.isIdentifier(it, project)) }
        listOf("two words", "``", "`a`b`").forEach { assertFalse(it, validator.isIdentifier(it, project)) }
    }

    @Test
    fun `rename a value to a name in backticks puts braces in a string`() {
        myFixture.configureByText(
            "a.scala",
            "object A { val <caret>x = 1; s\"\$x \${x}\"; x }",
        )
        myFixture.renameElementAtCaret("`two words`")
        myFixture.checkResult("object A { val `two words` = 1; s\"\${`two words`} \${`two words`}\"; `two words` }")
    }

    @Test
    fun `rename apply keeps the calls through the object`() {
        myFixture.checkRename(
            "apply",
            "of",
            TestFile(
                "Urls.scala",
                "class Urls(env: String)\nobject Urls {\n  def <caret>apply(env: String): Urls = new Urls(env)\n  "
                + "val a = "
                + "Urls(\"dev\")\n"
                + "  val b = Urls.<ref>apply(\"dev\")\n}\n",
            ),
        )
    }

    @Test
    fun `rename class renames its companion`() {
        myFixture.checkRename(
            "Urls",
            "Hosts",
            TestFile(
                "Main.scala",
                "import com.acme.<ref>Urls\nobject Main {\n  val a = <ref>Urls(\"dev\")\n  val b: <ref>Urls = new "
                + "<ref>Urls(\"x\")\n"
                + "  val c = <ref>Urls.default\n}\n",
            ),
            TestFile(
                "Urls.scala",
                "package com.acme\nclass <caret>Urls(env: String)\nobject <ref>Urls {\n  val default = \"dev\"\n"
                + "  def apply(env: String): <ref>Urls = new <ref>Urls(env)\n}\n",
            ),
        )
    }

    @Test
    fun `rename class updates imports and types`() {
        myFixture.checkRename(
            "Deployer",
            "Releaser",
            TestFile(
                "Main.scala",
                "import com.acme.<ref>Deployer\nimport com.acme.{<ref>Deployer => D}\nobject Main {\n"
                + "  val d: <ref>Deployer = new <ref>Deployer\n  val all: List[<ref>Deployer] = Nil\n}\n",
            ),
            TestFile(
                "Deployer.scala",
                "package com.acme\nclass <caret>Deployer { def self: <ref>Deployer = this }\n",
            ),
        )
    }

    @Test
    fun `rename local`() {
        myFixture.checkRename(
            "count",
            "total",
            TestFile(
                "a.scala",
                "def f() = {\n  val <caret>count = 0\n  println(s\"\$<ref>count \${<ref>count * 2}\")\n  <ref>count "
                + "+ 1\n}\n",
            ),
        )
    }

    @Test
    fun `rename member to a name in backticks`() {
        myFixture.checkRename(
            "size",
            "`type`",
            TestFile(
                "a.scala",
                "object O { def <caret>size = 1; val twice = <ref>size * 2 }",
            ),
        )
    }

    @Test
    fun `rename method across files`() {
        myFixture.checkRename(
            "deploy",
            "release",
            TestFile(
                "Main.scala",
                "import com.acme.Deployer\nobject Main {\n  val d = new Deployer\n  d.<ref>deploy(\"prod\")\n  d "
                + "<ref>deploy \"dev\"\n"
                + "}\n",
            ),
            TestFile(
                "Deployer.scala",
                "package com.acme\nclass Deployer {\n  def <caret>deploy(env: String) = env\n"
                + "  def all() = { <ref>deploy(\"dev\"); this.<ref>deploy(\"qa\") }\n}\n",
            ),
        )
    }

    @Test
    fun `rename parameter from a use`() {
        myFixture.checkRename(
            "who",
            "name",
            TestFile(
                "a.scala",
                "object A {\n  def greet(<ref>who: String) = println(<caret>who)\n  val who = 1\n  greet(<ref>who = "
                + "\"x\")\n}\n",
            ),
        )
    }

    @Test
    fun `rename pattern variable`() {
        myFixture.checkRename(
            "value",
            "v",
            TestFile(
                "a.scala",
                "val r = x match {\n  case Some(<caret>value) if <ref>value > 0 => <ref>value\n  case value => 0\n"
                + "}\n",
            ),
        )
    }
}

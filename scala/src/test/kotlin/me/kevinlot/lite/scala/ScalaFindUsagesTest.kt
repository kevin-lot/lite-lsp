package me.kevinlot.lite.scala

import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import me.kevinlot.lite.core.parses

/** Find Usages and its scopes. */
class ScalaFindUsagesTest : ScalaTestCase() {
    fun `test find usages of a class`() {
        myFixture.addFileToProject("Main.scala", "import com.acme.Deployer\nobject Main { val d: Deployer = new Deployer }\n")
        val file = myFixture.addFileToProject("src/com/acme/Deployer.scala", "package com.acme\nclass Deployer\n")
        assertEquals(3, usages(named(file, "Deployer")))
    }

    fun `test find usages of a local stay in its scope`() {
        val file = myFixture.configureByText("a.scala", "object A {\n  def f() = { val x = 1; x + x }\n  def g() = { val x = 2; x }\n}\n")
        val x = named(file, "x")
        assertEquals(2, ReferencesSearch.search(x).findAll().size)
        assertTrue(x.useScope is LocalSearchScope)
    }

    fun `test find usages of a method`() {
        myFixture.addFileToProject(
            "Main.scala",
            "import com.acme.Deployer\nobject Main {\n  val d = new Deployer\n  d.deploy(\"a\")\n  d.deploy(\"b\")\n  deploy(\"not this one\")\n}\n",
        )
        val file = myFixture.addFileToProject(
            "src/com/acme/Deployer.scala",
            "package com.acme\nclass Deployer {\n  def deploy(env: String) = env\n  def all() = deploy(\"c\")\n}\n",
        )
        assertEquals(3, usages(named(file, "deploy")))
    }

    fun `test find usages of a val through an object`() {
        myFixture.addFileToProject(
            "Main.scala",
            "import config.Settings\nimport config.Settings.users\nobject Main { val a = Settings.users + users }\n",
        )
        val file = myFixture.addFileToProject("config/Settings.scala", "package config\nobject Settings { val users = 10 }\n")
        assertEquals(3, usages(named(file, "users")))
    }

    fun `test use scopes`() {
        val file =
            parses(
                """
            class A(plain: Int, val shown: Int) {
              private val secret = 1
              val open = 2
              private def hidden(arg: Int) = arg
              def visible(named: Int) = xs.map(item => item + named)
              def loop() = for (each <- xs) yield each match { case found => found }
            }
        """,
            )
        val local = listOf("plain", "secret", "hidden", "arg", "item", "each", "found")
        val global = listOf("A", "shown", "open", "visible", "named", "loop")
        local.forEach { assertTrue(it, named(file, it).useScope is LocalSearchScope) }
        global.forEach { assertFalse(it, named(file, it).useScope is LocalSearchScope) }
    }

    private fun usages(element: PsiElement): Int = ReferencesSearch.search(element, GlobalSearchScope.projectScope(project)).findAll().size
}

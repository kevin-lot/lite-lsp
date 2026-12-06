package me.kevinlot.lite.groovy

import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch

/** Find Usages and its scopes. */
class GroovyFindUsagesTest : GroovyTestCase() {
    fun `test find usages of a binding`() {
        val file = myFixture.configureByText("Jenkinsfile", "TAG = 'a'\nnode { echo TAG; echo \"\$TAG\" }\nTAG = 'b'\n")
        assertEquals(3, ReferencesSearch.search(named(file, "TAG")).findAll().size)
    }

    fun `test find usages of a class`() {
        myFixture.addFileToProject("main.groovy", "import com.acme.Deployer\nDeployer d = new Deployer()\n")
        val file = myFixture.addFileToProject("src/com/acme/Deployer.groovy", "package com.acme\nclass Deployer { }\n")
        assertEquals(3, usages(named(file, "Deployer")))
    }

    fun `test find usages of a local stay in its scope`() {
        val file = myFixture.configureByText("a.groovy", "def f() { def x = 1; x + x }\ndef g() { def x = 2; x }\n")
        val x = named(file, "x")
        assertEquals(2, ReferencesSearch.search(x).findAll().size)
        assertTrue(x.useScope is com.intellij.psi.search.LocalSearchScope)
    }

    fun `test find usages of a method`() {
        myFixture.addFileToProject(
            "main.groovy",
            "import com.acme.Deployer\nDeployer d = new Deployer()\nd.deploy('a')\nd.deploy('b')\ndeploy('not this one')\n",
        )
        val file = myFixture.addFileToProject(
            "src/com/acme/Deployer.groovy",
            "package com.acme\nclass Deployer {\n  def deploy(env) { }\n  def all() { deploy('c') }\n}\n",
        )
        assertEquals(3, usages(named(file, "deploy")))
    }

    fun `test find usages of a step`() {
        myFixture.addFileToProject("Jenkinsfile", "node { deployApp env: 'prod' }\ndeployApp(env: 'dev')\n")
        val step = myFixture.addFileToProject("vars/deployApp.groovy", "def call(Map args) { }\n")
        assertEquals(2, usages(named(step, "call")))
        assertEquals(2, usages(step))
    }

    private fun usages(element: PsiElement): Int = ReferencesSearch.search(element, GlobalSearchScope.projectScope(project)).findAll().size
}

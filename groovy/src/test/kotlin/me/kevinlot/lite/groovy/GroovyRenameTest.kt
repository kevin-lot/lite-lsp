package me.kevinlot.lite.groovy

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class GroovyRenameTest : GroovyTestCase() {
    @Test
    fun `name offset is the name leaf`() {
        val file =
            parses(
                "a.groovy",
                "@Deprecated class Shape { private static final int limit = 1\n  @Override String label(int size) { 'x' } }\nenum E { ONE }\ntrait T { }",
            )
        val declarations = PsiTreeUtil.findChildrenOfType(file, GroovyNamed::class.java)
        assertEquals(listOf("Shape", "limit", "label", "size", "E", "ONE", "T"), declarations.map { it.name })
        declarations.forEach { assertEquals(it.name, file.text.indexOf(it.name.orEmpty(), it.textRange.startOffset), it.textOffset) }
    }

    @Test
    fun `rename binding`() {
        myFixture.configureByText("Jenkinsfile", "TAG = 'a'\nnode { echo T<caret>AG }\nTAG = 'b'\n")
        myFixture.renameElementAtCaret("VERSION")
        myFixture.checkResult("VERSION = 'a'\nnode { echo VERSION }\nVERSION = 'b'\n")
    }

    @Test
    fun `rename class updates imports and types`() {
        val main = myFixture.addFileToProject(
            "main.groovy",
            "import com.acme.Deployer\nDeployer d = new Deployer()\nList<Deployer> all = []\n",
        )
        myFixture.configureByText("Deployer.groovy", "package com.acme\nclass Deplo<caret>yer { Deployer self() { this } }\n")
        myFixture.renameElementAtCaret("Releaser")
        myFixture.checkResult("package com.acme\nclass Releaser { Releaser self() { this } }\n")
        assertEquals("import com.acme.Releaser\nReleaser d = new Releaser()\nList<Releaser> all = []\n", main.text)
    }

    @Test
    fun `rename loaded file`() {
        val pipeline = myFixture.addFileToProject("Jenkinsfile", "def d = load 'ci/deploy.groovy'\n")
        val script = myFixture.addFileToProject("ci/deploy.groovy", "def run() { }\n")
        myFixture.renameElement(script, "release.groovy")
        assertEquals("def d = load 'ci/release.groovy'\n", pipeline.text)
    }

    @Test
    fun `rename local`() {
        myFixture.configureByText("a.groovy", "def co<caret>unt = 0\ncount = count + 1\nprintln \"\$count \${count * 2}\"\n")
        myFixture.renameElementAtCaret("total")
        myFixture.checkResult("def total = 0\ntotal = total + 1\nprintln \"\$total \${total * 2}\"\n")
    }

    @Test
    fun `rename method across files`() {
        val main = myFixture.addFileToProject("main.groovy", "import com.acme.Deployer\nDeployer d = new Deployer()\nd.deploy('prod')\n")
        myFixture.configureByText(
            "Deployer.groovy",
            "package com.acme\nclass Deployer {\n  def dep<caret>loy(env) { }\n  def all() { deploy('dev'); this.deploy('qa') }\n}\n",
        )
        myFixture.renameElementAtCaret("release")
        myFixture.checkResult(
            "package com.acme\nclass Deployer {\n  def release(env) { }\n  def all() { release('dev'); this.release('qa') }\n}\n",
        )
        assertEquals("import com.acme.Deployer\nDeployer d = new Deployer()\nd.release('prod')\n", main.text)
    }

    @Test
    fun `rename parameter from a use`() {
        myFixture.configureByText("a.groovy", "def greet(who) { println wh<caret>o }\ndef who = 1\n")
        myFixture.renameElementAtCaret("name")
        myFixture.checkResult("def greet(name) { println name }\ndef who = 1\n")
    }

    @Test
    fun `rename step file`() {
        val pipeline = myFixture.addFileToProject("Jenkinsfile", "node { deployApp env: 'prod' }\n")
        val step = myFixture.addFileToProject("vars/deployApp.groovy", "def call(Map args) { }\n")
        myFixture.renameElement(step, "releaseApp.groovy")
        assertEquals("node { releaseApp env: 'prod' }\n", pipeline.text)
    }
}

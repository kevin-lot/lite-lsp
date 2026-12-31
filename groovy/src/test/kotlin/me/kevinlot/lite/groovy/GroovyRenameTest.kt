package me.kevinlot.lite.groovy

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class GroovyRenameTest : GroovyTestCase() {
    @Test
    fun `name offset is the name leaf`() {
        val file = parses(
            "a.groovy",
            "@Deprecated class Shape { private static final int limit = 1\n  @Override String label(int size) { 'x' "
            + "} }\nenum E { ONE "
            + "}\ntrait T { }",
        )
        val declarations = PsiTreeUtil.findChildrenOfType(file, GroovyNamed::class.java)
        assertEquals(
            listOf(
                "Shape",
                "limit",
                "label",
                "size",
                "E",
                "ONE",
                "T",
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
    fun `rename binding`() {
        myFixture.checkRename(
            "TAG",
            "VERSION",
            TestFile(
                "Jenkinsfile",
                "<ref>TAG = 'a'\nnode { echo <caret>TAG }\n<ref>TAG = 'b'\n",
            ),
        )
    }

    @Test
    fun `rename class updates imports and types`() {
        myFixture.checkRename(
            "Deployer",
            "Releaser",
            TestFile(
                "main.groovy",
                "import com.acme.<ref>Deployer\n<ref>Deployer d = new <ref>Deployer()\nList<<ref>Deployer> all = "
                + "[]\n",
            ),
            TestFile(
                "Deployer.groovy",
                "package com.acme\nclass <caret>Deployer { <ref>Deployer self() { this } }\n",
            ),
        )
    }

    @Test
    fun `rename loaded file`() {
        val pipeline = myFixture.addFileToProject(
            "Jenkinsfile",
            "def d = load 'ci/deploy.groovy'\n",
        )
        val script = myFixture.addFileToProject("ci/deploy.groovy", "def run() { }\n")
        myFixture.renameElement(script, "release.groovy")
        assertEquals(
            "def d = load 'ci/release.groovy'\n",
            pipeline.text,
        )
    }

    @Test
    fun `rename loaded file with no folder`() {
        val pipeline = myFixture.addFileToProject(
            "Jenkinsfile",
            "def d = load 'deploy.groovy'\n",
        )
        val script = myFixture.addFileToProject("deploy.groovy", "def run() { }\n")
        myFixture.renameElement(script, "release.groovy")
        assertEquals(
            "def d = load 'release.groovy'\n",
            pipeline.text,
        )
    }

    @Test
    fun `rename local`() {
        myFixture.checkRename(
            "count",
            "total",
            TestFile(
                "a.groovy",
                "def <caret>count = 0\n<ref>count = <ref>count + 1\nprintln \"\$<ref>count \${<ref>count * 2}\"\n",
            ),
        )
    }

    @Test
    fun `rename method across files`() {
        myFixture.checkRename(
            "deploy",
            "release",
            TestFile(
                "main.groovy",
                "import com.acme.Deployer\nDeployer d = new Deployer()\nd.<ref>deploy('prod')\n",
            ),
            TestFile(
                "Deployer.groovy",
                "package com.acme\nclass Deployer {\n  def <caret>deploy(env) { }\n"
                + "  def all() { <ref>deploy('dev'); this.<ref>deploy('qa') }\n}\n",
            ),
        )
    }

    @Test
    fun `rename parameter from a use`() {
        myFixture.checkRename(
            "who",
            "name",
            TestFile(
                "a.groovy",
                "def greet(<ref>who) { println <caret>who }\ndef who = 1\n",
            ),
        )
    }

    @Test
    fun `rename step file`() {
        val pipeline = myFixture.addFileToProject(
            "Jenkinsfile",
            "node { deployApp env: 'prod' }\n",
        )
        val step = myFixture.addFileToProject(
            "vars/deployApp.groovy",
            "def call(Map args) { }\n",
        )
        myFixture.renameElement(step, "releaseApp.groovy")
        assertEquals(
            "node { releaseApp env: 'prod' }\n",
            pipeline.text,
        )
    }
}

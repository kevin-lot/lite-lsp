package me.kevinlot.lite.groovy

import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.parses
import java.io.File

/** Ctrl/Cmd+Click: what each reference resolves to. */
class GroovyResolveTest : GroovyTestCase() {
    private fun referenceAt(
        file: PsiFile,
        offset: Int,
    ): PsiPolyVariantReference {
        return generateSequence(file.findElementAt(offset)) { it.parent }
            .takeWhile { it !is PsiFile }
            .flatMap { it.references.asSequence() }
            .firstOrNull { it.rangeInElement.shiftRight(it.element.textRange.startOffset).containsOffset(offset) }
            as? PsiPolyVariantReference
        ?:
        error("no reference at <ref>")
    }

    private fun unresolved(code: String) = resolve.none("main.groovy" to code)

    fun `test local`() = one("def <def>x = 1\nprintln <ref>x")

    fun `test typed local`() = one("String <def>name = 'a'\nprintln(<ref>name)")

    fun `test local declared after the use is not visible`() = unresolved("def f = { <ref>later }\nf()\nif (true) { def later = 1 }")

    fun `test shadowing in a nested block`() = one("def x = 1\nif (true) {\n  def <def>x = 2\n  println <ref>x\n}")

    fun `test local is not visible in its own initializer`() = one("def <def>x = 1\nif (x) { def x = <ref>x + 1 }")

    fun `test it inside a string is that of the closure`() = one("list.collect <def>{ \"at \${<ref>it.name}\" }")

    fun `test variable named after a contextual keyword`() = one("def <def>record = 1\ndef var = 2\nprintln <ref>record + var")

    fun `test second variable of a declaration`() = one("int a = 1, <def>b = 2\nprintln <ref>b")

    fun `test multiple assignment`() = one("def (a, <def>b) = [1, 2]\nprintln a + <ref>b")

    fun `test parameter`() = one("def greet(String <def>who, int n) {\n  return 'hi ' + <ref>who\n}")

    fun `test parameter default sees an earlier parameter`() = one("def f(<def>a, b = <ref>a) { b }")

    fun `test closure parameter`() = one("[1].each { <def>n -> println <ref>n }")

    fun `test typed closure parameter`() = one("def add = { int p, int <def>q -> p + <ref>q }")

    fun `test implicit it`() = one("[1].each <def>{ println <ref>it }")

    fun `test implicit it of the outer closure`() = one("[1].each <def>{ [2].each { x -> println <ref>it } }")

    fun `test lambda parameter`() = one("def f = (<def>a, b) -> <ref>a + b")

    fun `test for in variable`() = one("for (<def>item in [1, 2]) { println <ref>item }")

    fun `test typed for variable`() = one("for (String <def>s : names) println <ref>s")

    fun `test classic for variable`() = one("for (int <def>i = 0; i < 3; i++) { println <ref>i }")

    fun `test catch parameter`() = one("try { } catch (Exception <def>e) { println <ref>e }")

    fun `test resource variable`() = one("try (def <def>r = open()) { <ref>r.read() }")

    fun `test local after a label`() = one("def test() {\n  given:\n  def <def>x = 1\n  expect:\n  <ref>x == 1\n}")

    fun `test name inside a string`() = one("def <def>who = 'x'\nprintln \"hi \$<ref>who\"")

    fun `test name inside a string expression`() = one("def <def>who = 'x'\nprintln \"hi \${<ref>who.size()}\"")

    fun `test path inside a string`() = one("class P { String <def>name }\nP p = new P()\nprintln \"hi \$p.<ref>name!\"")

    fun `test closure inside a string`() = one("def xs = []\nprintln \"\${xs.collect { <def>v -> <ref>v * 2 }}\"")

    fun `test named argument label is no reference`() {
        val file = parses("a.groovy", "def name = 1\nfoo(name: 2)")
        assertEquals(listOf("foo"), PsiTreeUtil.findChildrenOfType(file, GroovyNameRef::class.java).map { it.text })
    }

    fun `test script method`() = one("def <def>build(target) { }\n<ref>build('x')")

    fun `test script method declared later`() = one("<ref>build 'x'\nvoid <def>build(String target) { }")

    fun `test overload by argument count`() = one("def f(a) { }\ndef <def>f(a, b) { }\n<ref>f(1, 2)")

    fun `test argument count never drops every candidate`() = one("def <def>f(a) { }\n<ref>f(1, 2, 3)")

    fun `test named arguments count as one map`() = one("def f() { }\ndef <def>f(Map args) { }\n<ref>f name: 'x', size: 2")

    fun `test trailing closure counts as an argument`() = one("def f(a) { }\ndef <def>f(a, Closure body) { }\n<ref>f(1) { }")

    fun `test script variable used in a method declared before`() {
        one("def use() { <ref>config }\n@groovy.transform.Field def <def>config = [:]")
    }

    fun `test binding`() = one("<def>version = '1.0'\nprintln <ref>version")

    fun `test binding assigned in a closure`() = one("node {\n  <def>TAG = sh(script: 'git describe')\n}\necho \"\$<ref>TAG\"")

    fun `test later assignment refers to the first`() = one("<def>count = 0\n<ref>count = count + 1")

    fun `test declared variable is no binding`() = one("def <def>x = 1\n<ref>x = 2")

    fun `test this in a script`() = one("def <def>helper() { }\nthis.<ref>helper()")

    fun `test unknown name`() = unresolved("println <ref>env")

    fun `test field through implicit this`() = one("class A {\n  int <def>count\n  def inc() { <ref>count++ }\n}")

    fun `test field through this`() = one("class A {\n  int <def>count\n  A(int count) { this.<ref>count = count }\n}")

    fun `test field declared after the method`() = one("class A {\n  def get() { <ref>cache }\n  private Map <def>cache = [:]\n}")

    fun `test parameter shadows a field`() = one("class A {\n  int n\n  def set(int <def>n) { this.n = <ref>n }\n}")

    fun `test method of the class`() = one("class A {\n  def <def>helper() { }\n  def run() { <ref>helper() }\n}")

    fun `test method of the outer class`() = one("class A {\n  def <def>helper() { }\n  class B { def run() { <ref>helper() } }\n}")

    fun `test call prefers a method over a field`() = one("class A {\n  def run\n  def <def>run() { }\n  def go() { <ref>run() }\n}")

    fun `test inherited method`() = one("class Base { def <def>log(m) { } }\nclass A extends Base { def run() { <ref>log('x') } }")

    fun `test method of a trait`() {
        one("trait Named { String <def>label() { 'n' } }\nclass A implements Named { def run() { <ref>label() } }")
    }

    fun `test super`() = one("class Base { def <def>run() { } }\nclass A extends Base { def run() { super.<ref>run() } }")

    fun `test class in the same file`() = one("class <def>Point { }\ndef p = new <ref>Point()")

    fun `test class as a type`() = one("class <def>Point { }\n<ref>Point origin = null")

    fun `test class in generics`() = one("class <def>Point { }\nList<<ref>Point> points = []")

    fun `test nested class`() = one("class A {\n  static class <def>Builder { }\n  def make() { new <ref>Builder() }\n}")

    fun `test qualified nested class`() = one("class A { static class <def>Builder { } }\ndef b = new A.<ref>Builder()")

    fun `test enum constant`() = one("enum Color { RED, <def>GREEN }\ndef c = Color.<ref>GREEN")

    fun `test member of a declared type`() = one("class P { def <def>move() { } }\nP p = make()\np.<ref>move()")

    fun `test member of a new expression`() = one("class P { int <def>x }\ndef p = new P()\nprintln p.<ref>x")

    fun `test member of a typed parameter`() = one("class P { int <def>x }\ndef show(P p) { p?.<ref>x }")

    fun `test member of a typed field`() {
        one("class P { int <def>x }\nclass A {\n  P origin\n  def show() { origin.<ref>x + this.origin.x }\n}")
    }

    fun `test static member`() = one("class U { static def <def>trim(s) { s } }\nU.<ref>trim(' x ')")

    fun `test member through a declared return type`() = one("class P { int <def>x }\nP make() { new P() }\nmake().<ref>x")

    fun `test property read through its getter`() = one("class P { String <def>getName() { 'p' } }\nP p = new P()\np.<ref>name")

    fun `test method pointer`() = one("class P { def <def>move() { } }\nP p = new P()\ndef m = p.&<ref>move")

    fun `test member of an untyped value is unresolved`() = unresolved("class P { int x }\ndef p = make()\np.<ref>x")

    fun `test imported class`() = check(
        "src/com/acme/Deployer.groovy" to "package com.acme\nclass <def>Deployer { }",
        "main.groovy" to "import com.acme.Deployer\nnew <ref>Deployer()",
    )

    fun `test import statement`() = check(
        "src/com/acme/Deployer.groovy" to "package com.acme\nclass <def>Deployer { }",
        "main.groovy" to "import com.acme.<ref>Deployer",
    )

    fun `test import alias`() = check(
        "src/com/acme/Deployer.groovy" to "package com.acme\nclass <def>Deployer { }",
        "main.groovy" to "import com.acme.Deployer as D\nnew <ref>D()",
    )

    fun `test star import`() = check(
        "src/com/acme/Deployer.groovy" to "package com.acme\nclass <def>Deployer { }",
        "main.groovy" to "import com.acme.*\n<ref>Deployer d = null",
    )

    fun `test same package`() = check(
        "src/com/acme/Deployer.groovy" to "package com.acme\nclass <def>Deployer { }",
        "src/com/acme/Main.groovy" to "package com.acme\nclass Main { <ref>Deployer d }",
    )

    fun `test another package is not visible without an import`() {
        myFixture.addFileToProject("src/com/acme/Deployer.groovy", "package com.acme\nclass Deployer { }")
        unresolved("new <ref>Deployer()")
    }

    fun `test fully qualified class`() = check(
        "src/com/acme/Deployer.groovy" to "package com.acme\nclass <def>Deployer { }",
        "main.groovy" to "def d = new com.acme.<ref>Deployer()",
    )

    fun `test member of an imported class`() = check(
        "src/com/acme/Deployer.groovy" to "package com.acme\nclass Deployer { def <def>deploy(env) { } }",
        "main.groovy" to "import com.acme.Deployer\ndef d = new Deployer()\nd.<ref>deploy('prod')",
    )

    fun `test static import`() = check(
        "src/com/acme/Util.groovy" to "package com.acme\nclass Util { static def <def>slug(s) { s } }",
        "main.groovy" to "import static com.acme.Util.slug\n<ref>slug('A b')",
    )

    fun `test static star import`() = check(
        "src/com/acme/Util.groovy" to "package com.acme\nclass Util { static final int <def>LIMIT = 3 }",
        "main.groovy" to "import static com.acme.Util.*\nprintln <ref>LIMIT",
    )

    fun `test inherited member across files`() = check(
        "src/com/acme/Base.groovy" to "package com.acme\nclass Base { def <def>log(m) { } }",
        "src/com/acme/Job.groovy" to "package com.acme\nclass Job extends Base { def run() { <ref>log 'x' } }",
    )

    fun `test step with a call method`() = check(
        "vars/deployApp.groovy" to "def <def>call(Map args) { echo args.env }",
        "Jenkinsfile" to "node { <ref>deployApp env: 'prod' }",
    )

    fun `test step chooses the call method by argument count`() = check(
        "vars/notify.groovy" to "def call() { }\ndef <def>call(String message) { }",
        "Jenkinsfile" to "<ref>notify('done')",
    )

    fun `test step without a call method`() = resolve.toFile(
        "vars/settings.groovy",
        "vars/settings.groovy" to "class X { }",
        "Jenkinsfile" to "<ref>settings()",
    )

    fun `test local method wins over a step`() = check(
        "vars/build.groovy" to "def call() { }",
        "Jenkinsfile" to "def <def>build() { }\n<ref>build()",
    )

    fun `test a name that is not called is no step`() {
        myFixture.addFileToProject("vars/deployApp.groovy", "def call() { }")
        unresolved("println <ref>deployApp")
    }

    fun `test load`() = resolve.toFile(
        "ci/deploy.groovy",
        "ci/deploy.groovy" to "def run() { }",
        "Jenkinsfile" to "def d = load '<ref>ci/deploy.groovy'",
    )

    fun `test load relative to the file`() = resolve.toFile(
        "ci/deploy.groovy",
        "ci/deploy.groovy" to "def run() { }",
        "ci/main.groovy" to "load('<ref>deploy.groovy')",
    )

    fun `test apply from`() = resolve.toFile(
        "gradle/lint.gradle",
        "gradle/lint.gradle" to "task lint { }",
        "build.gradle" to "apply from: '<ref>gradle/lint.gradle'",
    )

    fun `test apply plugin is no path`() {
        val file = parses("build.gradle", "apply plugin: 'java'\nprintln 'x.gradle'")
        assertEmpty(PsiTreeUtil.findChildrenOfType(file, GroovyLiteral::class.java).flatMap { it.references.toList() })
    }

    /** What `playground/README.md` promises for `playground/pipeline`. */
    fun `test playground sample`() {
        val root = File("../playground/pipeline")
        root.walkTopDown().filter { it.isFile }.forEach { myFixture.addFileToProject(it.relativeTo(root).path, it.readText()) }

        fun target(
            path: String,
            snippet: String,
        ): String? {
            val file = myFixture.configureFromTempProjectFile(path)
            assertNull(firstError(file))
            val found = referenceAt(file, file.text.indexOf(snippet)).multiResolve(false).singleOrNull()?.element ?: return null
            return "${found.containingFile.name}: ${found.text.lineSequence().first()}"
        }
        assertEquals("deployApp.groovy: def call(Map args) {", target("Jenkinsfile", "deployApp env"))
        assertEquals("Release.groovy: class Release implements Serializable {", target("Jenkinsfile", "Release(version)"))
        assertEquals("Release.groovy: String tag() {", target("Jenkinsfile", "tag()}"))
        assertEquals("Jenkinsfile: version", target("Jenkinsfile", "version.split"))
        assertEquals("Jenkinsfile: target", target("Jenkinsfile", "target, version"))
        assertEquals("Jenkinsfile: { echo \"deployed to \$it\" }", target("Jenkinsfile", "it\" }"))
        assertTrue(target("Jenkinsfile", "ci/notify.groovy").orEmpty().startsWith("notify.groovy"))
        assertTrue(target("build.gradle", "gradle/versions.gradle").orEmpty().startsWith("versions.gradle"))
        assertEquals("build.gradle: sharedLibrary = ['src', 'vars']", target("build.gradle", "sharedLibrary }"))
        assertEquals("Release.groovy: boolean isStable() {", target("vars/deployApp.groovy", "isStable"))
        assertEquals("Release.groovy: ATTEMPTS = 3", target("vars/deployApp.groovy", "ATTEMPTS"))
        assertEquals("Release.groovy: private boolean snapshot() {", target("src/playground/ci/Release.groovy", "snapshot()"))
    }
}

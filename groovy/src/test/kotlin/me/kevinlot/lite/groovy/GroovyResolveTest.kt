package me.kevinlot.lite.groovy

import com.intellij.psi.util.PsiTreeUtil
import java.io.File
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.parses
import me.kevinlot.lite.core.referenceAt
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Ctrl/Cmd+Click: what each reference resolves to. */
@RunWith(JUnit4::class)
class GroovyResolveTest : GroovyTestCase() {
    @Test
    fun `a name that is not called is no step`() {
        myFixture.addFileToProject(
            "vars/deployApp.groovy",
            "def call() { }",
        )
        unresolved("println <ref>deployApp")
    }

    @Test
    fun `another package is not visible without an import`() {
        myFixture.addFileToProject(
            "src/com/acme/Deployer.groovy",
            "package com.acme\nclass Deployer { }",
        )
        unresolved("new <ref>Deployer()")
    }

    @Test
    fun `apply from`() {
        resolve.toFile(
            "gradle/lint.gradle",
            TestFile("gradle/lint.gradle", "task lint { }"),
            TestFile(
                "build.gradle",
                "apply from: '<ref>gradle/lint.gradle'",
            ),
        )
    }

    @Test
    fun `apply plugin is no path`() {
        val file = parses(
            "build.gradle",
            "apply plugin: 'java'\nprintln 'x.gradle'",
        )
        assertEmpty(PsiTreeUtil.findChildrenOfType(file, GroovyLiteral::class.java).flatMap { it.references.toList() })
    }

    @Test
    fun `argument count never drops every candidate`() {
        one("def <def>f(a) { }\n<ref>f(1, 2, 3)")
    }

    @Test
    fun `binding`() {
        one("<def>version = '1.0'\nprintln <ref>version")
    }

    @Test
    fun `binding assigned in a closure`() {
        one("node {\n  <def>TAG = sh(script: 'git describe')\n}\necho \"\$<ref>TAG\"")
    }

    @Test
    fun `call prefers a method over a field`() {
        one("class A {\n  def run\n  def <def>run() { }\n  def go() { <ref>run() }\n}")
    }

    @Test
    fun `catch parameter`() {
        one("try { } catch (Exception <def>e) { println <ref>e }")
    }

    @Test
    fun `class as a type`() {
        one("class <def>Point { }\n<ref>Point origin = null")
    }

    @Test
    fun `class in generics`() {
        one("class <def>Point { }\nList<<ref>Point> points = []")
    }

    @Test
    fun `class in the same file`() {
        one("class <def>Point { }\ndef p = new <ref>Point()")
    }

    @Test
    fun `classic for variable`() {
        one("for (int <def>i = 0; i < 3; i++) { println <ref>i }")
    }

    @Test
    fun `closure inside a string`() {
        one("def xs = []\nprintln \"\${xs.collect { <def>v -> <ref>v * 2 }}\"")
    }

    @Test
    fun `closure parameter`() {
        one("[1].each { <def>n -> println <ref>n }")
    }

    @Test
    fun `declared variable is no binding`() {
        one("def <def>x = 1\n<ref>x = 2")
    }

    @Test
    fun `enum constant`() {
        one("enum Color { RED, <def>GREEN }\ndef c = Color.<ref>GREEN")
    }

    @Test
    fun `field declared after the method`() {
        one("class A {\n  def get() { <ref>cache }\n  private Map <def>cache = [:]\n}")
    }

    @Test
    fun `field through implicit this`() {
        one("class A {\n  int <def>count\n  def inc() { <ref>count++ }\n}")
    }

    @Test
    fun `field through this`() {
        one("class A {\n  int <def>count\n  A(int count) { this.<ref>count = count }\n}")
    }

    @Test
    fun `for in variable`() {
        one("for (<def>item in [1, 2]) { println <ref>item }")
    }

    @Test
    fun `fully qualified class`() {
        check(
            TestFile(
                "src/com/acme/Deployer.groovy",
                "package com.acme\nclass <def>Deployer { }",
            ),
            TestFile(
                "main.groovy",
                "def d = new com.acme.<ref>Deployer()",
            ),
        )
    }

    @Test
    fun `implicit it`() {
        one("[1].each <def>{ println <ref>it }")
    }

    @Test
    fun `implicit it of the outer closure`() {
        one("[1].each <def>{ [2].each { x -> println <ref>it } }")
    }

    @Test
    fun `import alias`() {
        check(
            TestFile(
                "src/com/acme/Deployer.groovy",
                "package com.acme\nclass <def>Deployer { }",
            ),
            TestFile(
                "main.groovy",
                "import com.acme.Deployer as D\nnew <ref>D()",
            ),
        )
    }

    @Test
    fun `import statement`() {
        check(
            TestFile(
                "src/com/acme/Deployer.groovy",
                "package com.acme\nclass <def>Deployer { }",
            ),
            TestFile(
                "main.groovy",
                "import com.acme.<ref>Deployer",
            ),
        )
    }

    @Test
    fun `imported class`() {
        check(
            TestFile(
                "src/com/acme/Deployer.groovy",
                "package com.acme\nclass <def>Deployer { }",
            ),
            TestFile(
                "main.groovy",
                "import com.acme.Deployer\nnew <ref>Deployer()",
            ),
        )
    }

    @Test
    fun `inherited member across files`() {
        check(
            TestFile(
                "src/com/acme/Base.groovy",
                "package com.acme\nclass Base { def <def>log(m) { } }",
            ),
            TestFile(
                "src/com/acme/Job.groovy",
                "package com.acme\nclass Job extends Base { def run() { <ref>log 'x' } }",
            ),
        )
    }

    @Test
    fun `inherited method`() {
        one("class Base { def <def>log(m) { } }\nclass A extends Base { def run() { <ref>log('x') } }")
    }

    @Test
    fun `it inside a string is that of the closure`() {
        one("list.collect <def>{ \"at \${<ref>it.name}\" }")
    }

    @Test
    fun `lambda parameter`() {
        one("def f = (<def>a, b) -> <ref>a + b")
    }

    @Test
    fun `later assignment refers to the first`() {
        one("<def>count = 0\n<ref>count = count + 1")
    }

    @Test
    fun `load`() {
        resolve.toFile(
            "ci/deploy.groovy",
            TestFile("ci/deploy.groovy", "def run() { }"),
            TestFile(
                "Jenkinsfile",
                "def d = load '<ref>ci/deploy.groovy'",
            ),
        )
    }

    @Test
    fun `load relative to the file`() {
        resolve.toFile(
            "ci/deploy.groovy",
            TestFile("ci/deploy.groovy", "def run() { }"),
            TestFile(
                "ci/main.groovy",
                "load('<ref>deploy.groovy')",
            ),
        )
    }

    @Test
    fun `local`() {
        one("def <def>x = 1\nprintln <ref>x")
    }

    @Test
    fun `local after a label`() {
        one("def test() {\n  given:\n  def <def>x = 1\n  expect:\n  <ref>x == 1\n}")
    }

    @Test
    fun `local declared after the use is not visible`() {
        unresolved("def f = { <ref>later }\nf()\nif (true) { def later = 1 }")
    }

    @Test
    fun `local is not visible in its own initializer`() {
        one("def <def>x = 1\nif (x) { def x = <ref>x + 1 }")
    }

    @Test
    fun `local method wins over a step`() {
        check(
            TestFile("vars/build.groovy", "def call() { }"),
            TestFile(
                "Jenkinsfile",
                "def <def>build() { }\n<ref>build()",
            ),
        )
    }

    @Test
    fun `member of a declared type`() {
        one("class P { def <def>move() { } }\nP p = make()\np.<ref>move()")
    }

    @Test
    fun `member of a new expression`() {
        one("class P { int <def>x }\ndef p = new P()\nprintln p.<ref>x")
    }

    @Test
    fun `member of a typed field`() {
        one("class P { int <def>x }\nclass A {\n  P origin\n  def show() { origin.<ref>x + this.origin.x }\n}")
    }

    @Test
    fun `member of a typed parameter`() {
        one("class P { int <def>x }\ndef show(P p) { p?.<ref>x }")
    }

    @Test
    fun `member of an imported class`() {
        check(
            TestFile(
                "src/com/acme/Deployer.groovy",
                "package com.acme\nclass Deployer { def <def>deploy(env) { } }",
            ),
            TestFile(
                "main.groovy",
                "import com.acme.Deployer\ndef d = new Deployer()\nd.<ref>deploy('prod')",
            ),
        )
    }

    @Test
    fun `member of an untyped value is unresolved`() {
        unresolved("class P { int x }\ndef p = make()\np.<ref>x")
    }

    @Test
    fun `member through a declared return type`() {
        one("class P { int <def>x }\nP make() { new P() }\nmake().<ref>x")
    }

    @Test
    fun `method of a trait`() {
        one("trait Named { String <def>label() { 'n' } }\nclass A implements Named { def run() { <ref>label() } }")
    }

    @Test
    fun `method of the class`() {
        one("class A {\n  def <def>helper() { }\n  def run() { <ref>helper() }\n}")
    }

    @Test
    fun `method of the outer class`() {
        one("class A {\n  def <def>helper() { }\n  class B { def run() { <ref>helper() } }\n}")
    }

    @Test
    fun `method pointer`() {
        one("class P { def <def>move() { } }\nP p = new P()\ndef m = p.&<ref>move")
    }

    @Test
    fun `multiple assignment`() {
        one("def (a, <def>b) = [1, 2]\nprintln a + <ref>b")
    }

    @Test
    fun `name inside a string`() {
        one("def <def>who = 'x'\nprintln \"hi \$<ref>who\"")
    }

    @Test
    fun `name inside a string expression`() {
        one("def <def>who = 'x'\nprintln \"hi \${<ref>who.size()}\"")
    }

    @Test
    fun `named argument label is no reference`() {
        val file = parses("a.groovy", "def name = 1\nfoo(name: 2)")
        assertEquals(
            listOf("foo"),
            PsiTreeUtil.findChildrenOfType(file, GroovyNameRef::class.java).map { it.text },
        )
    }

    @Test
    fun `named arguments count as one map`() {
        one("def f() { }\ndef <def>f(Map args) { }\n<ref>f name: 'x', size: 2")
    }

    @Test
    fun `nested class`() {
        one("class A {\n  static class <def>Builder { }\n  def make() { new <ref>Builder() }\n}")
    }

    @Test
    fun `overload by argument count`() {
        one("def f(a) { }\ndef <def>f(a, b) { }\n<ref>f(1, 2)")
    }

    @Test
    fun `overload with a default value`() {
        one("def <def>f(a, b = 1) { }\ndef f(a, b, c) { }\n<ref>f(1)")
    }

    @Test
    fun `overload with a variable count of arguments`() {
        one("def f(a) { }\ndef <def>f(String a, Object... b) { }\n<ref>f(1, 2, 3)")
    }

    @Test
    fun `parameter`() {
        one("def greet(String <def>who, int n) {\n  return 'hi ' + <ref>who\n}")
    }

    @Test
    fun `parameter default sees an earlier parameter`() {
        one("def f(<def>a, b = <ref>a) { b }")
    }

    @Test
    fun `parameter shadows a field`() {
        one("class A {\n  int n\n  def set(int <def>n) { this.n = <ref>n }\n}")
    }

    @Test
    fun `path inside a string`() {
        one("class P { String <def>name }\nP p = new P()\nprintln \"hi \$p.<ref>name!\"")
    }

    /** What `playground/README.md` promises for `playground/pipeline`. */
    @Test
    fun `playground sample`() {
        val root = File("../playground/pipeline")
        root
            .walkTopDown()
            .filter { it.isFile }
            .forEach { myFixture.addFileToProject(it.relativeTo(root).path, it.readText()) }

        fun target(
            path: String,
            snippet: String,
        ): String? {
            val file = myFixture.configureFromTempProjectFile(path)
            assertNull(firstError(file))
            val found = referenceAt(file, file.text.indexOf(snippet))
                .multiResolve(false)
                .singleOrNull()
                ?.element
                ?: return null
            return "${found.containingFile.name}: ${found.text.lineSequence().first()}"
        }
        assertEquals(
            "deployApp.groovy: def call(Map args) {",
            target("Jenkinsfile", "deployApp env"),
        )
        assertEquals(
            "Release.groovy: class Release implements Serializable {",
            target("Jenkinsfile", "Release(version)"),
        )
        assertEquals(
            "Release.groovy: String tag() {",
            target("Jenkinsfile", "tag()}"),
        )
        assertEquals(
            "Jenkinsfile: version",
            target("Jenkinsfile", "version.split"),
        )
        assertEquals(
            "Jenkinsfile: target",
            target("Jenkinsfile", "target, version"),
        )
        assertEquals(
            "Jenkinsfile: { echo \"deployed to \$it\" }",
            target("Jenkinsfile", "it\" }"),
        )
        assertTrue(target("Jenkinsfile", "ci/notify.groovy").orEmpty().startsWith("notify.groovy"))
        assertTrue(target("build.gradle", "gradle/versions.gradle").orEmpty().startsWith("versions.gradle"))
        assertEquals(
            "build.gradle: sharedLibrary = ['src', 'vars']",
            target("build.gradle", "sharedLibrary }"),
        )
        assertEquals(
            "Release.groovy: boolean isStable() {",
            target("vars/deployApp.groovy", "isStable"),
        )
        assertEquals(
            "Release.groovy: ATTEMPTS = 3",
            target("vars/deployApp.groovy", "ATTEMPTS"),
        )
        assertEquals(
            "Release.groovy: private boolean snapshot() {",
            target(
                "src/playground/ci/Release.groovy",
                "snapshot()",
            ),
        )
    }

    @Test
    fun `property read through its getter`() {
        one("class P { String <def>getName() { 'p' } }\nP p = new P()\np.<ref>name")
    }

    @Test
    fun `qualified nested class`() {
        one("class A { static class <def>Builder { } }\ndef b = new A.<ref>Builder()")
    }

    @Test
    fun `resource used by the next one`() {
        one("try (def <def>r = open(); def s = <ref>r.next()) { s.read() }")
    }

    @Test
    fun `resource variable`() {
        one("try (def <def>r = open()) { <ref>r.read() }")
    }

    @Test
    fun `same package`() {
        check(
            TestFile(
                "src/com/acme/Deployer.groovy",
                "package com.acme\nclass <def>Deployer { }",
            ),
            TestFile(
                "src/com/acme/Main.groovy",
                "package com.acme\nclass Main { <ref>Deployer d }",
            ),
        )
    }

    @Test
    fun `script method`() {
        one("def <def>build(target) { }\n<ref>build('x')")
    }

    @Test
    fun `script method declared later`() {
        one("<ref>build 'x'\nvoid <def>build(String target) { }")
    }

    @Test
    fun `script variable used in a method declared before`() {
        one("def use() { <ref>config }\n@groovy.transform.Field def <def>config = [:]")
    }

    @Test
    fun `second variable of a declaration`() {
        one("int a = 1, <def>b = 2\nprintln <ref>b")
    }

    @Test
    fun `shadowing in a nested block`() {
        one("def x = 1\nif (true) {\n  def <def>x = 2\n  println <ref>x\n}")
    }

    @Test
    fun `star import`() {
        check(
            TestFile(
                "src/com/acme/Deployer.groovy",
                "package com.acme\nclass <def>Deployer { }",
            ),
            TestFile(
                "main.groovy",
                "import com.acme.*\n<ref>Deployer d = null",
            ),
        )
    }

    @Test
    fun `static import`() {
        check(
            TestFile(
                "src/com/acme/Util.groovy",
                "package com.acme\nclass Util { static def <def>slug(s) { s } }",
            ),
            TestFile(
                "main.groovy",
                "import static com.acme.Util.slug\n<ref>slug('A b')",
            ),
        )
    }

    @Test
    fun `static member`() {
        one("class U { static def <def>trim(s) { s } }\nU.<ref>trim(' x ')")
    }

    @Test
    fun `static star import`() {
        check(
            TestFile(
                "src/com/acme/Util.groovy",
                "package com.acme\nclass Util { static final int <def>LIMIT = 3 }",
            ),
            TestFile(
                "main.groovy",
                "import static com.acme.Util.*\nprintln <ref>LIMIT",
            ),
        )
    }

    @Test
    fun `step chooses the call method by argument count`() {
        check(
            TestFile(
                "vars/notify.groovy",
                "def call() { }\ndef <def>call(String message) { }",
            ),
            TestFile("Jenkinsfile", "<ref>notify('done')"),
        )
    }

    @Test
    fun `step with a call method`() {
        check(
            TestFile(
                "vars/deployApp.groovy",
                "def <def>call(Map args) { echo args.env }",
            ),
            TestFile(
                "Jenkinsfile",
                "node { <ref>deployApp env: 'prod' }",
            ),
        )
    }

    @Test
    fun `step without a call method`() {
        resolve.toFile(
            "vars/settings.groovy",
            TestFile("vars/settings.groovy", "class X { }"),
            TestFile("Jenkinsfile", "<ref>settings()"),
        )
    }

    @Test
    fun `super`() {
        one("class Base { def <def>run() { } }\nclass A extends Base { def run() { super.<ref>run() } }")
    }

    @Test
    fun `this in a script`() {
        one("def <def>helper() { }\nthis.<ref>helper()")
    }

    @Test
    fun `trailing closure counts as an argument`() {
        one("def f(a) { }\ndef <def>f(a, Closure body) { }\n<ref>f(1) { }")
    }

    @Test
    fun `typed closure parameter`() {
        one("def add = { int p, int <def>q -> p + <ref>q }")
    }

    @Test
    fun `typed for variable`() {
        one("for (String <def>s : names) println <ref>s")
    }

    @Test
    fun `typed local`() {
        one("String <def>name = 'a'\nprintln(<ref>name)")
    }

    @Test
    fun `unknown name`() {
        unresolved("println <ref>env")
    }

    @Test
    fun `variable named after a contextual keyword`() {
        one("def <def>record = 1\ndef var = 2\nprintln <ref>record + var")
    }

    private fun unresolved(code: String) {
        resolve.none(TestFile("main.groovy", code))
    }
}

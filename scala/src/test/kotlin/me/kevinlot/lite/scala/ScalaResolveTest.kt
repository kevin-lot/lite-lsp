package me.kevinlot.lite.scala

import com.intellij.psi.PsiFile
import java.io.File
import me.kevinlot.lite.core.LongChain
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.parses
import me.kevinlot.lite.core.referenceAt
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Ctrl/Cmd+Click: what each reference resolves to. */
@RunWith(JUnit4::class)
class ScalaResolveTest : ScalaTestCase() {
    @Test
    fun `a type is the class and a value is the object`() {
        one(
            """
        class Config
        object <def>Config { val default = 1 }
        val d = <ref>Config.default
    """,
        )
    }

    @Test
    fun `a value defined by itself resolves to nothing`() {
        unresolved("object A { def f = f.<ref>x }")
        resolve.none(TestFile(
            "B.scala",
            "object B { val a = b.c; val b = a.<ref>d }",
        ))
    }

    @Test
    fun `annotation class`() {
        one(
            """
        class <def>ScenarioName(name: String) extends scala.annotation.StaticAnnotation
        class A { @<ref>ScenarioName("x") val scn = 1 }
    """,
        )
    }

    @Test
    fun `block lambda owns the rest of the block`() {
        one(
            """
        xs.foreach { <def>item =>
          val twice = item * 2
          println(<ref>item + twice)
        }
    """,
        )
    }

    @Test
    fun `build output is ignored`() {
        myFixture.addFileToProject("pom.xml", "<project/>")
        myFixture.addFileToProject(
            "target/generated/a/Base.scala",
            "package a\nclass Base\n",
        )
        val source = myFixture.addFileToProject(
            "src/a/Base.scala",
            "package a\nclass Base\n",
        )
        val file = myFixture.addFileToProject(
            "src/a/Main.scala",
            "package a\nclass Main extends Base\n",
        )
        assertEquals(
            listOf(source),
            referenceAt(file, file.text.indexOf("Base")).multiResolve(false).map { it.element?.containingFile },
        )
    }

    @Test
    fun `call of an object with apply is its apply`() {
        one(
            """
        class User(name: String)
        object User { def <def>apply(name: String): User = new User(name) }
        val u = <ref>User("a")
    """,
        )
    }

    @Test
    fun `case class call is the class`() {
        one(
            """
        case class <def>User(name: String)
        val u = <ref>User("a")
    """,
        )
    }

    @Test
    fun `case pattern variable`() {
        one(
            """
        x match {
          case Some(<def>value) if value > 0 => <ref>value
          case _ => 0
        }
    """,
        )
    }

    @Test
    fun `catch variable`() {
        one("try run() catch { case <def>e: Exception => log(<ref>e) }")
    }

    @Test
    fun `class after new`() {
        one(
            """
        class <def>Config(x: Int)
        object Config
        val c = new <ref>Config(1)
    """,
        )
    }

    @Test
    fun `class beside a package object`() {
        check(
            TestFile(
                "shared/package.scala",
                "package object shared { val limit = 1 }\n",
            ),
            TestFile(
                "shared/Feeder.scala",
                "package shared\nclass <def>Feeder\n",
            ),
            TestFile(
                "Main.scala",
                "package scenarios\nimport shared._\nclass Sim(f: <ref>Feeder)\n",
            ),
        )
    }

    @Test
    fun `class in a type`() {
        one(
            """
        class <def>Config
        def f(c: <ref>Config) = c
    """,
        )
    }

    @Test
    fun `class in a type argument`() {
        one(
            """
        class <def>Config
        val all: List[Map[String, <ref>Config]] = Nil
    """,
        )
    }

    @Test
    fun `class of an enclosing package`() {
        check(
            TestFile(
                "a/Base.scala",
                "package a\nclass <def>Base\n",
            ),
            TestFile(
                "a/b/Main.scala",
                "package a\npackage b\nclass Main extends <ref>Base\n",
            ),
        )
    }

    @Test
    fun `class of another package needs an import`() {
        myFixture.addFileToProject(
            "a/Base.scala",
            "package a\nclass Base\n",
        )
        unresolved("package b\nclass Main extends <ref>Base\n")
    }

    @Test
    fun `class of the same package in another file`() {
        check(
            TestFile(
                "src/main/scala/shop/Reward.scala",
                "package scenarios.shop\nclass <def>Reward(p: Params)\n",
            ),
            TestFile(
                "src/main/scala/shop/RewardScenarios.scala",
                "package scenarios.shop\nclass RewardScenarios(p: Params) { val reward = new <ref>Reward(p) }\n",
            ),
        )
    }

    @Test
    fun `class type parameter`() {
        one("class Box[<def>A](value: A) { def get: <ref>A = value }")
    }

    @Test
    fun `constructor parameter`() {
        one(
            """
        class A(<def>base: String) {
          val url = <ref>base + "/x"
        }
    """,
        )
    }

    @Test
    fun `constructor parameter in the parent arguments`() {
        one("class A(<def>base: String) extends B(<ref>base)")
    }

    @Test
    fun `cyclic inheritance`() {
        unresolved(
            """
        class A extends B
        class B extends A { val x = <ref>missing }
    """,
        )
    }

    @Test
    fun `each name of a long chain`() {
        LongChain(
            myFixture,
            TestFile(
                "A.scala",
                "class A { def b(): A = this; def g: A = this }\nobject O { def f(a: A) = a",
            ),
            " }",
        ).check(".b()", ".g")
    }

    @Test
    fun `enum case in a pattern`() {
        one(
            """
        enum Color:
          case <def>Red, Green
        def f(c: Color) = c match
          case Color.<ref>Red => 1
          case _ => 0
    """,
        )
    }

    @Test
    fun `expression in an interpolated string`() {
        one(
            """
        def greet(<def>who: String) = s"Hello ${'$'}{<ref>who.trim}!"
    """,
        )
    }

    @Test
    fun `extension method`() {
        one(
            """
        object Syntax:
          extension (s: String)
            def <def>shout: String = s.toUpperCase
          def f = <ref>shout("x")
    """,
        )
    }

    @Test
    fun `extension parameter`() {
        one(
            """
        extension (<def>s: String)
          def shout: String = <ref>s.toUpperCase
    """,
        )
    }

    @Test
    fun `extractor is the class`() {
        one(
            """
        case class <def>User(name: String)
        def f(x: Any) = x match { case <ref>User(n) => n }
    """,
        )
    }

    @Test
    fun `extractor pattern definition`() {
        one(
            """
        def f() = {
          val Some(<def>x) = maybe
          <ref>x
        }
    """,
        )
    }

    @Test
    fun `fully qualified class`() {
        check(
            TestFile(
                "a/Base.scala",
                "package a.b\nclass <def>Base\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nclass Main extends a.b.<ref>Base\n",
            ),
        )
    }

    @Test
    fun `fully qualified object in an expression`() {
        check(
            TestFile(
                "a/Tools.scala",
                "package a.b\nobject Tools { def <def>run() = 1 }\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nobject Main { val x = a.b.Tools.<ref>run() }\n",
            ),
        )
    }

    @Test
    fun `generator definition and guard`() {
        one(
            """
        for {
          x <- xs
          <def>y = x * 2
          if <ref>y > 2
        } yield x
    """,
        )
    }

    @Test
    fun `generator variable in a later generator`() {
        one("for { <def>x <- xs; y <- <ref>x.items } yield y")
    }

    @Test
    fun `generator variable in the body`() {
        one("for (<def>x <- xs) yield <ref>x * 2")
    }

    @Test
    fun `generator variable is not visible in its own source`() {
        unresolved("for (x <- <ref>x) yield 1")
    }

    @Test
    fun `given by name`() {
        one(
            """
        trait Ord[T]
        object Ords:
          given <def>intOrd: Ord[Int] with
            def compare(a: Int, b: Int) = 0
          val o = <ref>intOrd
    """,
        )
    }

    @Test
    fun `hidden import`() {
        myFixture.addFileToProject(
            "a/Base.scala",
            "package a.b\nclass Base\nclass Other\n",
        )
        unresolved("package c\nimport a.b.{Base => _, _}\nclass Main extends <ref>Base\n")
    }

    @Test
    fun `import inside a block`() {
        check(
            TestFile(
                "a/Tools.scala",
                "package a\nobject Tools { def <def>run() = 1 }\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nobject Main { def f() = { import a.Tools._; <ref>run() } }\n",
            ),
        )
    }

    @Test
    fun `import of a class`() {
        check(
            TestFile(
                "a/Base.scala",
                "package a.b\nclass <def>Base\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nimport a.b.Base\nclass Main extends <ref>Base\n",
            ),
        )
    }

    @Test
    fun `import of an object member`() {
        check(
            TestFile(
                "shared/UrlHelper.scala",
                "package shared\nobject UrlHelper { def <def>awsInternalUrl(d: String, e: String) = d + e }\n",
            ),
            TestFile(
                "Main.scala",
                (
                    "package scenarios\nimport shared.UrlHelper.awsInternalUrl\nclass Urls(env: String) { val t = "
                    + "<ref>awsInternalUrl(\"t\", env) }\n"
                ),
            ),
        )
    }

    @Test
    fun `import of the enclosing object`() {
        one(
            """
        object A {
          import A._
          val <def>limit = 1
          def f = <ref>limit
        }
    """,
        )
    }

    @Test
    fun `import of the members of a value`() {
        one(
            """
        class Params { val <def>env = "dev" }
        class Sim(params: Params) {
          import params._
          val e = <ref>env
        }
    """,
        )
    }

    @Test
    fun `import selectors`() {
        check(
            TestFile(
                "a/Base.scala",
                "package a.b\nclass Other\nclass <def>Base\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nimport a.b.{Other, Base}\nclass Main extends <ref>Base\n",
            ),
        )
    }

    @Test
    fun `import written after the use is not visible`() {
        myFixture.addFileToProject(
            "a/Tools.scala",
            "package a\nobject Tools { def run() = 1 }\n",
        )
        unresolved("package c\nobject Main { def f() = { val x = <ref>run(); import a.Tools._; x } }\n")
    }

    @Test
    fun `infix operator is a method of the left operand`() {
        one(
            """
        class Money(n: Int) { def <def>plus(o: Money): Money = this }
        def f(a: Money, b: Money) = a <ref>plus b
    """,
        )
    }

    @Test
    fun `inherited member`() {
        one(
            """
        trait Base { def <def>greet(): String = "hi" }
        trait Other
        class A extends Other with Base {
          def run() = <ref>greet()
        }
    """,
        )
    }

    @Test
    fun `inherited member across files`() {
        check(
            TestFile(
                "src/base/Base.scala",
                "package base\nabstract class Base(val name: String) { protected def <def>log(m: String): Unit = () "
                + "}\n",
            ),
            TestFile(
                "src/app/Main.scala",
                "package app\nimport base.Base\nclass Main extends Base(\"m\") { def run() = <ref>log(name) }\n",
            ),
        )
    }

    @Test
    fun `lambda parameter`() {
        one("val f = xs.map(<def>x => <ref>x + 1)")
    }

    @Test
    fun `lambda parameters in parentheses`() {
        one("val f = xs.fold(0)((acc, <def>x) => acc + <ref>x)")
    }

    @Test
    fun `local declared later is not visible`() {
        unresolved(
            """
        def f(): Int = {
          val a = <ref>later
          val later = 1
          a
        }
    """,
        )
    }

    @Test
    fun `local function is visible before its declaration`() {
        one(
            """
        def f(): Int = {
          val a = <ref>helper(1)
          def <def>helper(x: Int) = x
          a
        }
    """,
        )
    }

    @Test
    fun `local in a block lambda`() {
        one(
            """
        xs.foreach { item =>
          val <def>twice = item * 2
          println(<ref>twice)
        }
    """,
        )
    }

    @Test
    fun `local in an indented body`() {
        one(
            """
        def f(x: Int) =
          val <def>two = 2
          if x > two then
            x * <ref>two
          else 0
    """,
        )
    }

    @Test
    fun `local val`() {
        one(
            """
        def f(): Int = {
          val <def>count = 1
          <ref>count + 1
        }
    """,
        )
    }

    @Test
    fun `lookups stay inside the project`() {
        myFixture.addFileToProject("one/build.sbt", "name := \"one\"\n")
        myFixture.addFileToProject(
            "one/src/a/Base.scala",
            "package a\nclass Base\n",
        )
        myFixture.addFileToProject("two/pom.xml", "<project/>")
        val file = myFixture.addFileToProject(
            "two/src/a/Main.scala",
            "package a\nclass Main extends Base\n",
        )
        assertEmpty(referenceAt(file, file.text.indexOf("Base")).multiResolve(false).toList())
    }

    @Test
    fun `member in an indented template`() {
        one(
            """
        class A(x: Int):
          val <def>size = x
          def twice =
            val two = 2
            <ref>size * two
    """,
        )
    }

    @Test
    fun `member of a case class instance`() {
        one(
            """
        case class User(<def>name: String, age: Int)
        object Main {
          val u = User("a", 1)
          val n = u.<ref>name
        }
    """,
        )
    }

    @Test
    fun `member of a nested object`() {
        one(
            """
        object A { object B { def <def>c = 1 } }
        val x = A.B.<ref>c
    """,
        )
    }

    @Test
    fun `member of a package object`() {
        check(
            TestFile(
                "shared/package.scala",
                "package object shared { def <def>env(name: String) = name }\n",
            ),
            TestFile(
                "Main.scala",
                "package scenarios\nimport shared._\nclass Sim { val e = <ref>env(\"x\") }\n",
            ),
        )
    }

    @Test
    fun `member of an enum`() {
        one(
            """
        enum Color:
          case Red, <def>Green
        val c = Color.<ref>Green
    """,
        )
    }

    @Test
    fun `member of an object`() {
        one(
            """
        object Headers { val <def>Json = "application/json" }
        val h = Headers.<ref>Json
    """,
        )
    }

    @Test
    fun `member of an outer class`() {
        one(
            """
        class Outer {
          val <def>limit = 1
          class Inner { def f = <ref>limit }
        }
    """,
        )
    }

    @Test
    fun `member of the enclosing class`() {
        one(
            """
        class A {
          def run() = <ref>helper()
          private def <def>helper() = 1
        }
    """,
        )
    }

    @Test
    fun `member through a companion apply`() {
        one(
            """
        class Urls(env: String) { val <def>internal = env }
        object Urls { def apply(p: Params): Urls = new Urls(p.env) }
        class Mission(p: Params) {
          private val urls = Urls(p)
          val x = urls.<ref>internal
        }
    """,
        )
    }

    @Test
    fun `member through a declared result type`() {
        one(
            """
        class Config { def <def>url = "x" }
        object Main {
          def load(): Config = ???
          val u = load().<ref>url
        }
    """,
        )
    }

    @Test
    fun `member through a declared type`() {
        one(
            """
        class Config { val <def>url = "x" }
        def f(c: Config) = c.<ref>url
    """,
        )
    }

    @Test
    fun `member through a function whose value is written`() {
        one(
            """
        class Urls(env: String) { val <def>internal = env }
        class Spec {
          private def urls(env: String) = new Urls(env)
          val x = urls("dev").<ref>internal
        }
    """,
        )
    }

    @Test
    fun `member through a method chain`() {
        one(
            """
        class Builder { def step(): Builder = this; def <def>build(): String = "" }
        val s = new Builder().step().step().<ref>build()
    """,
        )
    }

    @Test
    fun `member through a type alias`() {
        one(
            """
        class Config { val <def>url = "" }
        object Types { type Conf = Config }
        def f(c: Types.Conf) = c.<ref>url
    """,
        )
    }

    @Test
    fun `member through an ascription`() {
        one(
            """
        class Config { val <def>url = "x" }
        val u = (any: Config).<ref>url
    """,
        )
    }

    @Test
    fun `member through new`() {
        one(
            """
        class Config { val <def>url = "x" }
        object Main {
          val c = new Config
          val u = c.<ref>url
        }
    """,
        )
    }

    @Test
    fun `member without a written type is not guessed`() {
        unresolved(
            """
        class Config { val url = "x" }
        def f(c: Any) = { val d = identity(c); d.<ref>url }
    """,
        )
    }

    @Test
    fun `mixed in trait`() {
        one(
            """
        trait <def>Logging
        class A extends Object with <ref>Logging
    """,
        )
    }

    @Test
    fun `name in an interpolated string`() {
        one(
            """
        def greet(<def>who: String) = s"Hello ${'$'}<ref>who"
    """,
        )
    }

    @Test
    fun `named argument`() {
        one(
            """
        def connect(host: String, <def>port: Int = 80) = host
        val c = connect("h", <ref>port = 8080)
    """,
        )
    }

    @Test
    fun `named argument of a constructor`() {
        one(
            """
        case class User(name: String, <def>age: Int)
        val u = User(name = "a", <ref>age = 3)
    """,
        )
    }

    @Test
    fun `named argument of copy`() {
        one(
            """
        case class User(name: String, <def>age: Int) {
          def older = copy(<ref>age = age + 1)
        }
    """,
        )
    }

    @Test
    fun `named argument of copy through a value`() {
        one(
            """
        case class User(name: String, <def>age: Int)
        def f(u: User) = u.copy(<ref>age = 1)
    """,
        )
    }

    @Test
    fun `named argument of new`() {
        one(
            """
        class User(name: String, <def>age: Int)
        val u = new User(name = "a", <ref>age = 3)
    """,
        )
    }

    @Test
    fun `object as a value`() {
        one(
            """
        object <def>Registry
        val r = register(<ref>Registry)
    """,
        )
    }

    @Test
    fun `overload with a default value`() {
        one("object A { def <def>f(a: Int, b: Int = 1) = a; def f(a: Int, b: Int, c: Int) = a; <ref>f(1) }")
    }

    @Test
    fun `overload with a variable count of arguments`() {
        one("object A { def f(a: Int) = a; def <def>f(a: Int, b: Int*) = a; <ref>f(1, 2, 3) }")
    }

    @Test
    fun `overloads are never all dropped`() {
        val file = parses(
            """
            object A {
              def f(x: Int) = 1
              def f(x: Int, y: Int) = 2
              val r = f(1, 2, 3)
            }
        """,
        )
        assertEquals(
            2,
            referenceAt(file, file.text.lastIndexOf("f(1")).multiResolve(false).size,
        )
    }

    @Test
    fun `overloads are told apart by their arity`() {
        one(
            """
        object A {
          def f(x: Int) = 1
          def <def>f(x: Int, y: Int) = 2
          val r = <ref>f(1, 2)
        }
    """,
        )
    }

    @Test
    fun `parameter`() {
        one("def f(a: Int, <def>b: Int): Int = a + <ref>b")
    }

    @Test
    fun `parameter of a second clause in a default value`() {
        one("def f(<def>a: Int)(b: Int = <ref>a): Int = b")
    }

    @Test
    fun `parameter of an indented lambda`() {
        one(
            """
        def f(xs: List[Int]) =
          xs.map: <def>x =>
            val y = 1
            <ref>x + y
    """,
        )
    }

    @Test
    fun `parent class`() {
        one(
            """
        abstract class <def>Base(x: Int)
        class A extends <ref>Base(1)
    """,
        )
    }

    @Test
    fun `parent found through an import of the enclosing object`() {
        one(
            """
        object Trees {
          import Trees._
          trait <def>Tree
          class Leaf extends <ref>Tree
        }
    """,
        )
    }

    @Test
    fun `partial function argument`() {
        one("pairs.map { case (<def>k, v) => <ref>k + v }")
    }

    @Test
    fun `pattern definition`() {
        one(
            """
        def f() = {
          val (a, <def>b) = pair
          a + <ref>b
        }
    """,
        )
    }

    @Test
    fun `pattern variable in a guard`() {
        one(
            """
        x match {
          case (<def>a, b) if <ref>a > b => a
        }
    """,
        )
    }

    @Test
    fun `pattern variable in an indented case`() {
        one(
            """
        def f(x: Option[Int]) = x match
          case Some(<def>v) =>
            val w = v
            <ref>v + w
          case None => 0
    """,
        )
    }

    @Test
    fun `pattern variable of another case is not visible`() {
        unresolved(
            """
        x match {
          case Some(value) => 1
          case _ => <ref>value
        }
    """,
        )
    }

    @Test
    fun `playground sample`() {
        val root = File("../playground/loadtest")
        root
            .walkTopDown()
            .filter { it.isFile }
            .forEach { myFixture.addFileToProject(it.relativeTo(root).path, it.readText()) }

        fun target(
            path: String,
            snippet: String,
            shift: Int = 0,
        ): String? {
            val file = myFixture.configureFromTempProjectFile(path)
            assertNull(firstError(file))
            val found = referenceAt(file, file.text.indexOf(snippet) + shift)
                .multiResolve(false)
                .singleOrNull()
                ?.element
                ?: return null
            return "${found.containingFile.name}: ${lineAt(found.containingFile, found.textOffset)}"
        }
        val simulation = "src/test/scala/playground/ShapesSimulation.scala"
        val scenarios = "src/test/scala/playground/scenarios/ShapeScenarios.scala"
        assertEquals(
            "ShapeScenarios.scala: object ShapeScenarios {",
            target(simulation, "ShapeScenarios.browse"),
        )
        assertEquals(
            "ShapeScenarios.scala: val browse = scenario(\"Browse shapes\")",
            target(simulation, "browse.inject"),
        )
        assertEquals(
            "Settings.scala: val users: Int = sys.props.getOrElse(\"users\", \"10\").toInt",
            target(simulation, "users)"),
        )
        assertEquals(
            "Settings.scala: def url(path: String): String = s\"\$baseUrl\$path\"",
            target(scenarios, "url(\"/shapes\")"),
        )
        assertEquals(
            "Settings.scala: object Settings {",
            target(scenarios, "Settings.rampUp"),
        )
        assertEquals(
            "ShapeScenarios.scala: private def shape(id: String) =",
            target(scenarios, "shape(\"#{id}\")"),
        )
        assertEquals(
            "ShapeScenarios.scala: private def shape(id: String) =",
            target(scenarios, "\$id", 1),
        )
        assertEquals(
            "Settings.scala: val baseUrl: String = sys.props.getOrElse(\"baseUrl\", \"http://localhost:8080\")",
            target(
                "src/test/scala/playground/config/Settings.scala",
                "baseUrl\$path",
            ),
        )
    }

    @Test
    fun `postfix operator`() {
        one(
            """
        class Money(n: Int) { def <def>cents: Int = n }
        def f(a: Money) = a <ref>cents
    """,
        )
    }

    @Test
    fun `relative import`() {
        check(
            TestFile(
                "a/b/Tools.scala",
                "package a.b\nobject <def>Tools\n",
            ),
            TestFile(
                "a/Main.scala",
                "package a\nimport b.Tools\nobject Main { val t = <ref>Tools }\n",
            ),
        )
    }

    @Test
    fun `renaming import`() {
        check(
            TestFile(
                "a/Base.scala",
                "package a.b\nclass <def>Base\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nimport a.b.{Base => Parent}\nclass Main extends <ref>Parent\n",
            ),
        )
    }

    @Test
    fun `scala 3 renaming import`() {
        check(
            TestFile(
                "a/Base.scala",
                "package a.b\nclass <def>Base\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nimport a.b.Base as Parent\nclass Main extends <ref>Parent\n",
            ),
        )
    }

    @Test
    fun `scala 3 wildcard import`() {
        check(
            TestFile(
                "a/Base.scala",
                "package a.b\nclass <def>Base\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nimport a.b.*\nclass Main extends <ref>Base\n",
            ),
        )
    }

    @Test
    fun `self type name`() {
        one(
            """
        trait A { <def>self =>
          def f = <ref>self
        }
    """,
        )
    }

    @Test
    fun `shadowing takes the nearest`() {
        one(
            """
        val x = 1
        def f(): Int = {
          val x = 2
          locally {
            val <def>x = 3
            <ref>x
          }
        }
    """,
        )
    }

    @Test
    fun `super member`() {
        one(
            """
        class Base { def <def>name = "b" }
        class A extends Base { override def name = super.<ref>name + "a" }
    """,
        )
    }

    @Test
    fun `symbolic operator`() {
        one(
            """
        class Money(n: Int) { def <def>+(o: Money): Money = this }
        def f(a: Money, b: Money) = a <ref>+ b
    """,
        )
    }

    @Test
    fun `the name in an import`() {
        check(
            TestFile(
                "a/Base.scala",
                "package a.b\nclass <def>Base\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nimport a.b.<ref>Base\nclass Main\n",
            ),
        )
    }

    @Test
    fun `the name in an import selector`() {
        check(
            TestFile(
                "a/Base.scala",
                "package a.b\nclass Other\nclass <def>Base\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nimport a.b.{Other, <ref>Base}\nclass Main\n",
            ),
        )
    }

    @Test
    fun `the object in an import path`() {
        check(
            TestFile(
                "shared/Config.scala",
                "package shared\nobject <def>Config { val baseUrl = \"x\" }\n",
            ),
            TestFile(
                "Main.scala",
                "package scenarios\nimport shared.<ref>Config._\nclass Sim\n",
            ),
        )
    }

    @Test
    fun `this`() {
        one(
            """
        class <def>A {
          def f = <ref>this
        }
    """,
        )
    }

    @Test
    fun `this member`() {
        one(
            """
        class A(x: Int) {
          val <def>size = x
          def f = this.<ref>size
        }
    """,
        )
    }

    @Test
    fun `top level function of scala 3`() {
        check(
            TestFile(
                "a/tools.scala",
                "package a\ndef <def>helper(x: Int) = x\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nimport a.helper\nval y = <ref>helper(1)\n",
            ),
        )
    }

    @Test
    fun `type alias`() {
        one(
            """
        class Config { val url = "" }
        object Types { type <def>Conf = Config }
        import Types._
        def f(c: <ref>Conf) = c
    """,
        )
    }

    @Test
    fun `type parameter`() {
        one("def id[<def>T](x: <ref>T): T = x")
    }

    @Test
    fun `typed lambda parameter at the start of a block`() {
        one("xs.foreach { <def>item: Item => println(<ref>item) }")
    }

    @Test
    fun `typed pattern variable`() {
        one(
            """
        x match {
          case <def>e: Exception => throw <ref>e
        }
    """,
        )
    }

    @Test
    fun `using parameter`() {
        one(
            """
        trait Ctx
        def f(x: Int)(using <def>ctx: Ctx) = g(x)(using <ref>ctx)
    """,
        )
    }

    @Test
    fun `wildcard import`() {
        check(
            TestFile(
                "a/Base.scala",
                "package a.b\nclass <def>Base\n",
            ),
            TestFile(
                "Main.scala",
                "package c\nimport a.b._\nclass Main extends <ref>Base\n",
            ),
        )
    }

    @Test
    fun `wildcard import of object members`() {
        check(
            TestFile(
                "shared/Config.scala",
                "package shared\nobject Config { val <def>baseUrl = \"x\" }\n",
            ),
            TestFile(
                "Main.scala",
                "package scenarios\nimport shared.Config._\nclass Sim { val u = <ref>baseUrl }\n",
            ),
        )
    }

    private fun lineAt(
        file: PsiFile,
        offset: Int,
    ): String {
        return file
            .text
            .substring(file.text.lastIndexOf('\n', offset) + 1)
            .substringBefore('\n')
            .trim()
    }

    private fun unresolved(code: String) {
        resolve.none(TestFile("Main.scala", code))
    }
}

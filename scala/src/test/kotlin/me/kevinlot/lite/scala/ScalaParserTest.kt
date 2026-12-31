package me.kevinlot.lite.scala

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class ScalaParserTest : ScalaTestCase() {
    @Test
    fun `broken code does not stop the parser`() {
        val file = myFixture.configureByText(
            "Main.scala",
            "class A {\n  def f(x: Int = {\n  val y = )\n}\nclass B { def ok = 1 }\nobject C { val z = 2 }\n",
        )
        assertNotNull(firstError(file))
        assertTrue(declared(file).containsAll(listOf("A", "f", "ok", "C", "z")))
    }

    @Test
    fun `empty file`() {
        assertEmpty(parses("").children)
        parses("\n  // nothing\n")
    }

    @Test
    fun `for comprehensions`() {
        parses(
            """
            val a = for (x <- xs) yield x
            val b = for {
              x <- xs
              (k, v) <- x.pairs
              y = k + v
              if y > 0
              Some(z) <- lookup(y)
            } yield z
            for (i <- 0 until n; j <- i until n if i != j) {
              swap(i, j)
            }
            val c = for (x: Int <- xs if x > 0; y <- ys) yield (x, y)
        """,
        )
    }

    @Test
    fun `gatling simulation`() {
        parses(
            "Sim.scala",
            """
            package simulations

            import io.gatling.core.Predef._
            import io.gatling.http.Predef._
            import scala.concurrent.duration._

            class BasicSimulation extends Simulation {

              val httpProtocol = http
                .baseUrl("https://example.org")
                .acceptHeader("application/json")
                .userAgentHeader("Gatling")

              val feeder = csv("users.csv").circular

              @ScenarioName("users")
              val scn = scenario("Users")
                .feed(feeder)
                .exec(
                  http("list")
                    .get("/users")
                    .check(status.is(200), jsonPath("$[0].id").saveAs("id"))
                )
                .pause(1.second, 3 seconds)
                .doIf(session => session("id").asOption[String].nonEmpty
                  // a comment inside the condition
                  && session("role").as[String] == "admin"
                ) {
                  exec(session => {
                    val id = session("id").as[String]
                    session.set("url", s"/users/${'$'}id")
                  }).exec(http("one").get("#{url}").check(status is 200))
                }
                .repeat(3, "i") {
                  exec(http("page").get("/page/#{i}"))
                }

              setUp(
                scn.inject(
                  nothingFor(4 seconds),
                  atOnceUsers(10),
                  rampUsers(100) during (30 seconds),
                  constantUsersPerSec(20) during (15 seconds) randomized
                ).protocols(httpProtocol)
              ).maxDuration(5 minutes)
                .assertions(global.responseTime.max.lt(500), forAll.failedRequests.percent.lte(5))
            }
        """,
        )
    }

    @Test
    fun `infix chains`() {
        parses(
            """
            val scn = scenario("Users") exec http("home").get("/") pause (1 second) exec { session => session }
            val check = status is 200
            val all = scn inject (atOnceUsers(10), rampUsers(100) during (10 seconds)) protocols httpConf
            val cond = a && b || !c &&
              d
            val list = 1 :: 2 :: Nil ++ other
            libraryDependencies ++= Seq("org" %% "name" % "1.0" % Test)
            name := "demo"
        """,
        )
    }

    @Test
    fun `interpolated strings`() {
        val file = parses(
            """
            val name = "x"
            val a = s"Hello ${'$'}name and ${'$'}{name.toUpperCase} or ${'$'}{ if (name.isEmpty) "none" else s"<${'$'}name>" }"
            val b = f"${'$'}{1.5}%2.2f ${'$'}${'$'}"
            val c = s""${'"'}{"id": "${'$'}name", "n": ${'$'}{name.length}}""${'"'}
            val d = custom"x${'$'}name"
        """,
        )
        assertEquals(
            7,
            PsiTreeUtil.findChildrenOfType(file, ScalaRef::class.java).count { it.name == "name" },
        )
    }

    @Test
    fun `line breaks`() {
        val file = parses(
            """
            object Main {
              val a = foo
                .bar
                .baz(1)
              val b = x +
                y
              val c =
                compute(1)
              val d = xs
              (1, 2)
              val e = if (cond)
                1
              else
                2
              def f(x: Int)
                : Int = x
              val g = h
              { println("block") }
            }
        """,
        )
        val main = PsiTreeUtil.findChildOfType(file, ScalaClass::class.java)
        assertEquals(
            listOf("a", "b", "c", "d", "e", "f", "g"),
            main?.members?.map { it.name },
        )
    }

    @Test
    fun `nested comments`() {
        parses(
            """
            /* outer /* inner */ still a comment */
            object A {
              /** doc with /* nested */ text */
              val x = 1 // trailing
              val y = /* inline */ 2
            }
        """,
        )
    }

    @Test
    fun `parses expressions`() {
        parses(
            """
            object Main {
              val f = (x: Int) => x + 1
              val g: (Int, Int) => Int = (a, b) => a * b
              val h = xs.map(_ + 1).filter { x => x > 0 }.foldLeft(0)(_ + _)
              val i = if (a) b else if (c) d else e
              val j = xs map (_.size) filter (_ > 1) mkString ","
              val k = 1 to 10 by 2
              val l = new Foo(1) with Bar { def x = 1 }
              val m = try risky() catch { case e: Exception => 0 } finally cleanup()
              val n = obj.method[Int](1)(2) { 3 }
              val o = a -> b :: Nil
              val p: Seq[Int] = xs: _*
              val q = (a, b, c)
              val r = xs.foo _
              val s = -x + !y
              val t = a match { case 1 => "one" case _ => "other" }
              var u = 0
              u += 1
              u = u * 2
              obj.field = 3
              arr(0) = 1
              while (u < 10) u += 1
              do { u -= 1 } while (u > 0)
              for (i <- 1 to 3; j = i * 2 if j > 2) println(j)
              throw new IllegalStateException("x")
              def early(): Int = { if (u > 0) return 1; 2 }
              val v = { implicit x: Int => x }
              val w = duration(5 seconds)
              val y = 5.seconds + (2 minutes)
              val z = classOf[Map[String, List[_ <: AnyRef]]]
            }
        """,
        )
    }

    @Test
    fun `parses packages and imports`() {
        val file = parses(
            """
            package a.b
            package c

            import x.y.Z
            import x.y._
            import x.y.{A, B => C, D => _, _}
            import x.y.*
            import x.y.{A as B, given}
            import x.y.Z as W, q.R
            import scala.concurrent.duration.DurationInt

            package d {
              class Inner
            }
            package object tools { val limit = 1 }
        """,
        )
        val inner = PsiTreeUtil
            .findChildrenOfType(file, ScalaClass::class.java)
            .first { it.name == "Inner" }
        assertEquals(
            "a.b.c.d.Inner",
            inner.qualifiedName?.value,
        )
        assertEquals(
            listOf("a.b.c.d", "a.b.c", "a.b", ""),
            ScalaFiles.visiblePackages(inner).map { it.value },
        )
        assertEquals(
            listOf(
                "a.b.c.d" to "Inner",
                "a.b.c" to "tools",
                "a.b.c.tools" to "limit",
            ),
            ScalaFiles.topLevel(file).map { it.packageName.value to it.declaration.name },
        )
    }

    @Test
    fun `parses templates`() {
        val file = parses(
            """
            @SerialVersionUID(1L)
            sealed abstract class Shape[+A <: AnyRef : Ordering](val name: String, private var sides: Int = 0)(implicit ev: A =:= String)
              extends Base[A](name) with Serializable with Comparable[Shape[A]] { self: Named =>
              import self._
              protected[this] lazy val area: Double = 0.0
              var (w, h) = (1, 2)
              val Some(first) = Option(1)
              val a, b: Int = 0
              type Id = String
              type F[X] <: Seq[X]
              def this(name: String) = this(name, 0)
              def +(other: Shape[A]): Shape[A] = this
              def unary_- : Shape[A] = this
              def area_=(v: Double): Unit = ()
              override final def toString: String = s"${'$'}name"
              def curried[B](x: => B)(f: B => Unit, rest: Int*): Unit
              def proc() { println("old") }
            }
            object Shape extends App
            case object Empty extends Shape[String]("empty")
            final case class Circle(radius: Double) extends Shape[String]("circle")
            trait Named { def label: String }
            class Outer { class Inner; object Nested { val deep = 1 } }
        """,
        )
        assertEquals(
            listOf(
                "Shape",
                "A",
                "name",
                "sides",
                "ev",
                "self",
                "area",
                "w",
                "h",
                "first",
                "a",
                "b",
                "Id",
                "F",
                "X",
                null,
                "name",
                "+",
                "other",
                "unary_-",
                "area_=",
                "v",
                "toString",
                "curried",
                "B",
                "x",
                "f",
                "rest",
                "proc",
                "Shape",
                "Empty",
                "Circle",
                "radius",
                "Named",
                "label",
                "Outer",
                "Inner",
                "Nested",
                "deep",
            ),
            declared(file),
        )
    }

    @Test
    fun `pattern matching`() {
        val file = parses(
            """
            def describe(x: Any): String = x match {
              case 1 | 2 => "small"
              case -1 => "negative"
              case n: Int if n > 100 => "big"
              case s: String => s
              case (a, b) => "pair"
              case head :: tail => "list"
              case Some(Circle(r)) => "circle"
              case p @ Point(_, y) if y > 0 => "point"
              case List(first, _*) => "many"
              case xs @ Seq(_, rest @ _*) => "seq"
              case `expected` => "same"
              case Color.Red | Color.Blue => "color"
              case _: Runnable | _: Comparable[_] => "typed"
              case s"prefix${'$'}rest" => "text"
              case null => "null"
              case _ => "other"
            }
            val pf: PartialFunction[Int, String] = { case 1 => "one"; case other => other.toString }
            val (q, w) = pair
            val first :: second :: _ = list
            try run() catch {
              case e: IllegalArgumentException => throw e
              case e @ (_: A | _: B) => ()
              case scala.util.control.NonFatal(e) => log(e)
            }
            xs.foreach { case (k, v) => println(k) }
        """,
        )
        val variables = PsiTreeUtil
            .findChildrenOfType(file, ScalaVariable::class.java)
            .map { it.name }
        assertEquals(
            listOf(
                "x",
                "n",
                "s",
                "a",
                "b",
                "head",
                "tail",
                "r",
                "p",
                "y",
                "first",
                "xs",
                "rest",
                "pf",
                "other",
                "q",
                "w",
                "first",
                "second",
                "e",
                "e",
                "e",
                "k",
                "v",
            ),
            variables,
        )
    }

    @Test
    fun `scala 2 syntax of the standard library`() {
        val file = parses(
            """
            object Lib {
              def fold[B](z: B)
                         (f: (B, Int) => B)(implicit @deprecated ord: Ordering[B]): B = z
              class Iter[A](start: Option[A], end: Option[A])
                           (implicit ord: Ordering[A]) extends Iterator[A]
              def refined[C0](c: C0): IsMap[C0] { type K = Int; type V = String } =
                new IsMap[C0] { type K = Int; type V = String }
              lazy val loaders = new {
                val global: Lib.this.type = Lib.this
              } with Loaders
              trait View[K, +V] extends MapOps[K, V, ({ type l[X, Y] = View[(X, Y)] })#l, View[(K, V)]]
              type ::[+A] = scala.collection.immutable.::[A]
              val :: = scala.collection.immutable.::
              val -> = Tuple2
              object #:: { def unapply[A](s: Stream[A]): Option[(A, Stream[A])] = None }
              sealed abstract class <:<[-From, +To] extends (From => To)
              def cast[A](x: Any) = x.asInstanceOf[::[A]]
              def nothing: Nothing = ???
              val x = if (ready) ??? else 1
            }
        """,
        )
        val lib = PsiTreeUtil.findChildOfType(file, ScalaClass::class.java)
        assertEquals(
            listOf(
                "fold",
                "Iter",
                "refined",
                "loaders",
                "View",
                "::",
                "::",
                "->",
                "#::",
                "<:<",
                "cast",
                "nothing",
                "x",
            ),
            lib?.members?.map { it.name },
        )
    }

    @Test
    fun `scala 3 braceless file`() {
        val file = parses(
            "Shapes.scala",
            """
            package shapes

            import scala.math.{Pi as pi, *}

            enum Color(val rgb: Int):
              case Red extends Color(0xFF0000)
              case Green extends Color(0x00FF00)
              def isRed: Boolean = this == Red

            enum Tree[+A]:
              case Leaf
              case Node(left: Tree[A], value: A, right: Tree[A])

            trait Shape:
              def area: Double
              def describe: String =
                val a = area
                if a > 100 then "big"
                else if a > 10 then
                  "medium"
                else
                  "small"

            final class Circle(radius: Double) extends Shape:
              def area: Double = pi * radius * radius
            end Circle

            object Shapes:
              given ordering: Ordering[Shape] with
                def compare(a: Shape, b: Shape): Int = a.area.compare(b.area)

              given Conversion[Double, Circle] = Circle(_)

              extension (s: Shape)
                def scaled(k: Double): Double = s.area * k
                def isBig: Boolean = s.area > 100

              inline def largest(shapes: List[Shape])(using ord: Ordering[Shape]): Shape =
                shapes.max

              opaque type Id = Int

              def classify(s: Shape): String = s match
                case c: Circle => "circle"
                case _ =>
                  val name = s.describe
                  name

              def total(shapes: List[Shape]): Double =
                var sum = 0.0
                for s <- shapes do
                  sum += s.area
                while sum > 1000 do sum -= 1000
                val doubled =
                  for
                    s <- shapes
                    if s.isBig
                  yield s.area * 2
                try
                  doubled.sum
                catch
                  case e: ArithmeticException => 0.0
                finally
                  println("done")

              def each(shapes: List[Shape]): Unit =
                shapes.foreach: s =>
                  println(s.describe)
                shapes.map: s =>
                  s.area
            end Shapes

            @main def run(): Unit =
              println(Shapes.total(Nil))
        """,
        )
        val names = PsiTreeUtil
            .findChildrenOfType(file, ScalaClass::class.java)
            .map { it.name }
        assertEquals(
            listOf(
                "Color",
                "Tree",
                "Shape",
                "Circle",
                "Shapes",
            ),
            names,
        )
        val shapes = PsiTreeUtil
            .findChildrenOfType(file, ScalaClass::class.java)
            .first { it.name == "Shapes" }
        assertEquals(
            listOf(
                "ordering",
                null,
                "scaled",
                "isBig",
                "largest",
                "Id",
                "classify",
                "total",
                "each",
            ),
            shapes.members.map { it.name },
        )
        val softKeywords = PsiTreeUtil
            .collectElements(
                file,
            ) { it.node.elementType == ScalaTokens.SOFT_KEYWORD }
            .map { it.text }
            .toSet()
        assertEquals(
            setOf(
                "as",
                "end",
                "enum",
                "extension",
                "given",
                "inline",
                "opaque",
                "then",
                "using",
            ),
            softKeywords,
        )
    }

    @Test
    fun `scala 3 names stay names in scala 2`() {
        val file = parses(
            """
            object A {
              val end = 10
              val given = end - 1
              def then(x: Int) = x
              val open = then(given)
              val using = List(end, open).map(inline => inline + 1)
              given(using)
              extension(open)
            }
        """,
        )
        assertEmpty(PsiTreeUtil.collectElements(
            file,
        ) { it.node.elementType == ScalaTokens.SOFT_KEYWORD })
    }

    @Test
    fun `scala 3 syntax of the compiler`() {
        val file = parses(
            "Dotc.scala",
            """
            object Dotc:
              def conditions(a: Boolean, b: Boolean): Int =
                if (a) && b.self then 1
                else if a ||
                  // a comment inside the condition
                  b
                then
                  val x = 2
                  if x > 1 then log(x)
                  x
                else if (b)
                  val y = 3
                  y
                else 0

              def leading(a: Boolean, b: Boolean) =
                     a && b
                  || a.self
                  || b

              def clauses(xs: List[(Int, Int)]) =
                for (a, b) <- xs do
                  println(a); println(b)
                while (a) && b do step()
                val f = run { ctx ?=> (x: Int) => x + 1 }
                xs.headOption.match
                  case Some(pair) => pair
                  case None => (0, 0)
                xs.collect:
                  case (a, b) if a > b => a
                .map: a =>
                  a + 1
                .size
                call(
                  xs.map:
                    _._1,
                  xs.size)

              def recover(): Int =
                try compute()
                catch case ex: Exception =>
                  log(ex)
                  -1
                finally cleanup()

              enum Extension(val name: String):
                case Tasty extends Extension("tasty")
                private case External(override val name: String) extends Extension(name)

              type Elem[X <: Tuple] = X match
                case h *: t => h
                case EmptyTuple => Nothing

              given listOrd: [T: Ordering] => Ordering[List[T]] = ???
              def captured(f: Int => Int): View[Int]^{this, f} = ???
              def quoted(e: Expr[Int]) = e match
                case '{ ${'$'}x: Int } => 1
                case _ => 0
            end Dotc
        """,
        )
        val dotc = PsiTreeUtil.findChildOfType(file, ScalaClass::class.java)
        assertEquals(
            listOf(
                "conditions",
                "leading",
                "clauses",
                "recover",
                "Extension",
                "Elem",
                "listOrd",
                "captured",
                "quoted",
            ),
            dotc?.members?.map { it.name },
        )
    }
}

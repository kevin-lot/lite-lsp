package me.kevinlot.lite.kotlin

import com.intellij.openapi.vfs.JarFileSystem
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMember
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.impl.compiled.ClsFileImpl
import com.intellij.psi.impl.java.stubs.PsiMethodStub
import com.intellij.psi.impl.java.stubs.PsiParameterStub
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.targetsAt
import me.kevinlot.lite.kotlin.gradle.GradleProjects
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** `<ref>` marks the reference, `<def>` the expected target name (Kotlin or Java file). */
@RunWith(JUnit4::class)
class KtResolveTest : LightJavaCodeInsightFixtureTestCase() {
    private val shapes = (
        "sealed interface Shape\nclass Circle(val r: Int) : Shape { fun <def>area() = r }\n"
        + "class Square(val s: Int) : Shape { fun area() = s }\n"
    )

    private val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture)
        }

    @Test
    fun `a list of functions does not win over a function of the library`() {
        if (!attachStdlib()) return
        java(
            "fun f(xs: List<Int>, first: List<() -> Unit>) = xs.apply { <ref>first() }",
            "first",
        )
    }

    @Test
    fun `a nullable function wins over a function of the library`() {
        if (!attachStdlib()) return
        one("fun f(xs: List<Int>, <def>first: (() -> Unit)?) = xs.apply { <ref>first() }")
    }

    @Test
    fun `alias of itself is not a function`() {
        one("typealias H = H\nfun <def>h() = 1\nclass A(val h: H) { fun f() = <ref>h() }")
    }

    @Test
    fun `apply receiver`() {
        one("class A { var <def>p = 1 } fun f() = A().apply { <ref>p = 2 }")
    }

    @Test
    fun `argument of chunked`() {
        withStdlib("fun f(xs: List<B>) = xs.chunked(2) { it.first().<ref>q }")
    }

    @Test
    fun `argument of chunked on a string`() {
        if (attachStdlib()) unresolved("fun f(s: String) = s.chunked(2) { it.<ref>size }")
    }

    @Test
    fun `array of a java method`() {
        addNode()
        withStdlib(
            "class E : p.Node()\n"
            + "fun f(e: E) = e.children.flatMap { it.children.filterIsInstance<B>() }.first().<ref>q",
        )
    }

    @Test
    fun `call of a function of the file for a value that holds none`() {
        one("fun <def>size() = 1\nclass A(val size: Int) { fun f() = <ref>size() }")
    }

    @Test
    fun `call of a function that the constructor of the receiver takes`() {
        one("class A(val <def>h: () -> Int)\nfun f(a: A) = a.<ref>h()")
    }

    @Test
    fun `call of a function that the constructor takes`() {
        one("class A(val <def>h: () -> Int) { fun f() = <ref>h() }")
    }

    @Test
    fun `call of a function whose type is an alias`() {
        one("typealias H = () -> Int\nclass A(val <def>h: H)\nfun f(a: A) = a.<ref>h()")
    }

    @Test
    fun `call of a library function named as a value around`() {
        if (!attachStdlib()) return
        listOf(
            "fun f(xs: List<Int>) { val count = 1; xs.apply { <ref>count() } }",
            "class A { val count = 1; fun f(xs: List<Int>) = xs.apply { <ref>count() } }",
            "val count = 1\nfun f(xs: List<Int>) = xs.apply { <ref>count() }",
        ).forEachIndexed { i, code ->
            val targets = resolve.targets(TestFile(
                "p$i/main.kt",
                "package p$i\n$code",
            ))
            assertTrue(
                "$code: $targets",
                targets.isNotEmpty() && targets.all { it is PsiMethod },
            )
        }
    }

    @Test
    fun `call of a library function named as an extension on another type`() {
        if (!attachStdlib()) return
        listOf(
            "fun String.first() = 1\n",
            "import kotlin.collections.*\n",
            "import kotlin.collections.first\n",
        ).forEachIndexed { i, header ->
            val targets = resolve.targets(TestFile(
                "p$i/main.kt",
                "package p$i\n${header}fun f(xs: List<Int>) = xs.apply { <ref>first() }",
            ))
            assertEquals(
                header,
                setOf("Iterable", "List"),
                targets
                    .map { ((it as? PsiMethod)?.parameterList?.parameters?.first()?.type as? PsiClassType)?.className }
                    .toSet(),
            )
        }
    }

    @Test
    fun `call of a value that has an invoke`() {
        one("class B { operator fun invoke() = 1 }\nclass A(val <def>b: B) { fun f() = <ref>b() }")
    }

    @Test
    fun `catch parameter`() {
        one("fun f() { try {} catch (<def>e: Exception) { <ref>e } }")
    }

    @Test
    fun `chained call with inferred type`() {
        one("class B { fun <def>done() {} } class A { fun next() = B() } fun f() { A().next().<ref>done() }")
    }

    @Test
    fun `character of a string by index`() {
        java(
            "fun f(s: String) = s.<ref>get(0)",
            "java.lang.String.charAt",
        )
    }

    @Test
    fun `class constructor`() {
        one("class <def>A; fun f() = <ref>A()")
    }

    @Test
    fun `collection element it`() {
        one("class A { val <def>p = 1 } fun f(xs: List<A>) = xs.map { it.<ref>p }")
    }

    @Test
    fun `companion member`() {
        one("class A { companion object { fun <def>create() = A() } } fun f() = A.<ref>create()")
    }

    @Test
    fun `compiled extension on an array with no known element`() {
        if (attachStdlib()) java(
            "fun f() = arrayOf(nope()).<ref>first()",
            "first",
        )
    }

    @Test
    fun `constructor param in init`() {
        one("class A(<def>x: Int) { val y = <ref>x }")
    }

    @Test
    fun `constructor property`() {
        one("class A(val <def>p: Int) fun f(a: A) = a.<ref>p")
    }

    @Test
    fun `data class copy`() {
        one("data class <def>P(val x: Int) fun f(p: P) = p.<ref>copy(x = 1)")
    }

    @Test
    fun `default package source added later`() {
        val main = myFixture.addFileToProject("src/main.kt", "fun f() = shout()")

        fun targets(): List<PsiElement> {
            return targetsAt(main, main.text.indexOf("shout"))
        }
        assertEmpty(targets())
        myFixture.addFileToProject(
            "src/text.kt",
            "package kotlin.text\nfun shout() = 1",
        )
        assertEquals(
            listOf("text.kt"),
            targets().map { it.containingFile.name },
        )
    }

    @Test
    fun `destructured data class component type`() {
        one(
            "class R { val <def>p = 1 } data class Out(val r: R, val msg: String) fun g() = Out(R(), \"\") fun f() "
            + "{ val (r, m) = g(); "
            + "r.<ref>p }",
        )
    }

    @Test
    fun `destructuring`() {
        one("fun f(p: Pair<Int, Int>) { val (<def>a, b) = p; <ref>a }")
    }

    @Test
    fun `element of a java collection made with type arguments`() {
        one("class B { val <def>q = 1 }\nval xs = ArrayList<B>()\nfun f() = xs[0].<ref>q")
    }

    @Test
    fun `element of a subclass of a collection`() {
        withStdlib("class U : ArrayList<B>()\nfun f(u: U) { for (x in u) x.<ref>q }")
    }

    @Test
    fun `element of a subclass of a collection after a compiled extension`() {
        withStdlib("class U : ArrayList<B>()\nfun f(u: U) = u.toList().first().<ref>q")
    }

    @Test
    fun `element of a subclass of a map`() {
        withStdlib("class U : HashMap<Int, B>()\nfun f(u: U) { for (e in u) e.value.<ref>q }")
    }

    @Test
    fun `element of an array`() {
        one("class B { val <def>q = 1 }\nfun f(xs: Array<B>) { for (x in xs) x.<ref>q }")
    }

    @Test
    fun `element of an array at an index`() {
        one("class B { val <def>q = 1 }\nfun f(xs: Array<out B>) = xs[0].<ref>q")
    }

    @Test
    fun `element of an array destructured`() {
        one("class B { val <def>q = 1 }\nfun f(xs: Array<B>) { val (x) = xs; x.<ref>q }")
    }

    @Test
    fun `element of an array of arrays`() {
        one("class B { val <def>q = 1 }\nfun f(xs: Array<Array<B>>) = xs[0][0].<ref>q")
    }

    @Test
    fun `element of an array through a compiled extension`() {
        withStdlib("fun f(xs: Array<B>) = xs.filter { true }.first().<ref>q")
    }

    @Test
    fun `element of Array with a lambda`() {
        one("class B { val <def>q = 1 }\nfun f() { val xs = Array(3) { B() }; xs[0].<ref>q }")
    }

    @Test
    fun `element of arrayOf`() {
        one("class B { val <def>q = 1 }\nfun f() { val xs = arrayOf(B()); xs[0].<ref>q }")
    }

    @Test
    fun `element of arrayOf with a spread array`() {
        one("class B { val <def>q = 1 }\nfun f(xs: Array<B>) { val ys = arrayOf(*xs); ys[0].<ref>q }")
    }

    @Test
    fun `element of arrayOf with a type argument`() {
        one("class B { val <def>q = 1 }\nfun f() { val xs = arrayOf<B>(); xs[0].<ref>q }")
    }

    @Test
    fun `element of arrayOfNulls`() {
        one("class B { val <def>q = 1 }\nfun f() { val xs = arrayOfNulls<B>(3); xs[0].<ref>q }")
    }

    @Test
    fun `element of emptyArray`() {
        one("class B { val <def>q = 1 }\nfun f() { val xs = emptyArray<B>(); xs[0].<ref>q }")
    }

    @Test
    fun `element of filterIsInstance`() {
        withStdlib("fun f(xs: Array<Any>) = xs.filterIsInstance<B>().first().<ref>q")
    }

    @Test
    fun `element of get on an array`() {
        one("class B { val <def>q = 1 }\nfun f(xs: Array<B>?) = xs?.get(0)?.<ref>q")
    }

    @Test
    fun `element of the array of a java method`() {
        addNode()
        java(
            "class E : p.Node() { fun f() = children.filter { it.<ref>children.isEmpty() } }",
            "p.Node.getChildren",
        )
    }

    @Test
    fun `element of the array of orEmpty`() {
        withStdlib("fun f(xs: Array<B>?) = xs.orEmpty().toList().first().<ref>q")
    }

    @Test
    fun `element of vararg`() {
        one("class B { val <def>q = 1 }\nfun f(vararg xs: B) { for (x in xs) x.<ref>q }")
    }

    @Test
    fun `element of zip`() {
        withStdlib("fun f(xs: List<Int>, b: List<B>) = xs.zip(b).first().second.<ref>q")
    }

    @Test
    fun `element removed at an index`() {
        java(
            "fun f(m: MutableList<String>) = m.<ref>removeAt(0)",
            "java.util.List.remove",
        )
    }

    @Test
    fun `entries of a map`() {
        java(
            "fun f(m: Map<String, Int>) = m.<ref>entries",
            "java.util.Map.entrySet",
        )
    }

    @Test
    fun `enum entry`() {
        one("enum class C { <def>RED, GREEN } fun f() = C.<ref>RED")
    }

    @Test
    fun `error of fold on a result`() {
        if (attachStdlib()) unresolved("class B { val q = 1 }\nfun f(r: Result<B>) = r.fold({ 1 }, { it.<ref>q })")
    }

    @Test
    fun `explicit import`() {
        check(
            TestFile(
                "src/lib/Lib.kt",
                "package lib\nclass <def>Thing",
            ),
            TestFile(
                "src/app/Main.kt",
                "package app\nimport lib.Thing\nfun f(t: <ref>Thing) {}",
            ),
        )
    }

    /** `import kotlin.collections.List` names the type, not the `List(size) {}` factory function. */
    @Test
    fun `explicit import of builtin type keeps extension receiver`() {
        one(
            "import kotlin.collections.List\nclass C { val <def>s = 1 }\nfun List<C>.top() = this\nfun f(xs: "
            + "List<C>) { "
            + "xs.top()[0].<ref>s }",
        )
    }

    @Test
    fun `explicit java object keeps its monitor methods`() {
        java(
            "fun f(x: Any) = (x as java.lang.Object).<ref>notify()",
            "java.lang.Object.notify",
        )
    }

    @Test
    fun `extension declared in a block`() {
        one("fun f(s: String) { fun String.<def>x() = 1; s.<ref>x() }")
    }

    @Test
    fun `extension declared in a supertype`() {
        one("open class B { fun String.<def>x() = 1 }\nclass A : B() { fun x() = 2\nfun f(s: String) = s.<ref>x() }")
    }

    @Test
    fun `extension declared in the class`() {
        one("class A { fun String.<def>x() = 1\nfun f(s: String) = s.<ref>x() }")
    }

    @Test
    fun `extension declared in the companion object`() {
        one("class A { companion object { fun String.<def>x() = 1 }\nfun f(s: String) = s.<ref>x() }")
    }

    @Test
    fun `extension declared in the implicit receiver`() {
        one("class A { fun String.<def>x() = 1 }\nfun f(a: A, s: String) = with(a) { s.<ref>x() }")
    }

    @Test
    fun `extension function`() {
        one("class A fun A.<def>ext() {} fun f(a: A) = a.<ref>ext()")
    }

    @Test
    fun `extension imported from an object`() {
        check(
            TestFile(
                "a/a.kt",
                "package a\nobject O { fun String.<def>go() = 1 }",
            ),
            TestFile(
                "b/main.kt",
                "package b\nimport a.O.go\nfun f(s: String) = s.<ref>go()",
            ),
        )
    }

    @Test
    fun `extension of a class that the code is not in`() {
        val targets = resolve.targets(TestFile(
            "main.kt",
            "class A { fun String.x() = 1 }\nfun f(s: String) = s.<ref>x()",
        ))
        assertEmpty(targets)
    }

    @Test
    fun `extension of a library imported by its name`() {
        if (!attachStdlib()) return
        java(
            "import kotlin.io.path.exists\nfun f(p: java.nio.file.Path) = p.<ref>exists()",
            "exists",
        )
    }

    @Test
    fun `extension of a library imported with another name`() {
        if (!attachStdlib()) return
        java(
            "import kotlin.io.path.exists as there\nfun f(p: java.nio.file.Path) = p.<ref>there()",
            "exists",
        )
    }

    @Test
    fun `extension of a library that the file imports wins over another one of the project`() {
        if (!attachStdlib()) return
        myFixture.addFileToProject(
            "other/o.kt",
            "package other\nfun java.nio.file.Path.exists() = 1",
        )
        java(
            "import kotlin.io.path.exists\nfun f(p: java.nio.file.Path) = p.<ref>exists()",
            "exists",
        )
    }

    @Test
    fun `extension of a primitive array`() {
        if (!attachStdlib()) return
        val targets = resolve.targets(TestFile(
            "main.kt",
            "fun f(vararg xs: Int) = xs.<ref>first()",
        ))
        assertEquals(
            listOf("first(int[])"),
            targets.map {
                val method = it as PsiMethod
                "${method.name}(${method.parameterList.parameters.joinToString { p -> p.type.canonicalText }})"
            },
        )
    }

    @Test
    fun `extension of another file imported with another name`() {
        check(
            TestFile(
                "src/a.kt",
                "package a\nclass B\nfun B.<def>go() {}",
            ),
            TestFile(
                "src/main.kt",
                "import a.B\nimport a.go as run\nfun f(b: B) = b.<ref>run()",
            ),
        )
    }

    @Test
    fun `extension of the package wins over another one of the project`() {
        myFixture.addFileToProject(
            "other/o.kt",
            "package other\nfun String.go() = 1",
        )
        check(
            TestFile(
                "a/a.kt",
                "package a\nfun String.<def>go() = 1",
            ),
            TestFile(
                "a/main.kt",
                "package a\nfun f(s: String) = s.<ref>go()",
            ),
        )
    }

    @Test
    fun `extension on a value of a type parameter`() {
        one("open class B\nfun B.<def>go() {}\nfun <T : B> f(x: T) = x.<ref>go()")
    }

    @Test
    fun `extension on a value with no known type`() {
        if (attachStdlib()) unresolved("fun f(xs: java.util.ArrayList<*>) = xs.get(0).<ref>apply { }")
    }

    @Test
    fun `extension on an array`() {
        one("class B\nfun Array<B>.<def>go() {}\nfun Array<String>.go() {}\nfun f(xs: Array<B>) = xs.<ref>go()")
    }

    @Test
    fun `extension on an array of any elements`() {
        one("class B\nfun Array<*>.<def>go() {}\nfun f(xs: Array<B>) = xs.<ref>go()")
    }

    @Test
    fun `extension on any enum for an enum class`() {
        one("enum class A { B }\nfun Enum<*>.<def>go() {}\nfun f(a: A) = a.<ref>go()")
    }

    @Test
    fun `extension on any type for an array`() {
        one("class B\nfun Any.<def>go() {}\nfun f(xs: Array<B>) = xs.<ref>go()")
    }

    @Test
    fun `extension on any type for an object`() {
        one("object A\nfun Any.<def>go() {}\nfun f() = A.<ref>go()")
    }

    @Test
    fun `extension on supertype`() {
        one("open class B class A : B() fun B.<def>ext() {} fun f(a: A) = a.<ref>ext()")
    }

    @Test
    fun `extension property declared in the class`() {
        one("class A { val String.<def>x get() = 1\nfun f(s: String) = s.<ref>x }")
    }

    @Test
    fun `extension property of a library`() {
        if (!attachStdlib()) return
        java(
            "fun f(xs: List<Int>) = xs.<ref>indices",
            "getIndices",
        )
    }

    @Test
    fun `extension property of a library gives its type`() {
        if (!attachStdlib()) return
        java(
            "import kotlin.io.path.name\nfun f(p: java.nio.file.Path) = p.name.<ref>length",
            "length",
        )
    }

    @Test
    fun `extension property of a library imported by its name`() {
        if (!attachStdlib()) return
        java(
            "import kotlin.io.path.name\nfun f(p: java.nio.file.Path) = p.<ref>name",
            "getName",
        )
    }

    @Test
    fun `file in an output dir still sees its siblings`() {
        myFixture.addFileToProject("app/build.gradle.kts", "")
        myFixture.addFileToProject("app/bin/main/A.kt", "class Helper")
        val code = "fun f(h: Helper) {}"
        myFixture.addFileToProject("app/bin/main/B.kt", code)
        assertEquals(
            listOf("app/bin/main/A.kt"),
            filesAt(
                "app/bin/main/B.kt",
                code.indexOf("Helper"),
            ),
        )
    }

    @Test
    fun `first parameter of fold`() {
        withStdlib("class X\nfun f(xs: List<X>, b: B) = xs.fold(b) { acc, x -> acc.<ref>q }")
    }

    @Test
    fun `first parameter of fold with named arguments`() {
        withStdlib("class X\nfun f(xs: List<X>, b: B) = xs.fold(operation = { acc, x -> acc.<ref>q; acc }, initial = b)")
    }

    @Test
    fun `flatMap after a filter on the array of a java method`() {
        addNode()
        if (!attachStdlib()) return
        java(
            "class E : p.Node() { fun f() = children.filter { true }.<ref>flatMap { listOf(1) } }",
            ".flatMap",
        )
    }

    /** No build script at all: the project is the top-level folder of the workspace holding the file. */
    @Test
    fun `folder without build script is its own project`() {
        myFixture.addFileToProject(
            "loose/src/Cards.kt",
            "enum class CardStrength { ACE }",
        )
        myFixture.addFileToProject(
            "other/src/Cards.kt",
            "enum class CardStrength { ACE }",
        )
        val code = "fun f(s: CardStrength) {}"
        myFixture.addFileToProject("loose/test/Fixture.kt", code)
        assertEquals(
            listOf("loose/src/Cards.kt"),
            filesAt(
                "loose/test/Fixture.kt",
                code.indexOf("CardStrength"),
            ),
        )
    }

    @Test
    fun `for over list element`() {
        one("class A { val <def>p = 1 } fun f(xs: List<A>) { for (x in xs) x.<ref>p }")
    }

    @Test
    fun `for variable`() {
        one("fun f() { for (<def>i in 0..3) <ref>i }")
    }

    @Test
    fun `fully qualified call`() {
        check(
            TestFile(
                "src/lib/Lib.kt",
                "package lib\nobject Tools { fun <def>run() {} }",
            ),
            TestFile(
                "src/app/Main.kt",
                "package app\nfun f() = lib.Tools.<ref>run()",
            ),
        )
    }

    @Test
    fun `function in a value named as an extension of the library`() {
        if (!attachStdlib()) return
        only("fun f(x: Int, <def>run: () -> Unit) { x.apply { <ref>run() } }")
    }

    @Test
    fun `function in a variable named as an extension of the library`() {
        if (!attachStdlib()) return
        only("fun f(x: Int) { val <def>run = { 1 }; x.apply { <ref>run() } }")
    }

    @Test
    fun `function of the file named as a method of the java object`() {
        onlyInEach(
            "fun <def>notify(a: Int) {}",
            "class A { fun f() = <ref>notify(1) }",
            "object A { fun f() = <ref>notify(1) }",
            "class A : java.util.ArrayList<Int>() { fun f() = <ref>notify(1) }",
            "enum class A { B; fun f() = <ref>notify(1) }",
        )
    }

    @Test
    fun `function of the file named as an extension of the library`() {
        if (attachStdlib()) onlyInEach(
            "fun <def>run(a: Int) {}",
            "class A { fun f() = <ref>run(1) }",
            "object A { fun f() = <ref>run(1) }",
        )
    }

    @Test
    fun `function of the file named as one of the library in a class`() {
        if (attachStdlib()) only("fun <def>listOf(a: Int) {}\nclass A { fun f() = <ref>listOf(1) }")
    }

    @Test
    fun `function of the file named as one of the library in an object`() {
        if (attachStdlib()) only("fun <def>listOf(a: Int) {}\nobject A { fun f() = <ref>listOf(1) }")
    }

    @Test
    fun `generic member substitution`() {
        one("class Box<T>(val value: T) class In { val <def>z = 1 } fun f(b: Box<In>) = b.value.<ref>z")
    }

    @Test
    fun `generic type parameter`() {
        one("fun <<def>T> f(x: <ref>T) = x")
    }

    override fun getProjectDescriptor(): LightProjectDescriptor {
        return JAVA_21
    }

    @Test
    fun `implicit this member`() {
        one("class A { fun <def>m() {} fun n() { <ref>m() } }")
    }

    @Test
    fun `import added later`() {
        myFixture.addFileToProject(
            "src/lib/Lib.kt",
            "package lib\nclass Thing",
        )
        val main = myFixture.configureByText(
            "Main.kt",
            "package app\n\nfun f(t: Thing) {}",
        )

        fun targets(): List<PsiElement> {
            return targetsAt(main, main.text.lastIndexOf("Thing"))
        }
        assertEmpty(targets())
        myFixture
            .editor
            .caretModel
            .moveToOffset(main.text.indexOf("fun"))
        myFixture.type("import lib.Thing\n")
        com.intellij.psi.PsiDocumentManager
            .getInstance(project)
            .commitAllDocuments()
        assertEquals(
            listOf("Lib.kt"),
            targets().map { it.containingFile.name },
        )
    }

    @Test
    fun `import alias`() {
        check(
            TestFile(
                "src/lib/Lib.kt",
                "package lib\nclass <def>Thing",
            ),
            TestFile(
                "src/app/Main.kt",
                "package app\nimport lib.Thing as T\nfun f(t: <ref>T) {}",
            ),
        )
    }

    @Test
    fun `import middle segment`() {
        check(
            TestFile(
                "src/j/Outer.java",
                "package j; public class <def>Outer { public static class Inner {} }",
            ),
            TestFile(
                "src/app/Main.kt",
                "package app\nimport j . <ref>Outer.Inner",
            ),
        )
    }

    @Test
    fun `import of an extension property of a library`() {
        if (!attachStdlib()) return
        java(
            "import kotlin.io.path.<ref>name",
            "getName",
        )
    }

    @Test
    fun `import segment`() {
        check(
            TestFile(
                "src/lib/Lib.kt",
                "package lib\nclass <def>Thing",
            ),
            TestFile(
                "src/app/Main.kt",
                "package app\nimport lib.<ref>Thing",
            ),
        )
    }

    @Test
    fun `index of forEachIndexed`() {
        unresolved("class B { val q = 1 }\nfun f(xs: List<B>) { xs.forEachIndexed { i, x -> i.<ref>q } }")
    }

    @Test
    fun `inherited member`() {
        one("open class B { fun <def>m() {} } class A : B() fun f(a: A) = a.<ref>m()")
    }

    @Test
    fun `integer literal fits a Long parameter`() {
        only("fun <def>g(a: Long) {}\nfun g(a: String) {}\nfun f() = <ref>g(1)")
    }

    @Test
    fun `interface default member`() {
        one("interface I { fun <def>m() {} } class A : I fun f(a: A) = a.<ref>m()")
    }

    @Test
    fun `it`() {
        one("fun f() { listOf(1).forEach <def>{ println(<ref>it) } }")
    }

    @Test
    fun `java class from kotlin`() {
        check(
            TestFile(
                "src/j/Person.java",
                "package j; public class <def>Person { public String getName() { return \"\"; } }",
            ),
            TestFile(
                "src/app/Main.kt",
                "package app\nimport j.Person\nfun f(p: <ref>Person) {}",
            ),
        )
    }

    @Test
    fun `java getter as property`() {
        check(
            TestFile(
                "src/j/Person.java",
                "package j; public class Person { public String <def>getName() { return \"\"; } }",
            ),
            TestFile(
                "src/app/Main.kt",
                "package app\nimport j.Person\nfun f(p: Person) = p.<ref>name",
            ),
        )
    }

    @Test
    fun `java getter that starts with capitals`() {
        val page = "package j; public class Page { public String <def>getURLPath() { return null; } }"
        resolve.check(
            TestFile("j/Page.java", page),
            TestFile(
                "a.kt",
                "import j.Page\nfun f(p: Page) = p.<ref>urlPath",
            ),
        )
    }

    @Test
    fun `java getter with capitals`() {
        val page = "package j; public class Page { public String <def>getURL() { return null; } }"
        resolve.check(
            TestFile("j/Page.java", page),
            TestFile(
                "a.kt",
                "import j.Page\nfun f(p: Page) = p.<ref>url",
            ),
        )
    }

    /** Kotlin does not see the private field `name`. */
    @Test
    fun `java getter with its private field`() {
        val person = "package j; public class P { private String name; public String <def>getName() { return name; } }"
        resolve.check(
            TestFile("j/P.java", person),
            TestFile("a.kt", "fun g(p: j.P) = p.<ref>name"),
        )
        assertEquals(
            1,
            targetsAt(
                myFixture.file,
                myFixture.file.text.lastIndexOf("name"),
            ).size,
        )
    }

    @Test
    fun `java lang default import`() {
        java(
            "fun f() = <ref>System.currentTimeMillis()",
            "java.lang.System.System",
        )
    }

    /** The base method is not a target: the call goes to the override. */
    @Test
    fun `java method that overrides another`() {
        myFixture.addClass("package j; public class A { public void f() {} }")
        val b = "package j; public class B extends A { @Override public void <def>f() {} }"
        resolve.check(
            TestFile("j/B.java", b),
            TestFile("a.kt", "fun g(b: j.B) = b.<ref>f()"),
        )
        assertEquals(
            1,
            targetsAt(
                myFixture.file,
                myFixture.file.text.indexOf("f()"),
            ).size,
        )
    }

    @Test
    fun `java static member`() {
        check(
            TestFile(
                "src/j/Util.java",
                "package j; public class Util { public static int <def>twice(int x) { return 2 * x; } }",
            ),
            TestFile(
                "src/app/Main.kt",
                "package app\nimport j.Util\nfun f() = Util.<ref>twice(2)",
            ),
        )
    }

    @Test
    fun `keys of a class that is not a map`() {
        unresolved("import java.util.zip.ZipFile\nfun f(z: ZipFile) = z.<ref>keys")
    }

    @Test
    fun `keys of a concurrent map`() {
        java(
            "import java.util.concurrent.ConcurrentHashMap\nfun f(m: ConcurrentHashMap<String, Int>) = m.<ref>keys()",
            "ConcurrentHashMap.keys",
        )
    }

    @Test
    fun `keys of a map`() {
        java(
            "fun f(m: Map<String, Int>) = m.<ref>keys",
            "java.util.Map.keySet",
        )
    }

    @Test
    fun `keys of a subclass of map`() {
        java(
            "fun f(m: HashMap<String, Int>) = m.<ref>keys",
            "java.util.HashMap.keySet",
        )
    }

    @Test
    fun `kotlin String maps to java`() {
        java(
            "fun f(s: String) = s.<ref>length",
            "java.lang.String.length",
        )
    }

    @Test
    fun `lambda parameter`() {
        one("fun f() { listOf(1).map { <def>v -> <ref>v } }")
    }

    @Test
    fun `lazy delegate type`() {
        one("class A { val <def>p = 1 } class U { val a by lazy { A() } fun f() = a.<ref>p }")
    }

    @Test
    fun `let it type`() {
        one("class A { val <def>p = 1 } fun f(a: A) = a.let { it.<ref>p }")
    }

    @Test
    fun `local val`() {
        one("fun f() { val <def>x = 1; println(<ref>x) }")
    }

    /** Same default-package class in a sibling Gradle project and in a `bin/` copy: only our own counts. */
    @Test
    fun `lookups stay inside the gradle project`() {
        myFixture.addFileToProject(
            "poker/settings.gradle.kts",
            "rootProject.name = \"poker\"",
        )
        myFixture.addFileToProject(
            "poker/src/main/kotlin/Cards.kt",
            "enum class CardStrength { ACE }",
        )
        myFixture.addFileToProject(
            "poker/bin/main/Cards.kt",
            "enum class CardStrength { ACE }",
        )
        myFixture.addFileToProject("kata/poker/build.gradle.kts", "")
        myFixture.addFileToProject(
            "kata/poker/src/main/kotlin/Cards.kt",
            "enum class CardStrength { ACE }",
        )
        val code = "fun f(s: CardStrength) {}"
        myFixture.addFileToProject("poker/src/test/kotlin/Fixture.kt", code)
        assertEquals(
            listOf("poker/src/main/kotlin/Cards.kt"),
            filesAt(
                "poker/src/test/kotlin/Fixture.kt",
                code.indexOf("CardStrength"),
            ),
        )
    }

    @Test
    fun `member function`() {
        one("class A { fun <def>m() {} } fun f(a: A) { a.<ref>m() }")
    }

    @Test
    fun `member of a type argument through two supertypes`() {
        one(
            "class User { val <def>mail = 1 } interface Box<T> { fun item(): T } interface Mid<A, B> : Box<B> "
            + "interface UserBox : Mid<Int, User> fun f(b: UserBox) = b.item().<ref>mail",
        )
    }

    @Test
    fun `member of any on an object`() {
        java(
            "object A\nfun f() = A.<ref>hashCode()",
            "java.lang.Object.hashCode",
        )
    }

    @Test
    fun `member of the type argument of a supertype`() {
        one(
            "class User { val <def>mail = 1 } open class Box<T>(val item: T) class UserBox : Box<User>(User()) fun "
            + "f() = "
            + "UserBox().item.<ref>mail",
        )
    }

    @Test
    fun `member property`() {
        one("class A { val <def>p = 1 } fun f(a: A) = a.<ref>p")
    }

    @Test
    fun `multi module build sees sibling modules`() {
        myFixture.addFileToProject(
            "shop/settings.gradle.kts",
            "include(\"core\", \"web\")",
        )
        myFixture.addFileToProject("shop/core/build.gradle.kts", "")
        myFixture.addFileToProject(
            "shop/core/src/main/kotlin/shop/Order.kt",
            "package shop\nclass Order",
        )
        myFixture.addFileToProject("shop/web/build.gradle.kts", "")
        val code = "package shop\nfun f(o: Order) {}"
        myFixture.addFileToProject(
            "shop/web/src/main/kotlin/shop/Page.kt",
            code,
        )
        assertEquals(
            listOf("shop/core/src/main/kotlin/shop/Order.kt"),
            filesAt(
                "shop/web/src/main/kotlin/shop/Page.kt",
                code.indexOf("Order"),
            ),
        )
    }

    @Test
    fun `named argument`() {
        one("fun g(<def>count: Int) {} fun f() = g(<ref>count = 1)")
    }

    @Test
    fun `named argument of a super constructor`() {
        one("open class Base(val <def>size: Int)\nclass Small : Base(<ref>size = 1)")
    }

    @Test
    fun `named argument of an annotation`() {
        one("annotation class Tag(val <def>label: String)\n@Tag(<ref>label = \"x\") fun f() {}")
    }

    @Test
    fun `named argument of an unknown annotation resolves to nothing`() {
        myFixture.configureByText(
            "main.kt",
            "@Unknown(lab<caret>el = \"x\") fun f() {}",
        )
        val ref = myFixture.file.findReferenceAt(myFixture.caretOffset) as PsiPolyVariantReference
        assertEmpty(ref.multiResolve(false))
    }

    @Test
    fun `nested class`() {
        one("class A { class <def>B } fun f(b: A.<ref>B) {}")
    }

    @Test
    fun `no smart cast of a member var`() {
        myFixture.configureByText(
            "main.kt",
            shapes + "class H(var x: Shape) { fun f() { if (x is Circle) x.ar<caret>ea() } }",
        )
        val reference = myFixture.file.findReferenceAt(myFixture.caretOffset) as PsiPolyVariantReference
        assertEmpty(reference.multiResolve(false))
    }

    @Test
    fun `no smart cast outside the checked branch`() {
        myFixture.configureByText(
            "main.kt",
            shapes + "fun f(x: Shape) { if (x is Circle) {}\n x.ar<caret>ea() }",
        )
        val reference = myFixture.file.findReferenceAt(myFixture.caretOffset) as PsiPolyVariantReference
        assertEmpty(reference.multiResolve(false))
    }

    @Test
    fun `number converted to another type`() {
        java(
            "fun f(n: Long) = n.<ref>toInt()",
            "java.lang.Long.intValue",
        )
    }

    @Test
    fun `number converted two times`() {
        java(
            "fun f(d: Double) = d.toInt().<ref>toLong()",
            "java.lang.Integer.longValue",
        )
    }

    @Test
    fun `number that a java method gives`() {
        java(
            "fun f(s: String) = s.length.<ref>toLong()",
            "java.lang.Integer.longValue",
        )
    }

    @Test
    fun `object member`() {
        one("object O { val <def>x = 1 } fun f() = O.<ref>x")
    }

    @Test
    fun `overload accepts a subtype`() {
        only("open class A\nclass B : A()\nclass C\nfun <def>g(a: A) {}\nfun g(c: C) {}\nfun f(b: B) = <ref>g(b)")
    }

    @Test
    fun `overload accepts an enum class as an enum`() {
        only("enum class A { B }\nfun <def>g(x: Enum<*>) {}\nfun g(x: String) {}\nfun f(a: A) = <ref>g(a)")
    }

    @Test
    fun `overload by argument type`() {
        only("fun g(a: String) {}\nfun <def>g(a: Int) {}\nfun f() = <ref>g(1)")
    }

    @Test
    fun `overload by arity`() {
        one("fun g(a: Int) {} fun <def>g(a: Int, b: Int) {} fun f() = <ref>g(1, 2)")
    }

    @Test
    fun `overload by array element type`() {
        only("class A\nclass B\nfun g(x: Array<A>) {}\nfun <def>g(x: Array<B>) {}\nfun f(xs: Array<B>) = <ref>g(xs)")
    }

    @Test
    fun `overload by class argument`() {
        only("class A\nclass B\nfun g(a: A) {}\nfun <def>g(b: B) {}\nfun f() = <ref>g(B())")
    }

    @Test
    fun `overload by named argument`() {
        only("fun g(a: Int, b: String = \"\") {}\nfun <def>g(a: Int, c: Int = 0) {}\nfun f() = <ref>g(1, c = 2)")
    }

    @Test
    fun `overload by smart cast argument`() {
        only("class A\nclass B\nfun g(a: A) {}\nfun <def>g(b: B) {}\nfun f(x: Any) { if (x is B) <ref>g(x) }")
    }

    @Test
    fun `overload by string argument`() {
        only("fun <def>g(a: String) {}\nfun g(a: Int) {}\nfun f() = <ref>g(\"x\")")
    }

    @Test
    fun `overload by vararg element type`() {
        only("fun g(vararg a: String) {}\nfun <def>g(vararg a: Int) {}\nfun f() = <ref>g(1, 2, 3)")
    }

    @Test
    fun `overload for a vararg given by name`() {
        only(
            "class B\nfun g(vararg a: B, x: String) {}\nfun <def>g(vararg a: B, x: Int) {}\n"
            + "fun f(xs: Array<B>) = <ref>g(a = xs, x = 1)",
        )
    }

    @Test
    fun `overload for an array`() {
        only("class B\nfun g(x: B) {}\nfun <def>g(x: Array<B>) {}\nfun f(xs: Array<B>) = <ref>g(xs)")
    }

    @Test
    fun `overload for an array with no known element`() {
        val targets = resolve.targets(TestFile(
            "main.kt",
            "class B\nfun g(x: Array<Int>) {}\nfun g(x: Array<B?>) {}\nfun f() = <ref>g(arrayOfNulls(3))",
        ))
        assertSize(2, targets)
    }

    @Test
    fun `overload of a java method by argument type`() {
        java(
            "fun f(b: StringBuilder) = b.<ref>indexOf(\"x\")",
            "java.lang.StringBuilder.indexOf",
        )
    }

    @Test
    fun `overload of a method by argument type`() {
        only("class P {\n  fun put(k: String) {}\n  fun <def>put(k: Long) {}\n}\nfun f(p: P) = p.<ref>put(2L)")
    }

    @Test
    fun `overload prefers the most specific parameter`() {
        only("open class A\nclass B : A()\nfun g(a: A) {}\nfun <def>g(b: B) {}\nfun f(b: B) = <ref>g(b)")
    }

    @Test
    fun `parameter`() {
        one("fun f(<def>a: Int) = <ref>a")
    }

    @Test
    fun `parameter of a lambda that extends the receiver`() {
        one("fun f(s: String) = { <def>h: String.() -> Int -> s.<ref>h() }")
    }

    @Test
    fun `parameter that extends another type`() {
        one("class B\nfun String.<def>h() = 1\nfun f(s: String, h: B.() -> Int) = s.<ref>h()")
    }

    @Test
    fun `parameter that extends the receiver`() {
        one("fun f(s: String, <def>h: String.() -> Int) = s.<ref>h()")
    }

    @Test
    fun `project of a source set that is a content root`() {
        val main = "fun f() = shout()"
        myFixture.addFileToProject("w/settings.gradle.kts", "")
        myFixture.addFileToProject("w/app/build.gradle.kts", "")
        myFixture.addFileToProject("w/app/src/main/Main.kt", main)
        myFixture.addFileToProject(
            "w/core/src/main/Core.kt",
            "fun shout() = 1",
        )
        val roots = listOf(
            "w",
            "w/app",
            "w/app/src/main",
            "w/core/src/main",
        ).map(myFixture::findFileInTempDir)
        roots.forEach { PsiTestUtil.addContentRoot(module, it) }
        try {
            assertEquals(
                listOf("w/core/src/main/Core.kt"),
                filesAt(
                    "w/app/src/main/Main.kt",
                    main.indexOf("shout"),
                ),
            )
        } finally {
            roots.forEach { PsiTestUtil.removeContentEntry(module, it) }
        }
    }

    @Test
    fun `property that extends the receiver`() {
        one("class A { val <def>h: (String.() -> Int)? = null\nfun f(s: String) = s.<ref>h() }")
    }

    /** The IDE reads the class files with Java when the Kotlin plugin is disabled, and the tests have this plugin. */
    @Test
    fun `receiver of a compiled extension read as java`() {
        if (!attachStdlib()) return
        val jar = GradleProjects
            .jarsFor(null)
            .first { it.name.startsWith("kotlin-stdlib-2") }
        val file = JarFileSystem
            .getInstance()
            .refreshAndFindFileByPath("${jar.path}!/kotlin/StandardKt__StandardKt.class")
            ?: error("no class file in $jar")
        val names = ClsFileImpl
            .buildFileStub(file, file.contentsToByteArray())
            ?.childrenStubs
            .orEmpty()
            .flatMap { it.childrenStubs }
            .filterIsInstance<PsiMethodStub>()
            .filter { it.name == "run" }
            .flatMap { it.childrenStubs }
            .flatMap { it.childrenStubs }
            .filterIsInstance<PsiParameterStub>()
            .map { it.name }
        assertContainsElements(names, "\$this\$run", "block")
    }

    @Test
    fun `receiver of a reference`() {
        one("fun g(<def>a: String) = <ref>a::length")
    }

    @Test
    fun `reference to a java method`() {
        val door = (
            "package j; public class Door { public boolean <def>isOpen() { return true; } public static void "
            + "close() {} }"
        )
        resolve.check(
            TestFile("j/Door.java", door),
            TestFile("a.kt", "val r = j.Door::<ref>isOpen"),
        )
        resolve.check(
            TestFile("k/Door.java", door.replace("j;", "k;")),
            TestFile(
                "b.kt",
                "import k.Door\nfun f(d: Door) = d::<ref>isOpen",
            ),
        )
    }

    @Test
    fun `reference to a member and not to the companion`() {
        one("class A { fun <def>f() {} ; companion object { fun f() {} } } val r = A::<ref>f")
    }

    @Test
    fun `reference to a member of super`() {
        one("open class A { open fun <def>f() {} } class B : A() { override fun f() {} ; val r = super::<ref>f }")
    }

    @Test
    fun `reference to a method of a class`() {
        one("class A { fun <def>f() {} } val r = A::<ref>f")
    }

    @Test
    fun `reference to a method of a value`() {
        one("class A { fun <def>f() {} } fun g(a: A) = a::<ref>f")
    }

    @Test
    fun `reference to a method of an object`() {
        one("object A { fun <def>f() {} } val r = A::<ref>f")
    }

    @Test
    fun `reference to a method through an alias`() {
        one("class A { fun <def>f() {} } typealias T = A val r = T::<ref>f")
    }

    @Test
    fun `reference to a property of a class`() {
        one("class A(val <def>p: Int) val r = A::<ref>p")
    }

    @Test
    fun `reference to a top level property`() {
        one("val <def>p = 1 val r = ::<ref>p")
    }

    @Test
    fun `reference to an extension`() {
        one("class A fun A.<def>f() {} val r = A::<ref>f")
    }

    @Test
    fun `reference to an inherited method`() {
        one("open class A { fun <def>f() {} } class B : A() val r = B::<ref>f")
    }

    @Test
    fun `reference to an overriding constructor property`() {
        one("open class A { open val p = 0 } class B(override val <def>p: Int) : A() val r = B::<ref>p")
    }

    @Test
    fun `result of a chain of maps`() {
        withStdlib("class A(val p: B) class Z(val a: A) fun f(xs: List<Z>) = xs.map(Z::a).map { it.p }.first().<ref>q")
    }

    @Test
    fun `result of a java static method`() {
        one("import java.util.Optional\nclass B { val <def>q = 1 }\nfun f(b: B) = Optional.of(b).get().<ref>q")
    }

    @Test
    fun `result of a java static method with an index`() {
        one(
            "import java.util.Collections\nclass B { val <def>q = 1 }\nfun f(b: B) = "
            + "Collections.singletonList(b)[0].<ref>q",
        )
    }

    @Test
    fun `result of a lambda that ends with a declaration`() {
        if (attachStdlib()) unresolved("class B { val q = 1 }\nclass A(val p: B)\nfun f(a: A) = a.let { it.p; val z = 1 }.<ref>q")
    }

    @Test
    fun `result of a sequence`() {
        withStdlib("class A(val p: B, val ps: List<B>) fun f(xs: List<A>) = xs.asSequence().map { it.p }.first().<ref>q")
    }

    @Test
    fun `result of associateWith with a property reference`() {
        withStdlib(
            "class A(val p: B, val ps: List<B>) { fun g() = p } fun f(xs: List<A>) = "
            + "xs.associateWith(A::p).values.first().<ref>q",
        )
    }

    @Test
    fun `result of flatMap with a lambda`() {
        withStdlib(
            "class A(val p: B, val ps: List<B>) { fun g() = p } fun f(xs: List<A>) = xs.flatMap { it.ps "
            + "}.first().<ref>q",
        )
    }

    @Test
    fun `result of flatMap with a property reference`() {
        withStdlib(
            "class A(val p: B, val ps: List<B>) { fun g() = p } fun f(xs: List<A>) = "
            + "xs.flatMap(A::ps).first().<ref>q",
        )
    }

    @Test
    fun `result of fold with named arguments`() {
        withStdlib("class X\nfun f(xs: List<X>, b: B) = xs.fold(operation = { acc, x -> acc }, initial = b).<ref>q")
    }

    @Test
    fun `result of getOrPut on a java map`() {
        withStdlib("val m = HashMap<Int, B>()\nfun f(b: B) = m.getOrPut(1) { b }.<ref>q")
    }

    @Test
    fun `result of getOrPut on a java map without type arguments`() {
        withStdlib("val m = HashMap(mapOf(1 to B()))\nfun f(b: B) = m.getOrPut(1) { b }.<ref>q")
    }

    @Test
    fun `result of let with a lambda`() {
        withStdlib("class A(val p: B, val ps: List<B>) { fun g() = p } fun f(a: A) = a.let { it.p }.<ref>q")
    }

    @Test
    fun `result of map with a bound reference`() {
        withStdlib(
            "class A(val p: B, val ps: List<B>) { fun g() = p } class C { fun h(a: A) = a.p } fun f(xs: List<A>, c: "
            + "C) = "
            + "xs.map(c::h).first().<ref>q",
        )
    }

    @Test
    fun `result of map with a constructor reference`() {
        withStdlib("class D(val a: Int) { val b = B() } fun f(xs: List<Int>) = xs.map(::D).first().b.<ref>q")
    }

    @Test
    fun `result of map with a function reference`() {
        withStdlib("class A(val p: B, val ps: List<B>) { fun g() = p } fun f(xs: List<A>) = xs.map(A::g).first().<ref>q")
    }

    @Test
    fun `result of map with a labelled return`() {
        withStdlib("class A(val p: B, val ps: List<B>) fun f(xs: List<A>) = xs.map { return@map it.p }.first().<ref>q")
    }

    @Test
    fun `result of map with a lambda`() {
        withStdlib("class A(val p: B, val ps: List<B>) { fun g() = p } fun f(xs: List<A>) = xs.map { it.p }.first().<ref>q")
    }

    @Test
    fun `result of map with a lambda in parentheses`() {
        withStdlib(
            "class A(val p: B, val ps: List<B>) { fun g() = p } fun f(xs: List<A>) = xs.map({ a -> a.p "
            + "}).first().<ref>q",
        )
    }

    @Test
    fun `result of map with a named argument`() {
        withStdlib("class A(val p: B, val ps: List<B>) fun f(xs: List<A>) = xs.map(transform = { it.p }).first().<ref>q")
    }

    @Test
    fun `result of map with a property reference`() {
        withStdlib("class A(val p: B, val ps: List<B>) { fun g() = p } fun f(xs: List<A>) = xs.map(A::p).first().<ref>q")
    }

    @Test
    fun `result of map with an anonymous function`() {
        withStdlib("class A(val p: B, val ps: List<B>) fun f(xs: List<A>) = xs.map(fun(a: A): B = a.p).first().<ref>q")
    }

    @Test
    fun `return type follows the chosen overload`() {
        one(
            "class R { fun <def>go() {} }\nclass S\nfun g(a: String): S = S()\nfun g(a: Int): R = R()\nfun f() = "
            + "g(1).<ref>go()",
        )
    }

    @Test
    fun `same package other file`() {
        check(
            TestFile(
                "src/a/Util.kt",
                "package a\nfun <def>helper() {}",
            ),
            TestFile(
                "src/a/Main.kt",
                "package a\nfun f() = <ref>helper()",
            ),
        )
    }

    @Test
    fun `second parameter of a fold that is not the one of a collection`() {
        one(
            "class A\nclass B { val <def>q = 1 }\nclass C { fun fold(a: A, f: (A, B) -> A) = a }\n"
            + "fun f(c: C, a: A) = c.fold(a) { acc, b -> b.<ref>q; acc }",
        )
    }

    @Test
    fun `second parameter of fold`() {
        withStdlib("class X\nfun f(xs: List<B>, a: X) = xs.fold(a) { acc, x -> x.<ref>q }")
    }

    @Test
    fun `second parameter of forEachIndexed`() {
        withStdlib("fun f(xs: List<B>) { xs.forEachIndexed { i, x -> x.<ref>q } }")
    }

    @Test
    fun `second parameter of reduce`() {
        withStdlib("fun f(xs: List<B>) = xs.reduce { a, x -> x.<ref>q }")
    }

    @Test
    fun `second parameter of the forEach of a java map`() {
        withStdlib("fun f(m: Map<Int, B>) { m.forEach { k, v -> v.<ref>q } }")
    }

    @Test
    fun `shadowing nearest`() {
        one("fun f() { val x = 1; val <def>x = 2; <ref>x }")
    }

    @Test
    fun `smart cast after an early return`() {
        one(shapes + "fun f(x: Shape) {\n  if (x !is Circle) return\n  x.<ref>area()\n}")
    }

    @Test
    fun `smart cast after an early throw in a block`() {
        one(shapes + "fun f(x: Shape) {\n  if (x !is Circle) { log(); throw IllegalStateException() }\n  x.<ref>area()\n}")
    }

    @Test
    fun `smart cast by require`() {
        one(shapes + "fun f(x: Shape) {\n  require(x is Circle)\n  x.<ref>area()\n}")
    }

    @Test
    fun `smart cast by when subject`() {
        one(shapes + "fun f(x: Shape) = when (x) { is Square -> 0\n is Circle -> x.<ref>area() }")
    }

    @Test
    fun `smart cast by when subject variable`() {
        one(shapes + "fun g(): Shape = TODO()\nfun f() = when (val s = g()) { is Circle -> s.<ref>area()\n else -> 0 }")
    }

    @Test
    fun `smart cast by when without subject`() {
        one(shapes + "fun f(x: Shape) = when { x is Circle -> x.<ref>area()\n else -> 0 }")
    }

    @Test
    fun `smart cast gives the type of a chained call`() {
        one(
            "class R { fun <def>go() {} }\ninterface A\nclass B : A { fun r() = R() }\nfun f(a: A) { if (a is B) "
            + "a.r().<ref>go() }",
        )
    }

    @Test
    fun `smart cast in the else of a negated check`() {
        one(shapes + "fun f(x: Shape) { if (x !is Circle) {} else x.<ref>area() }")
    }

    @Test
    fun `smart cast in the then branch`() {
        one(shapes + "fun f(x: Shape) { if (x is Circle) x.<ref>area() }")
    }

    @Test
    fun `smart cast of it`() {
        one(shapes + "fun f(xs: List<Shape>) = xs.forEach { if (it is Circle) it.<ref>area() }")
    }

    @Test
    fun `smart cast on the right of and`() {
        one(shapes + "fun f(x: Shape) = x is Circle && x.<ref>area() > 0")
    }

    @Test
    fun `smart cast on the right of or`() {
        one(shapes + "fun f(x: Shape) = x !is Circle || x.<ref>area() > 0")
    }

    @Test
    fun `smart cast picks the checked class among two`() {
        only(
            "class Circle { fun <def>area() = 1 }\nclass Square { fun area() = 2 }\nfun f(x: Any) { if (x is "
            + "Square) return\n if (x is "
            + "Circle) x.<ref>area() }",
        )
    }

    @Test
    fun `smart cast with a negated parenthesized check`() {
        one(shapes + "fun f(x: Shape) { if (!(x !is Circle)) x.<ref>area() }")
    }

    @Test
    fun `spread array in a compiled call`() {
        withStdlib("fun f(xs: Array<B>) = listOf(*xs).first().<ref>q")
    }

    @Test
    fun `star import`() {
        check(
            TestFile(
                "src/lib/Lib.kt",
                "package lib\nfun <def>tool() {}",
            ),
            TestFile(
                "src/app/Main.kt",
                "package app\nimport lib.*\nfun f() = <ref>tool()",
            ),
        )
    }

    /**
     * The plugin attaches Gradle jars as a *synthetic* library (not a module library): reproduce that and check that
     * compiled stdlib members and extensions are found (`Result.getOrNull`, `filter`, `maxByOrNull`).
     */
    @Test
    fun `stdlib through synthetic library like in the IDE`() {
        if (!attachStdlib()) return
        val code = (
            "class Card(val s: Int)\n"
            + "fun List<Card>.findHighCard(): Result<Card> { "
            + "val c = this.maxByOrNull { it.s } ?: return Result.failure(Exception()); return Result.success(c) }\n"
            + "fun f(cards: List<Card>) = cards.filter { it.s > 1 }.findHighCard().getOrNull()\n"
        )
        myFixture.configureByText("Solver.kt", code)

        fun targetOf(
            word: String,
            nth: Int = 0,
        ): String? {
            var idx = -1
            repeat(
                nth + 1,
            ) { idx = code.indexOf(word, idx + 1) }
            return (targetsAt(myFixture.file, idx).firstOrNull() as? com.intellij.psi.PsiNamedElement)?.name
        }
        assertEquals(
            "findHighCard",
            targetOf("findHighCard", 1),
        )
        assertTrue(targetOf("getOrNull").orEmpty().startsWith("getOrNull"))
        assertEquals("filter", targetOf("filter"))
        assertEquals("maxByOrNull", targetOf("maxByOrNull"))
    }

    @Test
    fun `super call`() {
        one("open class A { open fun <def>f() {} } class B : A() { override fun f() = super.<ref>f() }")
    }

    @Test
    fun `super call in an enum`() {
        java(
            "enum class A { X; override fun toString() = super.<ref>toString() }",
            "java.lang.Enum.toString",
        )
    }

    @Test
    fun `super call of the second supertype`() {
        one(
            "interface I { fun g() {} } open class A { open fun <def>f() {} } class B : I, A() { fun h() = "
            + "super.<ref>f() }",
        )
    }

    @Test
    fun `super call with a label`() {
        one("open class A { open fun <def>f() {} } class B : A() { inner class C { fun g() = super@B.<ref>f() } }")
    }

    @Test
    fun `super call with a type`() {
        one(
            "interface A { fun <def>f() {} } interface I { fun f() {} } class B : A, I { override fun f() = "
            + "super<A>.<ref>f() }",
        )
    }

    @Test
    fun `super call without a supertype`() {
        java(
            "class A { override fun toString() = super.<ref>toString() }",
            "java.lang.Object.toString",
        )
    }

    @Test
    fun `super property`() {
        one(
            "open class R { fun <def>go() {} } open class A { open val p = R() } class B : A() { fun h() = "
            + "super.p.<ref>go() }",
        )
    }

    @Test
    fun `targets in several files are in path order`() {
        val names = listOf("e", "c", "a", "d", "b").map { "$it.kt" }
        val files = names.map { TestFile(it, "fun go() {}") }
        val targets = resolve.targets(
            *files.toTypedArray(),
            TestFile("main.kt", "fun f() = <ref>go()"),
        )
        assertEquals(
            names.sorted(),
            targets.map { it.containingFile.name },
        )
    }

    override fun tearDown() {
        try {
            GradleProjects
                .getInstance(project)
                .clearForTests()
        } finally {
            super.tearDown()
        }
    }

    @Test
    fun `this in extension`() {
        one("class A { val <def>p = 1 } fun A.ext() = <ref>p")
    }

    @Test
    fun `this in the getter of an extension property`() {
        one("class A { val b = 1 }\nval A.<def>c get() = 1\nval A.d get() = this.<ref>c")
    }

    @Test
    fun `this outside a class`() {
        unresolved("val x = this.<ref>y")
    }

    @Test
    fun `top level function`() {
        one("fun <def>g() {} fun f() { <ref>g() }")
    }

    @Test
    fun `type of the entries of a map`() {
        one("class A { val <def>q = 1 } fun f(m: Map<String, A>) { for (e in m.entries) e.value.<ref>q }")
    }

    @Test
    fun `type of the keys of a map`() {
        one("class A { val <def>q = 1 } fun f(m: Map<A, Int>) { for (k in m.keys) k.<ref>q }")
    }

    @Test
    fun `type reference`() {
        one("class <def>A; fun f(a: <ref>A) {}")
    }

    @Test
    fun `unknown argument types keep every overload`() {
        myFixture.configureByText(
            "main.kt",
            "fun g(a: String) {}\nfun g(a: Int) {}\nfun f() = <caret>g(unknown())",
        )
        assertEquals(
            2,
            targetsAt(myFixture.file, myFixture.caretOffset).size,
        )
    }

    @Test
    fun `unresolved`() {
        unresolved("fun f() = <ref>nope()")
    }

    @Test
    fun `value at an index of a class with two type arguments`() {
        one(
            "class B { val <def>q = 1 }\nclass C<K, V> { operator fun get(k: K): V = TODO() }\nfun f(c: C<Int, B>) "
            + "= c[1].<ref>q",
        )
    }

    @Test
    fun `value of fold on a result`() {
        withStdlib("fun f(r: Result<B>) = r.fold({ it.<ref>q }, { 1 })")
    }

    @Test
    fun `value of fold on a result with named arguments`() {
        withStdlib("fun f(r: Result<B>) = r.fold(onFailure = { 1 }, onSuccess = { it.<ref>q })")
    }

    @Test
    fun `value of the file wins over an extension property of a library`() {
        if (!attachStdlib()) return
        one("val <def>indices = 1\nfun f(xs: List<Int>) = xs.apply { <ref>indices }")
    }

    @Test
    fun `wildcard of a java method`() {
        myFixture.addClass(
            "package p; public class Holder { public java.util.List<? extends String> getItems() { return null; } }",
        )
        java(
            "fun f(h: p.Holder) { for (x in h.items) x.<ref>length }",
            "java.lang.String.length",
        )
    }

    private fun addNode() {
        myFixture.addFileToProject(
            "p/Node.java",
            "package p; public class Node { public Node[] getChildren() { return null; } }",
        )
    }

    /** False when the Gradle cache of this machine has no kotlin-stdlib. */
    private fun attachStdlib(): Boolean {
        val jars = GradleProjects.jarsFor(null)
        if (jars.isEmpty()) return false
        VfsRootAccess.allowRootAccess(
            testRootDisposable,
            jars.first().parentFile.path,
        )
        GradleProjects
            .getInstance(project)
            .setJarsForTests(jars)
        return true
    }

    private fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    /** The files that the reference at [offset] of the file at [path] leads to (the files are already added). */
    private fun filesAt(
        path: String,
        offset: Int,
    ): List<String> {
        val file = myFixture.configureFromTempProjectFile(path)
        return targetsAt(file, offset).map { it.containingFile.virtualFile.path.substringAfter("/src/") }
    }

    /** Java target identified by name (mock JDK has no meaningful offsets for us). */
    private fun java(
        code: String,
        expected: String,
    ) {
        val names = resolve
            .targets(TestFile("main.kt", code))
            .map {
                when (it) {
                    is PsiMember -> "${it.containingClass?.qualifiedName ?: (it as? PsiClass)?.qualifiedName}.${it.name}"
                    else -> it.toString()
                }
            }
        assertTrue(
            "got $names",
            names.any { it.endsWith(expected) },
        )
    }

    private fun one(code: String) {
        check(TestFile("src/main.kt", code))
    }

    /** Like [one], and the reference has no other target. */
    private fun only(code: String) {
        MarkedResolve(myFixture, single = true).check(TestFile("src/main.kt", code))
    }

    /** Like [only], for [declaration] with each one of [uses] in a file of its own. */
    private fun onlyInEach(
        declaration: String,
        vararg uses: String,
    ) {
        uses.forEachIndexed { i, use ->
            MarkedResolve(myFixture, single = true).check(TestFile(
                "src/main$i.kt",
                "$declaration\n$use",
            ))
        }
    }

    private fun unresolved(code: String) {
        resolve.none(TestFile("src/main.kt", code))
    }

    private fun withStdlib(code: String) {
        if (attachStdlib()) one("class B { val <def>q = 1 }\n$code")
    }
}

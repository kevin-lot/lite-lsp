package me.kevinlot.lite.rust

import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.cpuTime
import me.kevinlot.lite.core.targetsAt
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPath
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * `<ref>` marks the reference (just before its name), `<def>` the expected target name. Multi-file cases: `//- path`
 * headers, the first file is the one containing `<ref>` or not.
 */
@RunWith(JUnit4::class)
class RsResolveTest : BasePlatformTestCase() {
    private val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture)
        }

    @Test
    fun `a binding of a chain of conditions`() {
        one("""fn f(a: Option<u8>) { if let Some(<def>x) = a && <ref>x > 1 {} }""")
    }

    @Test
    fun `a binding of a chain of conditions in a loop`() {
        one("""fn f(a: Option<u8>) { while let Some(<def>x) = a && let Some(y) = g(<ref>x) {} }""")
    }

    @Test
    fun `a circle of imports does not lose a name`() {
        one(
            """
                mod a { use crate::*; fn f(x: B) {} }
                mod b { use crate::*; fn f(x: <ref>B) {} }
                mod c { use crate::*; pub struct <def>B; }
                mod d { pub use crate::c::B; }
                pub use a::*;
                pub use b::*;
                pub use d::B;
            """,
        )
    }

    @Test
    fun `a condition does not see its own binding`() {
        one("""fn f(<def>x: Option<u8>) { if let Some(x) = <ref>x {} }""")
    }

    @Test
    fun `a function with the name of its module`() {
        one(
            """
                mod make { pub fn <def>make() {} }
                pub use self::make::make;
                fn f() { <ref>make(); }
            """,
        )
    }

    @Test
    fun `a glob of an enum does not give its functions`() {
        unresolved(
            """
                enum E { A }
                impl E { fn make() {} }
                use E::*;
                fn f() { <ref>make(); }
            """,
        )
    }

    /**
     * web-sys has 1700 `pub use gen_X::*` in one module: each prefix is found among the module's names, not through the
     * other globs.
     */
    @Test
    fun `a module of many globs`() {
        val mods = (0 until 2000).joinToString(
            "\n",
        ) { "mod gen_$it { pub struct S$it; } pub use gen_$it::*;" }
        one("$mods\nmod gen_last { pub struct <def>Last; } pub use gen_last::*;\nfn f(_: <ref>Last) {}")
    }

    @Test
    fun `a star in a group of imports`() {
        one(
            """
                mod a { pub struct <def>A; }
                mod b { use crate::a::{self, *}; fn f(x: <ref>A) {} }
            """,
        )
    }

    @Test
    fun `an associated function of a supertrait`() {
        one("""trait A { fn <def>make() -> u8; } trait B: A {} fn f<T: B>() { T::<ref>make(); }""")
    }

    @Test
    fun `an inner function does not see the bindings of the outer one`() {
        unresolved("""fn f(p: u8) { let x = 1; fn g() { <ref>x; } }""")
    }

    @Test
    fun `an inner function does not see the parameters of the outer one`() {
        unresolved("""fn f(p: u8) { fn g() { <ref>p; } }""")
    }

    @Test
    fun `an inner function sees the constants of the outer one`() {
        one("""fn f() { const <def>X: u8 = 1; fn g() { <ref>X; } }""")
    }

    @Test
    fun `array element type in for`() {
        one("""struct S { <def>a: i32 } fn f(xs: [S; 2]) { for s in xs { s.<ref>a; } }""")
    }

    @Test
    fun `assert matches binding and message`() {
        one("""enum E { A(i32) } fn f(e: E, <def>n: i32) { assert_matches!(e, E::A(n) if n > 0, "{}", <ref>n); }""")
    }

    @Test
    fun `assert matches does not bind the names around it`() {
        unresolved("""enum E { A(i32) } fn f(e: E, n: i32) { assert_matches!(e, E::A(<ref>n)); }""")
    }

    @Test
    fun `associated fn`() {
        one("""struct S; impl S { fn <def>new() -> S { S } } fn f() { S::<ref>new(); }""")
    }

    @Test
    fun `binding not visible before let`() {
        unresolved("""fn f() { <ref>x; let x = 1; }""")
    }

    @Test
    fun `chained method returning Self`() {
        one("""struct B; impl B { fn new() -> Self { B } fn <def>with(self) -> Self { self } } fn f() { B::new().with().<ref>with(); }""")
    }

    @Test
    fun `closure parameter`() {
        one("""fn f() { let c = |<def>v| <ref>v; }""")
    }

    @Test
    fun `crate and super`() {
        one("""fn <def>top() {} mod m { fn f() { super::<ref>top(); crate::top(); } }""")
    }

    @Test
    fun `cyclic supertraits`() {
        unresolved("""trait A: B {} trait B: A {} fn f<T: A>(t: T) { t.<ref>nope(); }""")
    }

    @Test
    fun `cyclic type alias as qualifier`() {
        unresolved("""type A = B; type B = A; fn f() { A::<ref>nope(); }""")
    }

    @Test
    fun `cyclic type alias as receiver`() {
        unresolved("""type A = B; type B = A; fn f(x: A) { x.<ref>nope(); }""")
    }

    @Test
    fun `cyclic type alias in struct literal`() {
        unresolved("""type A = B; type B = A; fn f() { A { <ref>x: 1 }; }""")
    }

    @Test
    fun `deref to target`() {
        one(
            """trait Deref { type Target; } struct Inner; impl Inner { fn <def>go(&self) {} }
           struct Wrap; impl Deref for Wrap { type Target = Inner; }
           fn f(w: Wrap) { w.<ref>go(); }""",
        )
    }

    @Test
    fun `derive gives trait methods`() {
        one("""trait Clone { fn <def>clone(&self) -> Self; } #[derive(Clone)] struct S; fn f(s: S) { s.<ref>clone(); }""")
    }

    @Test
    fun `enum variant path`() {
        one("""enum E { <def>A, B } fn f() { E::<ref>A; }""")
    }

    @Test
    fun `field of struct`() {
        one("""struct S { <def>a: i32 } fn f(s: S) { s.<ref>a; }""")
    }

    @Test
    fun `field on self`() {
        one("""struct S { <def>a: i32 } impl S { fn m(&self) -> i32 { self.<ref>a } }""")
    }

    @Test
    fun `fn parameter`() {
        one("""fn f(<def>a: i32) { <ref>a; }""")
    }

    @Test
    fun `for binding`() {
        one("""fn f() { for <def>i in 0..3 { <ref>i; } }""")
    }

    @Test
    fun `function call`() {
        one("""fn <def>g() {} fn f() { <ref>g(); }""")
    }

    @Test
    fun `generic field substitution`() {
        one("""struct In { <def>x: i32 } struct W<T> { inner: T } fn f(w: W<In>) { w.inner.<ref>x; }""")
    }

    @Test
    fun `generic param`() {
        one("""fn f<<def>T>(x: <ref>T) {}""")
    }

    @Test
    fun `if let binding`() {
        one("""enum O { S(i32), N } fn f(o: O) { if let O::S(<def>v) = o { <ref>v; } }""")
    }

    @Test
    fun `if let destructuring type`() {
        one("""struct In { <def>v: i32 } enum O { S(In), N } fn f(o: O) { if let O::S(x) = o { x.<ref>v; } }""")
    }

    @Test
    fun `inline module path`() {
        one("""mod m { pub fn <def>g() {} } fn f() { m::<ref>g(); }""")
    }

    @Test
    fun `let with inferred type`() {
        one("""struct S; impl S { fn new() -> S { S } fn <def>m(&self) {} } fn f() { let s = S::new(); s.<ref>m(); }""")
    }

    @Test
    fun `local binding`() {
        one("""fn f() { let <def>x = 1; let y = <ref>x; }""")
    }

    @Test
    fun `local item in block`() {
        one("""fn f() { fn <def>inner() {} <ref>inner(); }""")
    }

    @Test
    fun `macro arguments after a macro with a syntax of its own`() {
        one("""fn f(<def>a: u8) { outer!(inner!(x => y), <ref>a); }""")
    }

    @Test
    fun `macro arguments in square brackets`() {
        one("""fn f(<def>a: u8) { list![1, <ref>a]; }""")
    }

    @Test
    fun `macro arguments with a field`() {
        one("""struct S { <def>a: u8 } fn f(s: S) { info!("{}", s.<ref>a); }""")
    }

    @Test
    fun `macro arguments with a name`() {
        one("""fn f(<def>a: u8) { log::check!(b = 1, <ref>a,); }""")
    }

    @Test
    fun `macro of a directory sharing the crate prefix is not preferred`() {
        myFixture.addFileToProject(
            "src/a.rs",
            "macro_rules! shout { () => {} }",
        )
        myFixture.addFileToProject(
            "src2/b.rs",
            "macro_rules! shout { () => {} }",
        )
        myFixture.addFileToProject("src/lib.rs", "fn f() { shout!(); }")
        val file = myFixture.configureFromTempProjectFile("src/lib.rs")
        assertEquals(
            listOf("a.rs"),
            targetsAt(file, file.text.indexOf("shout")).map { it.containingFile.name },
        )
    }

    @Test
    fun `macro rules`() {
        one("""macro_rules! <def>m { () => {} } fn f() { <ref>m!(); }""")
    }

    /**
     * The names of a module are indexed once: without it, each of these took more than a second. CPU time: the machine
     * may be busy.
     */
    @Test
    fun `many names of a module of many globs`() {
        val mods = (0 until 1700).joinToString(
            "\n",
        ) { "mod gen_$it { pub struct S$it; } pub use gen_$it::*;" }
        val functions = (0 until 20).joinToString("\n") { "fn f$it(_: S${it * 50}) {}" }
        val file = myFixture.configureByText("lib.rs", "$mods\n$functions\n")
        val paths = PsiTreeUtil
            .findChildrenOfType(file, RsPath::class.java)
            .filter { it.text.startsWith("S") }
        assertSize(20, paths)
        val ms = cpuTime {
            for (path in paths) {
                val targets = (path.reference as PsiPolyVariantReference)
                    .multiResolve(false)
                    .map { (it.element as RsNamedElement).name }
                assertEquals(listOf(path.text), targets)
            }
        }
        assertTrue("too slow: $ms ms", ms < 5000)
    }

    @Test
    fun `match arm binding`() {
        one("""enum E { A(i32) } fn f(e: E) { match e { E::A(<def>n) => <ref>n } }""")
    }

    /** The second argument of `matches!` is a pattern: its names are new. */
    @Test
    fun `matches binding`() {
        one("""enum E { A(i32) } fn f(e: E, n: i32) { matches!(e, E::A(<def>n) if <ref>n > 0); }""")
    }

    @Test
    fun `matches destructuring type`() {
        one("""struct In { <def>v: i32 } enum O { S(In), N } fn f(o: O) { matches!(o, O::S(x) if x.<ref>v > 0,); }""")
    }

    @Test
    fun `matches does not bind the names around it`() {
        unresolved("""enum E { A(i32) } fn f(e: E, n: i32) { matches!(e, E::A(<ref>n)); }""")
    }

    @Test
    fun `matches variant`() {
        one("""enum E { <def>A, B } fn f(e: E) { matches!(e, E::B | E::<ref>A); }""")
    }

    /** The concrete implementation is the useful target, not the trait declaration. */
    @Test
    fun `method from trait impl`() {
        one("""trait T { fn hello(&self); } struct S; impl T for S { fn <def>hello(&self) {} } fn f(s: S) { s.<ref>hello(); }""")
    }

    @Test
    fun `method on struct`() {
        one("""struct S; impl S { fn <def>m(&self) {} } fn f(s: S) { s.<ref>m(); }""")
    }

    @Test
    fun `method on type param bound`() {
        one("""trait Speak { fn <def>speak(&self); } fn f<T: Speak>(t: T) { t.<ref>speak(); }""")
    }

    @Test
    fun `method through reference`() {
        one("""struct S; impl S { fn <def>m(&self) {} } fn f(s: &S) { s.<ref>m(); }""")
    }

    @Test
    fun `mod declaration to file`() {
        check(
            TestFile("src/lib.rs", """mod <ref>util;"""),
            TestFile("src/util.rs", """<def>pub fn x() {}"""),
        )
    }

    @Test
    fun `mod rs and super from nested file`() {
        check(
            TestFile(
                "src/lib.rs",
                """mod net; pub fn <def>root_fn() {}""",
            ),
            TestFile("src/net/mod.rs", """mod tcp;"""),
            TestFile(
                "src/net/tcp.rs",
                """fn f() { crate::<ref>root_fn(); }""",
            ),
        )
    }

    @Test
    fun `nested group self`() {
        one("""mod <def>m { pub fn g() {} } use m::{self as mm}; fn f() { <ref>mm::g(); }""")
    }

    @Test
    fun `path into other file`() {
        check(
            TestFile(
                "src/lib.rs",
                """mod util; fn f() { util::<ref>helper(); }""",
            ),
            TestFile(
                "src/util.rs",
                """pub fn <def>helper() {}""",
            ),
        )
    }

    @Test
    fun `pattern refers to unit variant`() {
        one("""enum E { <def>Empty, Full } use E::*; fn f(e: E) { match e { <ref>Empty => {} _ => {} } }""")
    }

    @Test
    fun `reexport chain`() {
        one("""mod a { pub struct <def>X; } mod b { pub use crate::a::X; } fn f(_: b::<ref>X) {}""")
    }

    @Test
    fun `Self in impl`() {
        one("""struct <def>S; impl S { fn new() -> <ref>Self { S } }""")
    }

    @Test
    fun `shadowing picks nearest`() {
        one("""fn f() { let x = 1; let <def>x = 2; <ref>x; }""")
    }

    @Test
    fun `struct literal field`() {
        one("""struct S { <def>a: i32 } fn f() { S { <ref>a: 1 }; }""")
    }

    @Test
    fun `struct type`() {
        one("""struct <def>S; fn f(_: <ref>S) {}""")
    }

    @Test
    fun `targets in several files are in path order`() {
        val names = listOf("e", "c", "a", "d", "b").map { "src/$it.rs" }
        val files = names.map { TestFile(
            it,
            "struct S; impl S { fn go(&self) {} }",
        ) }
        val targets = resolve.targets(
            *files.toTypedArray(),
            TestFile(
                "src/main.rs",
                "fn f(x: Unknown) { x.<ref>go(); }",
            ),
        )
        assertEquals(
            names.sorted(),
            targets.map { "src/" + it.containingFile.name },
        )
    }

    @Test
    fun `the impl blocks of another project are not seen`() {
        val cargo = "[package]\nname = \"x\"\n"
        resolve.none(
            TestFile("a/Cargo.toml", cargo),
            TestFile("b/Cargo.toml", cargo),
            TestFile(
                "b/src/lib.rs",
                "impl u8 { fn twice(self) {} }",
            ),
            TestFile(
                "a/src/lib.rs",
                "fn f(x: u8) { x.<ref>twice(); }",
            ),
        )
    }

    @Test
    fun `the last binding of a chain of conditions hides the others`() {
        one("""fn f(x: Option<Option<u8>>) { if let Some(x) = x && let Some(<def>x) = x { <ref>x; } }""")
    }

    @Test
    fun `trait default method`() {
        one("""trait T { fn <def>dflt(&self) {} } struct S; impl T for S {} fn f(s: S) { s.<ref>dflt(); }""")
    }

    @Test
    fun `tuple field`() {
        one("""struct P(i32, <def>i32); fn f(p: P) { p.<ref>1; }""")
    }

    @Test
    fun `unresolved`() {
        unresolved("""fn f() { <ref>nope(); }""")
    }

    @Test
    fun `use alias`() {
        one("""mod m { pub struct <def>Thing; } use m::Thing as T; fn f(_: <ref>T) {}""")
    }

    @Test
    fun `use glob`() {
        one("""mod m { pub fn <def>g() {} } use m::*; fn f() { <ref>g(); }""")
    }

    @Test
    fun `use glob of a local enum in a block`() {
        one("""fn f() { enum E { <def>A } use E::*; <ref>A; }""")
    }

    @Test
    fun `use glob of an unknown name in a block`() {
        unresolved("""fn f() { use nope::*; <ref>A; }""")
    }

    @Test
    fun `use group`() {
        one("""mod m { pub fn a() {} pub fn <def>b() {} } use m::{a, b}; fn f() { <ref>b(); }""")
    }

    @Test
    fun `use path segment`() {
        one("""mod <def>m { pub fn g() {} } use <ref>m::g;""")
    }

    @Test
    fun `where clause bound`() {
        one("""trait Speak { fn <def>speak(&self); } fn f<T>(t: &T) where T: Speak { t.<ref>speak(); }""")
    }

    private fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    private fun one(code: String) {
        check(TestFile("src/lib.rs", code))
    }

    private fun unresolved(code: String) {
        resolve.none(TestFile("src/lib.rs", code))
    }
}

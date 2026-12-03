package me.kevinlot.lite.rust

import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPath
import java.lang.management.ManagementFactory

/**
 * `<ref>` marks the reference (just before its name), `<def>` the expected target name.
 * Multi-file cases: `//- path` headers, the first file is the one containing `<ref>` or not.
 */
class RsResolveTest : BasePlatformTestCase() {
    private val resolve get() = MarkedResolve(myFixture)

    private fun check(vararg files: Pair<String, String>) = resolve.check(*files)

    private fun one(code: String) = check("src/lib.rs" to code)

    private fun unresolved(code: String) = resolve.none("src/lib.rs" to code)

    // ---------------------------------------------------------------- locals

    fun `test local binding`() = one("""fn f() { let <def>x = 1; let y = <ref>x; }""")

    fun `test shadowing picks nearest`() = one("""fn f() { let x = 1; let <def>x = 2; <ref>x; }""")

    fun `test binding not visible before let`() = unresolved("""fn f() { <ref>x; let x = 1; }""")

    fun `test fn parameter`() = one("""fn f(<def>a: i32) { <ref>a; }""")

    fun `test closure parameter`() = one("""fn f() { let c = |<def>v| <ref>v; }""")

    fun `test match arm binding`() = one("""enum E { A(i32) } fn f(e: E) { match e { E::A(<def>n) => <ref>n } }""")

    fun `test if let binding`() = one("""enum O { S(i32), N } fn f(o: O) { if let O::S(<def>v) = o { <ref>v; } }""")

    fun `test for binding`() = one("""fn f() { for <def>i in 0..3 { <ref>i; } }""")

    fun `test pattern refers to unit variant`() {
        one("""enum E { <def>Empty, Full } use E::*; fn f(e: E) { match e { <ref>Empty => {} _ => {} } }""")
    }

    // ---------------------------------------------------------------- items and paths

    fun `test function call`() = one("""fn <def>g() {} fn f() { <ref>g(); }""")

    fun `test struct type`() = one("""struct <def>S; fn f(_: <ref>S) {}""")

    fun `test generic param`() = one("""fn f<<def>T>(x: <ref>T) {}""")

    fun `test inline module path`() = one("""mod m { pub fn <def>g() {} } fn f() { m::<ref>g(); }""")

    fun `test crate and super`() = one("""fn <def>top() {} mod m { fn f() { super::<ref>top(); crate::top(); } }""")

    fun `test enum variant path`() = one("""enum E { <def>A, B } fn f() { E::<ref>A; }""")

    fun `test associated fn`() = one("""struct S; impl S { fn <def>new() -> S { S } } fn f() { S::<ref>new(); }""")

    fun `test Self in impl`() = one("""struct <def>S; impl S { fn new() -> <ref>Self { S } }""")

    fun `test local item in block`() = one("""fn f() { fn <def>inner() {} <ref>inner(); }""")

    fun `test macro rules`() = one("""macro_rules! <def>m { () => {} } fn f() { <ref>m!(); }""")

    fun `test unresolved`() = unresolved("""fn f() { <ref>nope(); }""")

    // ---------------------------------------------------------------- use

    fun `test use alias`() = one("""mod m { pub struct <def>Thing; } use m::Thing as T; fn f(_: <ref>T) {}""")

    fun `test use group`() = one("""mod m { pub fn a() {} pub fn <def>b() {} } use m::{a, b}; fn f() { <ref>b(); }""")

    fun `test use glob`() = one("""mod m { pub fn <def>g() {} } use m::*; fn f() { <ref>g(); }""")

    /** web-sys has 1700 `pub use gen_X::*` in one module: each prefix is found among the module's names, not through the other globs. */
    fun `test a module of many globs`() {
        val mods = (0 until 2000).joinToString("\n") { "mod gen_$it { pub struct S$it; } pub use gen_$it::*;" }
        one("$mods\nmod gen_last { pub struct <def>Last; } pub use gen_last::*;\nfn f(_: <ref>Last) {}")
    }

    /** The names of a module are indexed once: without it, each of these took more than a second. CPU time: the machine may be busy. */
    fun `test many names of a module of many globs`() {
        val mods = (0 until 1700).joinToString("\n") { "mod gen_$it { pub struct S$it; } pub use gen_$it::*;" }
        val functions = (0 until 20).joinToString("\n") { "fn f$it(_: S${it * 50}) {}" }
        val file = myFixture.configureByText("lib.rs", "$mods\n$functions\n")
        val paths = PsiTreeUtil.findChildrenOfType(file, RsPath::class.java).filter { it.text.startsWith("S") }
        assertSize(20, paths)
        val threads = ManagementFactory.getThreadMXBean()
        val start = threads.currentThreadCpuTime
        for (path in paths) {
            val targets = (path.reference as PsiPolyVariantReference).multiResolve(false).map { (it.element as RsNamedElement).name }
            assertEquals(listOf(path.text), targets)
        }
        val ms = (threads.currentThreadCpuTime - start) / 1_000_000
        assertTrue("too slow: $ms ms", ms < 5000)
    }

    fun `test use path segment`() = one("""mod <def>m { pub fn g() {} } use <ref>m::g;""")

    fun `test nested group self`() = one("""mod <def>m { pub fn g() {} } use m::{self as mm}; fn f() { <ref>mm::g(); }""")

    fun `test reexport chain`() = one("""mod a { pub struct <def>X; } mod b { pub use crate::a::X; } fn f(_: b::<ref>X) {}""")

    // ---------------------------------------------------------------- files and modules

    fun `test mod declaration to file`() = check("src/lib.rs" to """mod <ref>util;""", "src/util.rs" to """<def>pub fn x() {}""")

    fun `test path into other file`() = check(
        "src/lib.rs" to """mod util; fn f() { util::<ref>helper(); }""",
        "src/util.rs" to """pub fn <def>helper() {}""",
    )

    fun `test mod rs and super from nested file`() = check(
        "src/lib.rs" to """mod net; pub fn <def>root_fn() {}""",
        "src/net/mod.rs" to """mod tcp;""",
        "src/net/tcp.rs" to """fn f() { crate::<ref>root_fn(); }""",
    )

    // ---------------------------------------------------------------- types: fields and methods

    fun `test field of struct`() = one("""struct S { <def>a: i32 } fn f(s: S) { s.<ref>a; }""")

    fun `test method on struct`() = one("""struct S; impl S { fn <def>m(&self) {} } fn f(s: S) { s.<ref>m(); }""")

    fun `test method through reference`() = one("""struct S; impl S { fn <def>m(&self) {} } fn f(s: &S) { s.<ref>m(); }""")

    fun `test field on self`() = one("""struct S { <def>a: i32 } impl S { fn m(&self) -> i32 { self.<ref>a } }""")

    fun `test chained method returning Self`() = one(
        """struct B; impl B { fn new() -> Self { B } fn <def>with(self) -> Self { self } } fn f() { B::new().with().<ref>with(); }""",
    )

    fun `test generic field substitution`() = one(
        """struct In { <def>x: i32 } struct W<T> { inner: T } fn f(w: W<In>) { w.inner.<ref>x; }""",
    )

    /** The concrete implementation is the useful target, not the trait declaration. */
    fun `test method from trait impl`() = one(
        """trait T { fn hello(&self); } struct S; impl T for S { fn <def>hello(&self) {} } fn f(s: S) { s.<ref>hello(); }""",
    )

    fun `test trait default method`() = one(
        """trait T { fn <def>dflt(&self) {} } struct S; impl T for S {} fn f(s: S) { s.<ref>dflt(); }""",
    )

    fun `test method on type param bound`() = one("""trait Speak { fn <def>speak(&self); } fn f<T: Speak>(t: T) { t.<ref>speak(); }""")

    fun `test where clause bound`() = one("""trait Speak { fn <def>speak(&self); } fn f<T>(t: &T) where T: Speak { t.<ref>speak(); }""")

    fun `test deref to target`() = one(
        """trait Deref { type Target; } struct Inner; impl Inner { fn <def>go(&self) {} }
           struct Wrap; impl Deref for Wrap { type Target = Inner; }
           fn f(w: Wrap) { w.<ref>go(); }""",
    )

    fun `test let with inferred type`() = one(
        """struct S; impl S { fn new() -> S { S } fn <def>m(&self) {} } fn f() { let s = S::new(); s.<ref>m(); }""",
    )

    fun `test struct literal field`() = one("""struct S { <def>a: i32 } fn f() { S { <ref>a: 1 }; }""")

    fun `test tuple field`() = one("""struct P(i32, <def>i32); fn f(p: P) { p.<ref>1; }""")

    fun `test derive gives trait methods`() = one(
        """trait Clone { fn <def>clone(&self) -> Self; } #[derive(Clone)] struct S; fn f(s: S) { s.<ref>clone(); }""",
    )

    fun `test if let destructuring type`() = one(
        """struct In { <def>v: i32 } enum O { S(In), N } fn f(o: O) { if let O::S(x) = o { x.<ref>v; } }""",
    )

    fun `test array element type in for`() = one("""struct S { <def>a: i32 } fn f(xs: [S; 2]) { for s in xs { s.<ref>a; } }""")

    // ---------------------------------------------------------------- cycles (invalid code must not overflow the stack)

    fun `test cyclic supertraits`() = unresolved("""trait A: B {} trait B: A {} fn f<T: A>(t: T) { t.<ref>nope(); }""")

    fun `test cyclic type alias as receiver`() = unresolved("""type A = B; type B = A; fn f(x: A) { x.<ref>nope(); }""")

    fun `test cyclic type alias as qualifier`() = unresolved("""type A = B; type B = A; fn f() { A::<ref>nope(); }""")

    fun `test cyclic type alias in struct literal`() = unresolved("""type A = B; type B = A; fn f() { A { <ref>x: 1 }; }""")

    fun `test macro of a directory sharing the crate prefix is not preferred`() {
        myFixture.addFileToProject("src/a.rs", "macro_rules! shout { () => {} }")
        myFixture.addFileToProject("src2/b.rs", "macro_rules! shout { () => {} }")
        myFixture.addFileToProject("src/lib.rs", "fn f() { shout!(); }")
        val file = myFixture.configureFromTempProjectFile("src/lib.rs")
        val ref = file.findReferenceAt(file.text.indexOf("shout")) as PsiPolyVariantReference
        assertEquals(listOf("a.rs"), ref.multiResolve(false).mapNotNull { it.element?.containingFile?.name })
    }
}

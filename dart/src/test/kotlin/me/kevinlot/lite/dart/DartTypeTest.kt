package me.kevinlot.lite.dart

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The type of a receiver, seen through Ctrl/Cmd+Click: supertypes, type parameters, functions and records. */
@RunWith(JUnit4::class)
class DartTypeTest : DartTestCase() {
    @Test
    fun `alias keeps its type argument`() {
        assertEquals(
            listOf("void m"),
            found("class A { void m() {} } typedef L<T> = List<T>; void f(L<A> xs) { xs.first.<ref>m(); }"),
        )
    }

    @Test
    fun `await on a subclass of Future`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } abstract class S implements Future<A> {} void f(S x) async { (await "
                + "x).<ref>m(); }",
            ),
        )
    }

    @Test
    fun `bound of a type parameter of a class`() {
        assertEquals(
            listOf("void m"),
            found("class A { void m() {} } class B<T extends A> { T t; void f() { t.<ref>m(); } }"),
        )
    }

    @Test
    fun `bound of a type parameter of a function`() {
        assertEquals(
            listOf("void m"),
            found("class A { void m() {} } void f<T extends A>(T t) { t.<ref>m(); }"),
        )
    }

    @Test
    fun `bound of a type parameter through this`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } class B<T extends A> { T get t => throw 0; void f() { this.t.<ref>m(); "
                + "} }",
            ),
        )
    }

    @Test
    fun `call of a callable class`() {
        assertEquals(
            listOf("void m"),
            found("class A { void m() {} } class B { A call() => A(); } void f(B b) { b().<ref>m(); }"),
        )
    }

    @Test
    fun `call of a callable class with a type argument`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } class B { List<T> call<T>(T t) => throw 0; } class C { static const b = "
                + "B(); } "
                + "void f(A a) { C.b(a).first.<ref>m(); }",
            ),
        )
    }

    @Test
    fun `call of a callable class with a written type argument`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } class B { List<T> call<T>() => throw 0; } class C { static const b = B(); "
                + "} "
                + "void f() { C.b<A>().first.<ref>m(); }",
            ),
        )
    }

    @Test
    fun `call of a function typed parameter`() {
        assertEquals(
            listOf("void m"),
            found("class A { void m() {} } void f(A make()) { make().<ref>m(); }"),
        )
    }

    @Test
    fun `closure given to a super parameter`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } class B<T> { void Function(T) g; B(this.g); } class C extends B<A> { "
                + "C(super.g); } void f() { C((x) => x.<ref>m()); }",
            ),
        )
    }

    @Test
    fun `closure in a ternary`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } void run(void Function(A) f) {} void f(bool c) { run(c ? (x) => "
                + "x.<ref>m() : (y) {}); }",
            ),
        )
    }

    @Test
    fun `closure in a ternary gives the type argument`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } T run<T>(T Function(A) f) => throw 0; void f(bool c) { run((c ? (x) => "
                + "x : (y) => y)).<ref>m(); }",
            ),
        )
    }

    /** The last name first, as its type needs the types of all the others. */
    @Test
    fun `each name of a long chain`() {
        listOf(
            ".b()",
            ".g",
            ".c((x) => x)",
            ".g!",
            "[0].g",
        ).forEach { link ->
            val file = myFixture.configureByText(
                "a.dart",
                "class A { A b() => this; A get g => this; T c<T>(T Function(A) f) => throw 0; "
                    .plus("A operator [](int i) => this; } void f(A a) { a${link.repeat(200)}; }"),
            )
            val names = PsiTreeUtil
                .findChildrenOfType(file, DartRef::class.java)
                .filter { it.text in setOf("b", "c", "g") }
                .sortedByDescending { it.textRange.endOffset }
            assertEquals(link, 200, names.size)
            assertEquals(
                link,
                200,
                names.count { DartResolver.resolve(it).isNotEmpty() },
            )
        }
    }

    @Test
    fun `enum with an interface is still an Enum`() {
        assertEquals(
            listOf("int get index;"),
            found("abstract class I {} enum E implements I { a; } void f(E e) { e.<ref>index; }"),
        )
    }

    @Test
    fun `extension on a bounded type parameter`() {
        assertEquals(
            listOf("int go"),
            found(
                "class A { void m() {} } class Z {} extension X<T extends Z> on T { void go() {} } extension "
                + "Y<T extends A> on T { int go() => 1; } void f(A a) { a.<ref>go(); }",
            ),
        )
    }

    @Test
    fun `extension on a record with the same fields`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } extension X<T> on (T, T) { T go() => \$1; } extension Y<T> on (T, T, T) "
                + "{ int go() => 1; } void f(A a) { (a, a).go().<ref>m(); }",
            ),
        )
    }

    @Test
    fun `inherited field read without this`() {
        assertEquals(
            listOf("void m"),
            found("class A { void m() {} } class B<T> { T t; } class C extends B<A> { void f() { t.<ref>m(); } }"),
        )
    }

    @Test
    fun `interface of a mixin does not hide the code of the superclass`() {
        assertEquals(
            listOf("int m"),
            found(
                "abstract class I { num m(); } class B { int m() => 1; } mixin M implements I {} "
                + "class C extends B with M {} void f(C c) { c.<ref>m(); }",
            ),
        )
    }

    @Test
    fun `last mixin hides the first one`() {
        assertEquals(
            listOf("int m"),
            found(
                "mixin M { String m() => ''; } mixin N { int m() => 1; } class C with M, N {} void f(C c) { "
                + "c.<ref>m(); }",
            ),
        )
    }

    @Test
    fun `loop on a subclass of Iterable`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } abstract class S extends Iterable<A> {} void f(S xs) { for (final x in "
                + "xs) { x.<ref>m(); } }",
            ),
        )
    }

    @Test
    fun `loop on a subclass of Iterable with another argument`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } abstract class S<K> implements Iterable<A> {} void f(S<int> xs) { for "
                + "(final x in xs) { x.<ref>m(); } }",
            ),
        )
    }

    @Test
    fun `member of Object on a type parameter`() {
        assertEquals(
            listOf("int get hashCode"),
            found("void f<T>(T t) { t.<ref>hashCode; }"),
        )
    }

    @Test
    fun `method given in place of a closure`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } A make(int i) => A(); void f(List<int> xs) { "
                + "xs.map(make).first.<ref>m(); }",
            ),
        )
    }

    @Test
    fun `mixin does not hide the code with what it needs`() {
        assertEquals(
            listOf("bool get on"),
            found(
                "mixin M { bool get on => true; } mixin N { Object get on; } class C with M, N {} "
                + "void f(C c) { c.<ref>on; }",
            ),
        )
    }

    @Test
    fun `mixin does not hide the superclass with Object`() {
        assertEquals(
            listOf("main.dart"),
            targets(
                TestFile(
                    "main.dart",
                    "class B { String toString() => 'b'; } mixin M {} class C extends B with M {} void f(C c) { "
                    + "c.<ref>toString(); }",
                ),
                *sdk,
            ).map { it.containingFile.name },
        )
    }

    @Test
    fun `mixin hides the superclass`() {
        assertEquals(
            listOf("String m"),
            found(
                "class B { int m() => 1; } mixin M { String m() => ''; } class C extends B with M {} void f(C "
                + "c) { c.<ref>m(); }",
            ),
        )
    }

    @Test
    fun `pattern on a subclass of List`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } abstract class S implements List<A> {} void f(S xs) { final [x] = xs; "
                + "x.<ref>m(); }",
            ),
        )
    }

    @Test
    fun `pattern on a subclass of Map`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } abstract class S implements Map<int, A> {} void f(S xs) { final {1: x} "
                + "= xs; x.<ref>m(); }",
            ),
        )
    }

    @Test
    fun `return of a closure inside another one`() {
        assertEquals(
            listOf("void m"),
            found(
                "class A { void m() {} } T run<T>(T Function() f) => throw 0; void f(A a) { run(() { final g = "
                + "() { return 1; }; return a; }).<ref>m(); }",
            ),
        )
    }

    @Test
    fun `super finds the member of a mixin`() {
        assertEquals(
            listOf("String m"),
            found(
                "class B { int m() => 1; } mixin M { String m() => ''; } class C extends B with M { int m() => "
                + "2; void f() { super.<ref>m(); } }",
            ),
        )
    }

    @Test
    fun `super goes past a mixin without the member`() {
        assertEquals(
            listOf("int m"),
            found(
                "class B { int m() => 1; } mixin M {} class C extends B with M { String m() => ''; void f() { "
                + "super.<ref>m(); } }",
            ),
        )
    }

    @Test
    fun `super parameter of a named constructor`() {
        assertEquals(
            listOf("int? x"),
            found("class B { B(); B.named({int? x}); } class C extends B { C({super.<ref>x}) : super.named(); }"),
        )
    }

    @Test
    fun `super parameter with a mixin`() {
        assertEquals(
            listOf("int? key"),
            found("class B { B({int? key}); } mixin M {} class C extends B with M { C({super.<ref>key}); }"),
        )
    }

    @Test
    fun `this in an extension`() {
        assertEquals(
            listOf("void m"),
            found("class A { void m() {} } extension X on A { void f() { this.<ref>m(); } }"),
        )
    }

    @Test
    fun `type parameter without argument keeps its bound`() {
        assertEquals(
            listOf("void m"),
            found("class A { void m() {} } class B<T extends A> { T t; } void f(B b) { b.t.<ref>m(); }"),
        )
    }

    @Test
    fun `type parameter without argument lets the other value tell the type`() {
        assertEquals(
            listOf("void m"),
            found("class A { void m() {} } class B<T> { T t; } void f(B b, A a) { (b.t ?? a).<ref>m(); }"),
        )
    }

    @Test
    fun `typedef without argument lets the other value tell the type`() {
        assertEquals(
            listOf("void m"),
            found("class A { void m() {} } typedef L<T> = List<T>; void f(L xs, A a) { (xs.first ?? a).<ref>m(); }"),
        )
    }
}

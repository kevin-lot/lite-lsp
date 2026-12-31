package me.kevinlot.lite.dart

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class DartParserTest : DartTestCase() {
    @Test
    fun `alternatives with a guard in a switch`() {
        assertEmpty(errors(
            "int f(Object o, bool c) => switch (o) { A() || B() when c => 1, 1 || 2 when c => 3, C.a || C.b when c "
            + "=> 4, _ => 2 };",
        ))
        assertEmpty(errors(
            "void f(Object o, bool c) { switch (o) { case 1 || 2 when c: break; case C.a || C.b when c && !c: "
            + "break; } }",
        ))
        assertEmpty(errors(
            "void f(Object o, bool c) { if (o case 1 || 2 when c) {} }",
        ))
    }

    @Test
    fun `cascade from an index`() {
        assertEmpty(errors(
            "void f(List<A> l) { l..[0].x = 1..[1].y()..[2]![3].z..[4] = 5; }",
        ))
        assertEmpty(errors(
            "void f(List<A> l) => l..[0].x.add(1)..length;",
        ))
    }

    @Test
    fun `function type as a record field`() {
        assertEmpty(errors(
            "final cases = <({String given, (A, B) Function() build})>[]; (A, B) Function(int)? make; typedef P = "
            + "(int, int)? "
            + "Function();",
        ))
        assertEmpty(errors(
            "void f((A, B) Function() g, {required (A, B) Function()? h}) { final (a, b) = g(); (a, b) = h!(); }",
        ))
        assertEmpty(errors(
            "typedef R = (void Function() cb, int n);",
        ))
        assertEmpty(errors(
            "(int Function(int), String) pair() => throw 0;",
        ))
        assertEmpty(errors(
            "class A { final ({void Function()? onTap, String label}) x; final (void Function(),) y; A(this.x, "
            + "this.y); }",
        ))
        assertEmpty(errors(
            "void f() { (void Function(int) a, int b) r = (g, 1); final (bool Function(), int)? q = null; }",
        ))
        assertEmpty(errors(
            "final List<({String title, Widget Function(BuildContext) builder})> items = [];",
        ))
        assertEmpty(errors(
            "Future<(A, B Function(C)?)> load((int, String Function()) r, {required (A, void Function(B) on)? cb}) "
            + "async => throw 0;",
        ))
        assertEmpty(errors(
            "class A { (A Function<T>(T), int) get pair => throw 0; static const (int Function(), {String "
            + "Function()? name}) z = "
            + "(f, name: null); }",
        ))
        assertEmpty(errors(
            "typedef F = void Function((int, void Function()) r); void g() { for (final (a, b) in <(int, void "
            + "Function())>[]) {} }",
        ))
        assertEmpty(errors(
            "void g() { final ({VoidCallback? onTap, T Function<T>() make}) r; final (Function, Function()) s; }",
        ))
    }

    @Test
    fun `kinds`() {
        val file = myFixture.configureByText(
            "a.dart",
            "class A { int n = 0; void m(int p) {} A.make(); int get g => 1; }\nenum E { v }\ntypedef T = int;\n"
            + "void f() { var l = 1; }",
        )
        val provider = DartFindUsagesProvider()
        val kinds = listOf(
            "A",
            "n",
            "m",
            "p",
            "make",
            "g",
            "E",
            "v",
            "T",
            "f",
            "l",
        )
            .associateWith { provider.getType(named(file, it)) }
        assertEquals(
            mapOf(
                "A" to "class",
                "n" to "variable",
                "m" to "method",
                "p" to "parameter",
                "make" to "constructor",
                "g" to "getter",
                "E" to "enum",
                "v" to "enum value",
                "T" to "typedef",
                "f" to "function",
                "l" to "variable",
            ),
            kinds,
        )
    }

    /** Code that the grammar of the official plugin refused. */
    @Test
    fun `recent forms parse without error`() {
        listOf(
            "@A.b<int>.new(1) void f() {}",
            "@A<B, c.D>.named() class E {}",
            "class A { const factory A.b() = A.new; }",
            "class const A(final int x, {var String? y}) extends B with C { this : assert(x > 0); }",
            "enum E<T> { a<int>(1), b.named(2); const E(this.x); const E.named(this.x); final int x; }",
            "extension type A._(({int x}) _value,) { int get x => _value.x; }",
            "extension type const A<T extends Object>.of(T value) implements Object {}",
            "import 'a.dart' if (dart.library.io == 'true') 'b.dart' deferred as c show d, e hide f;",
            "void f() => g(a < b, c > (d));",
            "void f() { final A(:b, c: var d?) = e; (a, b) = (b, a); [a, ...final r] = l; }",
            "void f() { switch (a) { x: y: case 1: break; z: default: } }",
            "void f() { switch (a) {} switch (b) { case 1: case 2 when c: d(); default: } }",
            "void f(bool a) { a ? [b] : c; a ? b = c : d = e; a ? (b) : (c); var x = a ? {1} : <int>{}; }",
            "void f<T extends Object?>() { f<T>(); f<List<List<int>>>; g = h<int>; }",
            "void operator() { operator = 1; get = set; late(); var type = async; type.show; }",
        ).forEach { assertEmpty(it, errors(it)) }
    }

    @Test
    fun `record type of a required parameter`() {
        assertEmpty(errors(
            "void f({required (A, B) pair, required (A, void Function(B) on)? cb, required({int x}) named}) {}",
        ))
        assertEmpty(errors(
            "class X { X({required (A, B)? cb, required this.x}); void g(void required(int a), {required int "
            + "Function() h}) {} }",
        ))
    }

    @Test
    fun `sample parses without error`() {
        val file = myFixture.configureByText(
            "a.dart",
            """
                import 'package:shapes/shape.dart' as s show Shape;
                typedef Op = int Function(int a);
                enum Color { red, green; const Color(); }
                mixin Named on Object { String get label => 'x'; }
                sealed class Shape<T> extends Base with Named implements Comparable<T> {
                  final double side;
                  Shape(this.side, {required String name, int? size = 1}) : assert(side > 0);
                  factory Shape.of(double v) => throw v;
                  double scale<R>(R factor, [int n = 2]) { final x = side * n; return x; }
                }
                extension type Id(int value) implements int {}
                void main(List<String> args) async {
                  var list = <Shape>[];
                  final total = list.map((e) => e.side).first;
                  final (a, b) = (1, 2);
                  final label = switch (total) { > 1 => 'big', _ => 'small' };
                  if (total case final double d when d > 0) {}
                  final record = (x: 1, y: 2);
                  list..add(a)..add(b);
                }
                """
                .trimIndent(),
        )
        assertEmpty(PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java).map { it.errorDescription })
    }

    @Test
    fun `the code after an error keeps its declarations`() {
        val file = myFixture.configureByText(
            "a.dart",
            "class A { int a => ; void b( { } } class C { final x = ; int d; } void e() {}",
        )
        val names = PsiTreeUtil
            .findChildrenOfType(file, DartName::class.java)
            .map { it.text }
        assertTrue(
            "$names",
            names.containsAll(listOf(
                "A",
                "a",
                "b",
                "C",
                "x",
                "d",
                "e",
            )),
        )
        val string = myFixture.configureByText(
            "a.dart",
            "class A { void f() { g('${'$'}{a b }'); } int d = 1; } class E {}",
        )
        assertEquals(
            listOf("A", "E"),
            DartLibraries.topLevel(string as DartFile).keys.toList(),
        )
        val unclosed = myFixture.configureByText(
            "a.dart",
            "class A { int a = 1; final class B { }",
        )
        assertEquals(
            listOf("A", "B"),
            DartLibraries.topLevel(unclosed as DartFile).keys.toList(),
        )
    }

    private fun errors(code: String): List<String> {
        return PsiTreeUtil
            .findChildrenOfType(
                myFixture.configureByText("a.dart", code),
                PsiErrorElement::class.java,
            )
            .map { "${it.errorDescription} at ${it.textOffset}" }
    }
}

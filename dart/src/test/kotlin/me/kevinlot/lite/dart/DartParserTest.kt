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
        assertEmpty(
            errors("int f(Object o, bool c) => switch (o) { A() || B() when c => 1, 1 || 2 when c => 3, C.a || C.b when c => 4, _ => 2 };"),
        )
        assertEmpty(errors("void f(Object o, bool c) { switch (o) { case 1 || 2 when c: break; case C.a || C.b when c && !c: break; } }"))
        assertEmpty(errors("void f(Object o, bool c) { if (o case 1 || 2 when c) {} }"))
    }

    @Test
    fun `cascade from an index`() {
        assertEmpty(errors("void f(List<A> l) { l..[0].x = 1..[1].y()..[2]![3].z..[4] = 5; }"))
        assertEmpty(errors("void f(List<A> l) => l..[0].x.add(1)..length;"))
    }

    @Test
    fun `function type as a record field`() {
        assertEmpty(
            errors(
                "final cases = <({String given, (A, B) Function() build})>[]; (A, B) Function(int)? make; typedef P = (int, int)? "
                + "Function();",
            ),
        )
        assertEmpty(errors("void f((A, B) Function() g, {required (A, B) Function()? h}) { final (a, b) = g(); (a, b) = h!(); }"))
        assertEmpty(errors("typedef R = (void Function() cb, int n);"))
        assertEmpty(errors("(int Function(int), String) pair() => throw 0;"))
        assertEmpty(errors("class A { final ({void Function()? onTap, String label}) x; final (void Function(),) y; A(this.x, this.y); }"))
        assertEmpty(errors("void f() { (void Function(int) a, int b) r = (g, 1); final (bool Function(), int)? q = null; }"))
        assertEmpty(errors("final List<({String title, Widget Function(BuildContext) builder})> items = [];"))
        assertEmpty(
            errors(
                "Future<(A, B Function(C)?)> load((int, String Function()) r, {required (A, void Function(B) on)? cb}) async => throw 0;",
            ),
        )
        assertEmpty(
            errors(
                "class A { (A Function<T>(T), int) get pair => throw 0; static const (int Function(), {String Function()? name}) z = "
                + "(f, name: null); }",
            ),
        )
        assertEmpty(
            errors("typedef F = void Function((int, void Function()) r); void g() { for (final (a, b) in <(int, void Function())>[]) {} }"),
        )
        assertEmpty(errors("void g() { final ({VoidCallback? onTap, T Function<T>() make}) r; final (Function, Function()) s; }"))
    }

    @Test
    fun `kinds`() {
        val file = myFixture.configureByText(
            "a.dart",
            "class A { int n = 0; void m(int p) {} A.make(); int get g => 1; }\nenum E { v }\ntypedef T = int;\nvoid f() { var l = 1; }",
        )
        val provider = DartFindUsagesProvider()
        val kinds = listOf("A", "n", "m", "p", "make", "g", "E", "v", "T", "f", "l").associateWith { provider.getType(named(file, it)) }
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

    @Test
    fun `record type of a required parameter`() {
        assertEmpty(errors("void f({required (A, B) pair, required (A, void Function(B) on)? cb, required({int x}) named}) {}"))
        assertEmpty(
            errors("class X { X({required (A, B)? cb, required this.x}); void g(void required(int a), {required int Function() h}) {} }"),
        )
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

    private fun errors(code: String): List<String> {
        return PsiTreeUtil
            .findChildrenOfType(myFixture.configureByText("a.dart", code), PsiErrorElement::class.java)
            .map { "${it.errorDescription} at ${it.textOffset}" }
    }
}

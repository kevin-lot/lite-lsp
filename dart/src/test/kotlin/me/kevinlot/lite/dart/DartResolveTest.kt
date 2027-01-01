package me.kevinlot.lite.dart

import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Ctrl/Cmd+Click: what each reference resolves to. */
@RunWith(JUnit4::class)
class DartResolveTest : DartTestCase() {
    private val two = "class V {} class W {} extension OnV on V { void go() {} } extension OnW on W { void go() {} }"

    private val box = (
        "$a class B { A get a => A(); } class Box<T> { Box<R> map<R>(R convert(T item)) => throw 0; T get value => "
        + "throw 0; }"
    )

    /** The configuration is a file of the project: any JSON can be in it. */
    @Test
    fun `a package configuration with other values than texts names no package`() {
        val packages = """[1, {"name": {}, "rootUri": "../"}, {"name": "a", "rootUri": "file:a"}, {"name": "b", "rootUri": "file:%zz"}]"""
        val file = myFixture.addFileToProject("app/lib/main.dart", "")
        myFixture.addFileToProject(
            "app/.dart_tool/package_config.json",
            """{"packages": $packages, "flutterRoot": []}""",
        )
        assertEmpty(DartPackages.of(file).packages.keys)
    }

    @Test
    fun `a record field is no variable of a pattern`() {
        unresolved("void f(Object o) { if (o case ({int n}) r) { <ref>n; } }")
    }

    @Test
    fun `assignment has the type of its value`() {
        one("$v void f(V a, V? b) { (b = a).<ref>m(); }")
    }

    @Test
    fun `async block closure`() {
        typed(
            "$v T run<T>(T Function() body) => body(); void f(V a) async { (await run(() async { return a; "
            + "})).<ref>m(); }",
        )
    }

    @Test
    fun `async closure given to a generic function`() {
        typed(
            "$v Future<T> run<T>(Future<T> Function() body) => body(); void f(V a) async { (await run(() async => "
            + "a)).<ref>m(); }",
        )
    }

    @Test
    fun `async closure gives a future`() {
        typed("$v void f(V a) async { final g = () async => a; (await g()).<ref>m(); }")
    }

    @Test
    fun `async closure returning a future is not wrapped twice`() {
        typed("$v Future<V> load() => throw 0; void f() async { final g = () async => load(); (await g()).<ref>m(); }")
    }

    @Test
    fun `await`() {
        check(
            TestFile(
                "main.dart",
                "class A { void <def>m() {} } Future<A> load() => throw 0; void f() async { (await "
                + "load()).<ref>m(); }",
            ),
            *sdk,
        )
    }

    @Test
    fun `awaited variable`() {
        check(
            TestFile(
                "main.dart",
                "class A { void <def>m() {} } Future<A> load() => throw 0; void f() async { final a = await load(); "
                + "a.<ref>m(); }",
            ),
            *sdk,
        )
    }

    @Test
    fun `binary minus is not the unary one`() {
        assertEquals(
            listOf("int abs"),
            found("$v void f(V a) { (a - a).<ref>abs(); }".replace("<def>", "")),
        )
    }

    @Test
    fun `binary operator`() {
        one("$v void f(V a) { (a + a).<ref>m(); }")
    }

    @Test
    fun `bundle named like the class`() {
        assertEquals(
            listOf("lib/l10n/arb/casino/casino_en.arb:\"title\""),
            messages(
                TestFile(
                    "lib/main.dart",
                    "import 'l10n/casino/casino_localizations.dart';\nvoid f(CasinoLocalizations l) { l.<ref>title; "
                    + "}",
                ),
                TestFile("pubspec.yaml", "name: app\n"),
                TestFile(
                    "lib/l10n/casino/casino_localizations.dart",
                    "abstract class CasinoLocalizations { String get title; }",
                ),
                TestFile(
                    "lib/l10n/arb/casino/casino_en.arb",
                    "{ \"title\": \"Casino\" }",
                ),
                TestFile(
                    "lib/l10n/arb/sport/sport_en.arb",
                    "{ \"title\": \"Sport\" }",
                ),
                TestFile(
                    "lib/l10n/arb/other/en.arb",
                    "{ \"title\": \"Other\" }",
                ),
            ),
        )
    }

    @Test
    fun `bundle of another package than its class`() {
        assertEquals(
            listOf("app/lib/l10n/sport_en.arb:\"title\""),
            messages(
                TestFile(
                    "app/lib/main.dart",
                    "import '../../l10n/lib/sport_localizations.dart';\nvoid f(SportLocalizations l) { "
                    + "l.<ref>title; }",
                ),
                TestFile("app/pubspec.yaml", "name: app\n"),
                TestFile("l10n/pubspec.yaml", "name: l10n\n"),
                TestFile(
                    "l10n/lib/sport_localizations.dart",
                    "abstract class SportLocalizations { String get title; }\nclass SportLocalizationsEn extends "
                    + "SportLocalizations {}",
                ),
                TestFile(
                    "app/lib/l10n/sport_en.arb",
                    "{ \"title\": \"Sport\" }",
                ),
                TestFile(
                    "app/lib/l10n/casino_en.arb",
                    "{ \"title\": \"Casino\" }",
                ),
            ),
        )
    }

    @Test
    fun `bundles of another package are left out`() {
        assertEquals(
            listOf(
                "lib/l10n/app_en.arb:\"helloWorld\"",
                "lib/l10n/app_fr.arb:\"helloWorld\"",
            ),
            messages(
                TestFile(
                    "lib/main.dart",
                    "$use<ref>helloWorld; }",
                ),
                *bundles,
                TestFile("other/pubspec.yaml", "name: other\n"),
                TestFile("other/lib/l10n/app_en.arb", english),
            ),
        )
    }

    @Test
    fun `call of a function typed field`() {
        one("$a class W { final A Function(int) make; W(this.make); } void f(W w) { w.make(1).<ref>m(); }")
    }

    @Test
    fun `call of a function typed variable`() {
        one("$a void f(A Function() make) { make().<ref>m(); }")
    }

    @Test
    fun `call of a variable holding a closure`() {
        one("$a void f() { final make = () => A(); make().<ref>m(); }")
    }

    @Test
    fun `call of a written constructor`() {
        one("class A { <def>A(int x); } void f() { <ref>A(1); }")
    }

    @Test
    fun `call of a written factory`() {
        one("class A { A._(); factory <def>A() => A._(); } void f() { <ref>A(); }")
    }

    @Test
    fun `call without a written constructor leads to the class`() {
        one("class <def>A {} void f() { <ref>A(); }")
    }

    @Test
    fun `cascade`() {
        one("class A { void <def>m() {} } void f(A a) { a..<ref>m()..m(); }")
    }

    @Test
    fun `cast`() {
        one("class A { void <def>m() {} } void f(Object o) { (o as A).<ref>m(); }")
    }

    @Test
    fun `catch variables`() {
        one("void f() { try {} on Error catch (e, <def>st) { <ref>st; } }")
    }

    @Test
    fun `chained generic calls`() {
        one("$box void f(Box<B> b) { b.map((x) => x).map((y) => y.a).value.<ref>m(); }")
    }

    @Test
    fun `class in a type`() {
        one("class <def>A {} void f(<ref>A a) {}")
    }

    @Test
    fun `closure after another argument`() {
        one("$a void run(int n, void Function(A) g) {} void f() { run(1, (x) => x.<ref>m()); }")
    }

    @Test
    fun `closure assigned to a field`() {
        one("$a class W { void Function(A)? cb; void set() { cb = (x) => x.<ref>m(); } }")
    }

    @Test
    fun `closure assigned to a typed variable`() {
        one("$a void f() { void Function(A)? g; g = (x) => x.<ref>m(); }")
    }

    @Test
    fun `closure given by name`() {
        one("$a void each({required void Function(A) action}) {} void f() { each(action: (x) => x.<ref>m()); }")
    }

    @Test
    fun `closure given to a field`() {
        one("$a class W { final void Function(A) cb; W({required this.cb}); } void f() { W(cb: (x) => x.<ref>m()); }")
    }

    @Test
    fun `closure held by a typed variable`() {
        one("$a void f() { final void Function(A) g = (x) => x.<ref>m(); }")
    }

    @Test
    fun `closure in a typed list`() {
        one("$a void f() { final l = <void Function(A)>[(x) => x.<ref>m()]; }")
    }

    @Test
    fun `closure in a typed map`() {
        one("$a void f() { final l = <String, void Function(A)>{'k': (x) => x.<ref>m()}; }")
    }

    @Test
    fun `closure in parentheses`() {
        one("$a void each(void Function(A) action) {} void f() { each(((x) => x.<ref>m())); }")
    }

    @Test
    fun `closure of a ternary`() {
        one("$a void f(bool c) { final void Function(A) g = c ? (x) => x.<ref>m() : (x) {}; }")
    }

    @Test
    fun `closure of an unknown function has no members`() {
        unresolved("$a void f() { missing((x) => x.<ref>m()); }")
    }

    @Test
    fun `closure parameter`() {
        one("void f() { var g = (int <def>v) => <ref>v + 1; }")
    }

    @Test
    fun `closure parameter from a function type`() {
        one("$a void each(void Function(A) action) {} void f() { each((x) => x.<ref>m()); }")
    }

    @Test
    fun `closure parameter from a function typed parameter`() {
        one("$a void each(void action(A a)) {} void f() { each((x) => x.<ref>m()); }")
    }

    @Test
    fun `closure parameter from a generic typedef`() {
        one(
            "$a typedef Use<T> = void Function(T value); void each(Use<A> use) {} void f() { each((x) => "
            + "x.<ref>m()); }",
        )
    }

    @Test
    fun `closure parameter from a typedef`() {
        one("$a typedef Use = void Function(A a); void each(Use use) {} void f() { each((x) => x.<ref>m()); }")
    }

    @Test
    fun `closure parameter from an old typedef`() {
        one("$a typedef void Use(A a); void each(Use use) {} void f() { each((x) => x.<ref>m()); }")
    }

    @Test
    fun `closure parameter from the type argument of the receiver`() {
        one("$a class Box<T> { void each(void action(T item)) {} } void f(Box<A> b) { b.each((x) => x.<ref>m()); }")
    }

    @Test
    fun `closure returned by a closure has no members`() {
        unresolved("$a void f() { final g = () => (x) => x.<ref>m(); }")
    }

    @Test
    fun `closure returned by a function`() {
        one("$a void Function(A) make() => (x) => x.<ref>m();")
    }

    @Test
    fun `closure returned by a statement`() {
        one("$a void Function(A) make() { return (x) { x.<ref>m(); }; }")
    }

    @Test
    fun `closure returned by an async function`() {
        typed("$v Future<void Function(V)> make() async => (x) => x.<ref>m();")
    }

    @Test
    fun `closure with a block body`() {
        one("$a class Box<T> { void each(void action(T item)) {} } void f(Box<A> b) { b.each((x) { x.<ref>m(); }); }")
    }

    @Test
    fun `comparison is no operand`() {
        unresolved("$v void f(V a) { (a == a).<ref>m(); }")
    }

    @Test
    fun `const with a written constructor`() {
        one("class A { const <def>A(); } void f() { const <ref>A(); }")
    }

    @Test
    fun `constructed value keeps its type`() {
        one("class A { A(); void <def>m() {} } void f() { A().<ref>m(); }")
    }

    @Test
    fun `core class of a part`() {
        check(
            TestFile("main.dart", "<ref>String f() => '';"),
            *sdk.map { TestFile(
                it.path,
                it.text.replace("class String {", "class <def>String {"),
            ) }.toTypedArray(),
        )
    }

    @Test
    fun `core function`() {
        check(
            TestFile(
                "main.dart",
                "void f() { <ref>print(1); }",
            ),
            *sdk.map { TestFile(
                it.path,
                it.text.replace("void print(", "void <def>print("),
            ) }.toTypedArray(),
        )
    }

    @Test
    fun `cyclic hierarchy ends`() {
        unresolved("class A extends B {} class B extends A {} void f(A a) { a.<ref>m(); }")
    }

    @Test
    fun `dart import`() {
        check(
            TestFile(
                "main.dart",
                "import 'dart:async';\nvoid f(<ref>Timer t) {}",
            ),
            *sdk.map { TestFile(
                it.path,
                it.text.replace("class Timer", "class <def>Timer"),
            ) }.toTypedArray(),
        )
    }

    @Test
    fun `destructured field by its own name`() {
        one("$v void f((V, {V n}) r) { var (u, :n) = r; n.<ref>m(); }")
    }

    @Test
    fun `destructured literal`() {
        one("$v void f(V a) { final (p, q) = (1, a); q.<ref>m(); }")
    }

    @Test
    fun `destructured loop variable`() {
        typed("$v void f(List<(int, V)> xs) { for (final (k, w) in xs) { w.<ref>m(); } }")
    }

    @Test
    fun `destructured named field`() {
        one("$v void f((V, {V n}) r) { final (p, n: q) = r; q.<ref>m(); }")
    }

    @Test
    fun `destructured positional field`() {
        one("$v void f((V, {V n}) r) { final (p, n: q) = r; p.<ref>m(); }")
    }

    @Test
    fun `division is a double`() {
        assertEquals(
            listOf("double abs"),
            found("void f() { (1 / 2).<ref>abs(); }"),
        )
    }

    @Test
    fun `element of a for`() {
        typed("$v void f(List<V> xs) { final l = [for (final x in xs) x]; l.first.<ref>m(); }")
    }

    @Test
    fun `element of a list by index`() {
        typed("$v void f(List<V> xs) { xs[0].<ref>m(); }")
    }

    @Test
    fun `element of a list literal`() {
        check(
            TestFile(
                "main.dart",
                "class A { void <def>m() {} } void f() { var xs = [A()]; for (final x in xs) { x.<ref>m(); } }",
            ),
            *sdk,
        )
    }

    @Test
    fun `element of a typed list literal`() {
        check(
            TestFile(
                "main.dart",
                "class A { void <def>m() {} } void f() { var xs = <A>[]; xs.first.<ref>m(); }",
            ),
            *sdk,
        )
    }

    @Test
    fun `element of an else`() {
        typed("$v void f(V a, bool c) { final l = [if (c) null else a]; l.first.<ref>m(); }")
    }

    @Test
    fun `element of an if`() {
        typed("$v void f(V a, bool c) { final l = [if (c) a]; l.first.<ref>m(); }")
    }

    @Test
    fun `elements of a null aware spread after another element`() {
        typed("$v void f(List<V>? xs) { final l = [null, ...?xs]; l.first.<ref>m(); }")
    }

    @Test
    fun `elements of a spread`() {
        typed("$v void f(List<V> xs) { final l = [...xs]; l.first.<ref>m(); }")
    }

    @Test
    fun `entries of a map`() {
        typed("$v void f(Map<String, V> m) { for (final e in m.entries) { e.value.<ref>m(); } }")
    }

    @Test
    fun `enum index`() {
        check(
            TestFile(
                "main.dart",
                "enum Color { red } int f(Color c) => c.<ref>index;",
            ),
            *sdk.map { TestFile(
                it.path,
                it.text.replace("int get index;", "int get <def>index;"),
            ) }.toTypedArray(),
        )
    }

    @Test
    fun `enum member`() {
        one("enum Color { red; int get <def>code => 1; } int f(Color c) => c.<ref>code;")
    }

    @Test
    fun `enum value`() {
        one("enum Color { red, <def>green } void f() { Color.<ref>green; }")
    }

    @Test
    fun `explicit type arguments of a constructor`() {
        one("class A { void <def>m() {} } class Box<T> { T? value; } void f() { Box<A>().value.<ref>m(); }")
    }

    @Test
    fun `export`() {
        check(
            TestFile("src/shape.dart", "class <def>Shape {}"),
            TestFile(
                "shapes.dart",
                "export 'src/shape.dart';",
            ),
            TestFile(
                "main.dart",
                "import 'shapes.dart';\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `export chain`() {
        check(
            TestFile("a.dart", "class <def>Shape {}"),
            TestFile("b.dart", "export 'a.dart';"),
            TestFile(
                "c.dart",
                "export 'b.dart';\nexport 'c.dart';",
            ),
            TestFile(
                "main.dart",
                "import 'c.dart';\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `export with show`() {
        assertEmpty(targets(
            TestFile(
                "src/shape.dart",
                "class Shape {} class Hidden {}",
            ),
            TestFile(
                "shapes.dart",
                "export 'src/shape.dart' show Shape;",
            ),
            TestFile(
                "main.dart",
                "import 'shapes.dart';\nvoid f(<ref>Hidden s) {}",
            ),
        ))
    }

    @Test
    fun `extension chosen by its type`() {
        assertEquals(
            listOf("extension OnW on W"),
            owners("$two void f(W w) { w.<ref>go(); }"),
        )
    }

    @Test
    fun `extension method`() {
        one("class A {} extension Ext on A { void <def>twice() {} } void f(A a) { a.<ref>twice(); }")
    }

    @Test
    fun `extension name`() {
        one("class V {} extension <def>Ext on V { void go() {} } void f(V a) { <ref>Ext(a).go(); }")
    }

    @Test
    fun `extension name of an import`() {
        check(
            TestFile(
                "ext.dart",
                "extension <def>Ext on String {}",
            ),
            TestFile(
                "main.dart",
                "import 'ext.dart';\nvoid f(String s) { <ref>Ext(s); }",
            ),
        )
    }

    @Test
    fun `extension of an import`() {
        check(
            TestFile(
                "ext.dart",
                "extension Ext on String { void <def>shout() {} }",
            ),
            TestFile(
                "main.dart",
                "import 'ext.dart';\nvoid f(String s) { s.<ref>shout(); }",
            ),
        )
    }

    @Test
    fun `extension on a class wins over one on a type parameter`() {
        assertEquals(
            listOf("extension OnV on V"),
            owners(
                "class V {} extension Any<T> on T { void go() {} } extension OnV on V { void go() {} } void f(V v) "
                + "{ v.<ref>go(); }",
            ),
        )
    }

    @Test
    fun `extension on a generic type`() {
        typed("$v extension Firsts<T> on List<T> { T get one => this[0]; } void f(List<V> xs) { xs.one.<ref>m(); }")
    }

    @Test
    fun `extension on a supertype`() {
        assertEquals(
            listOf("extension OnV on V"),
            owners("$two class Sub extends V {} void f(Sub s) { s.<ref>go(); }"),
        )
    }

    @Test
    fun `extension on a type parameter`() {
        one("$v extension Any<T> on T { T get self => this; } void f(V a) { a.self.<ref>m(); }")
    }

    @Test
    fun `extension on an enum`() {
        one(
            "enum Color { red } extension Named on Color { String get <def>label => ''; } void f() { "
            + "Color.red.<ref>label; }",
        )
    }

    @Test
    fun `extension type called by its private constructor`() {
        one("extension type A.<def>_(int _value) { A() : this.<ref>_(1); }")
    }

    @Test
    fun `extension type member`() {
        one("extension type Id(int value) { int get <def>next => 1; } int f(Id id) => id.<ref>next;")
    }

    @Test
    fun `extension type read by its private field`() {
        one("extension type A._(({int x}) <def>_value) { int get x => <ref>_value.x; }")
    }

    @Test
    fun `extensions of an unknown receiver are all kept`() {
        assertEquals(
            2,
            owners("$two void f(dynamic d) { d.<ref>go(); }").size,
        )
    }

    @Test
    fun `extensions of another type are kept when none fits`() {
        assertEquals(
            2,
            owners("$two class X {} void f(X x) { x.<ref>go(); }").size,
        )
    }

    @Test
    fun `extensions on unrelated fitting types are all kept`() {
        assertEquals(
            2,
            owners(
                    "class I {} class J {} class V implements I, J {} extension OnI on I { void go() {} } extension "
                    + "OnJ on J { void "
                    + "go() {} } void f(V v) { v.<ref>go(); }",
                )
                .size,
        )
    }

    @Test
    fun `factory constructor`() {
        one("class A { A(); factory A.<def>make() => A(); } void f() { A.<ref>make(); }")
    }

    @Test
    fun `field formal parameter`() {
        one("class A { final int <def>n; A(this.<ref>n); }")
    }

    @Test
    fun `field formal parameter used in an initializer`() {
        one("class A { final int <def>n; final int m; A(this.n) : m = <ref>n; }")
    }

    @Test
    fun `field in an annotation of its class`() {
        one("@Index({#<ref>feed}) class A { int <def>feed = 0; }")
    }

    @Test
    fun `for in over a list`() {
        check(
            TestFile(
                "main.dart",
                "class A { void <def>m() {} } void f(List<A> xs) { for (var x in xs) { x.<ref>m(); } }",
            ),
            *sdk,
        )
    }

    @Test
    fun `for in over a mapped list`() {
        check(
            TestFile(
                "main.dart",
                "$a class B { A get a => A(); } void f(List<B> xs) { for (final x in xs.map((e) => e.a)) { "
                + "x.<ref>m(); } }",
            ),
            *sdk,
        )
    }

    @Test
    fun `for in variable`() {
        one("void f(List<int> xs) { for (final <def>x in xs) { <ref>x; } }")
    }

    @Test
    fun `for variable`() {
        one("void f() { for (var <def>i = 0; <ref>i < 3; i++) {} }")
    }

    @Test
    fun `for variable in the body`() {
        one("void f() { for (var <def>i = 0; i < 3; i++) { <ref>i; } }")
    }

    @Test
    fun `function typed parameter`() {
        one("int f(int <def>op(int x)) => <ref>op(1);")
    }

    @Test
    fun `generic field`() {
        one(
            "class A { void <def>m() {} } class Box<T> { T value; Box(this.value); } void f(Box<A> b) { "
            + "b.value.<ref>m(); }",
        )
    }

    @Test
    fun `generic method result`() {
        one(
            "class A { void <def>m() {} } class Box<T> { T get() => throw 0; } void f(Box<A> b) { b.get().<ref>m(); "
            + "}",
        )
    }

    @Test
    fun `generic supertype`() {
        one(
            "class A { void <def>m() {} } class Box<T> { T? value; } class ABox extends Box<A> {} void f(ABox b) { "
            + "b.value.<ref>m(); }",
        )
    }

    @Test
    fun `getter`() {
        one("class A { int get <def>size => 1; } int f(A a) => a.<ref>size;")
    }

    @Test
    fun `hidden name`() {
        assertEmpty(targets(
            TestFile("shape.dart", "class Shape {}"),
            TestFile(
                "main.dart",
                "import 'shape.dart' hide Shape;\nvoid f(<ref>Shape s) {}",
            ),
        ))
    }

    @Test
    fun `if case pattern`() {
        one("void f(Object o) { if (o case final String <def>s) { <ref>s; } }")
    }

    @Test
    fun `implicit this field`() {
        one("class A { int <def>n = 0; void m() { <ref>n++; } }")
    }

    @Test
    fun `import`() {
        check(
            TestFile("lib/shape.dart", "class <def>Shape {}"),
            TestFile(
                "lib/main.dart",
                "import 'shape.dart';\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `import in another folder`() {
        check(
            TestFile(
                "lib/src/shape.dart",
                "class <def>Shape {}",
            ),
            TestFile(
                "lib/main.dart",
                "import 'src/shape.dart';\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `import prefix`() {
        check(
            TestFile("shape.dart", "class <def>Shape {}"),
            TestFile(
                "main.dart",
                "import 'shape.dart' as s;\nvoid f(s.<ref>Shape x) {}",
            ),
        )
    }

    @Test
    fun `import prefix itself`() {
        one("import 'shape.dart' as <def>s;\nvoid f(<ref>s.Shape x) {}")
    }

    @Test
    fun `import seen from a part`() {
        check(
            TestFile("shape.dart", "class <def>Shape {}"),
            TestFile(
                "main.dart",
                "import 'shape.dart';\npart 'part.dart';",
            ),
            TestFile(
                "part.dart",
                "part of 'main.dart';\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `import uri`() {
        val targets = targets(
            TestFile("lib/shape.dart", "class Shape {}"),
            TestFile(
                "lib/main.dart",
                "import '<ref>shape.dart';",
            ),
        )
        assertEquals(
            listOf("shape.dart"),
            targets.map { (it as PsiFile).name },
        )
    }

    @Test
    fun `index in a cascade`() {
        one("$v void f(V a) { a..[0].<ref>m(); }")
    }

    @Test
    fun `index operator`() {
        one("$v void f(V a) { a[0].<ref>m(); }")
    }

    @Test
    fun `inherited generic member`() {
        check(
            TestFile(
                "main.dart",
                "class A { void <def>m() {} } void f(List<A> xs) { xs.first.<ref>m(); }",
            ),
            *sdk,
        )
    }

    @Test
    fun `inherited member`() {
        one("class B { void <def>m() {} } class A extends B { void n() { <ref>m(); } }")
    }

    @Test
    fun `list concatenation`() {
        typed("$v void f(List<V> xs) { (xs + xs).first.<ref>m(); }")
    }

    @Test
    fun `list pattern`() {
        typed("$v void f(List<V> xs) { if (xs case [var h, ...]) { h.<ref>m(); } }")
    }

    @Test
    fun `local function`() {
        one("void f() { <ref>g(); void <def>g() {} }")
    }

    @Test
    fun `local variable`() {
        one("void f() { var <def>x = 1; print(<ref>x); }")
    }

    @Test
    fun `long string template`() {
        one("void f(String <def>s) { print(\"n \${<ref>s.length}\"); }")
    }

    @Test
    fun `map built with a for`() {
        typed("$v void f(List<V> xs) { final m = {for (final x in xs) 'k': x}; m['k'].<ref>m(); }")
    }

    @Test
    fun `map built with a spread`() {
        typed("$v void f(Map<String, V> o) { final m = {...o}; m['k'].<ref>m(); }")
    }

    @Test
    fun `map built with an if`() {
        typed("$v void f(V a, bool c) { final m = {if (c) 'k': a}; m['k'].<ref>m(); }")
    }

    @Test
    fun `map literal`() {
        typed("$v void f(V a) { final m = {'k': a}; m['k'].<ref>m(); }")
    }

    @Test
    fun `map of a list`() {
        check(
            TestFile(
                "main.dart",
                "$a void f(List<A> xs) { xs.map((e) => e.<ref>m()); }",
            ),
            *sdk,
        )
    }

    @Test
    fun `map pattern`() {
        typed("$v void f(Map<String, V> m) { if (m case {'k': final w}) { w.<ref>m(); } }")
    }

    @Test
    fun `map then first`() {
        check(
            TestFile(
                "main.dart",
                "$a class B { A get a => A(); } void f(List<B> xs) { xs.map((e) => e.a).first.<ref>m(); }",
            ),
            *sdk,
        )
    }

    @Test
    fun `member of a call result`() {
        one("class A { void <def>m() {} } A make() => A(); void f() { make().<ref>m(); }")
    }

    @Test
    fun `member of a const value`() {
        one("class A { const A(); void <def>m() {} } void f() { final a = const A(); a.<ref>m(); }")
    }

    @Test
    fun `member of a constructed value`() {
        one("class A { void <def>m() {} } void f() { var a = A(); a.<ref>m(); }")
    }

    @Test
    fun `member of a core type`() {
        check(
            TestFile(
                "main.dart",
                "int f(String s) => s.<ref>length;",
            ),
            *sdk.map { TestFile(
                it.path,
                it.text.replace(
                    "int get length => 0",
                    "int get <def>length => 0",
                ),
            ) }.toTypedArray(),
        )
    }

    @Test
    fun `member of a declared type`() {
        one("class A { void <def>m() {} } void f(A a) { a.<ref>m(); }")
    }

    @Test
    fun `member of a method result`() {
        one("class A { void <def>m() {} } class B { A next() => A(); } void f(B b) { b.next().<ref>m(); }")
    }

    @Test
    fun `member of a mixin`() {
        one("mixin M { void <def>m() {} } class A with M {} void f(A a) { a.<ref>m(); }")
    }

    @Test
    fun `member of a named constructor value`() {
        one("class A { A.empty(); void <def>m() {} } void f() { final a = A.empty(); a.<ref>m(); }")
    }

    @Test
    fun `member of a named extension`() {
        one(
            "class V {} extension Ext on V { void <def>go() {} } extension Other on V { void go() {} } void f(V a) "
            + "{ Ext(a).<ref>go(); }",
        )
    }

    @Test
    fun `member of a nullable type`() {
        one("class A { void <def>m() {} } void f(A? a) { a?.<ref>m(); }")
    }

    @Test
    fun `member of a string literal`() {
        check(
            TestFile(
                "main.dart",
                "void f() { 'a'.<ref>trim(); }",
            ),
            *sdk.map { TestFile(
                it.path,
                it.text.replace("String trim()", "String <def>trim()"),
            ) }.toTypedArray(),
        )
    }

    @Test
    fun `member of a variable typed by another`() {
        one("class A { void <def>m() {} } void f(A a) { var b = a; var c = b; c.<ref>m(); }")
    }

    @Test
    fun `member of an interface`() {
        one("abstract class I { void <def>m(); } abstract class A implements I {} void f(A a) { a.<ref>m(); }")
    }

    @Test
    fun `member of another class is no message`() {
        assertEquals(
            listOf("lib/main.dart:helloWorld"),
            messages(
                TestFile(
                    "lib/main.dart",
                    "class Other { String get helloWorld => ''; } void f(Other o) { o.<ref>helloWorld; }",
                ),
                *bundles,
            ),
        )
    }

    @Test
    fun `member of the on type of a mixin`() {
        one("class B { void <def>m() {} } mixin M on B { void n() { <ref>m(); } }")
    }

    @Test
    fun `member that is no message`() {
        assertEquals(
            listOf("lib/l10n/app_localizations.dart:locale"),
            messages(
                TestFile("lib/main.dart", "$use<ref>locale; }"),
                *bundles,
            ),
        )
    }

    @Test
    fun `member through a field`() {
        one("class A { void <def>m() {} } class B { final A a = A(); } void f(B b) { b.a.<ref>m(); }")
    }

    @Test
    fun `member through a getter`() {
        one("class A { void <def>m() {} } class B { A get a => A(); } void f(B b) { b.a.<ref>m(); }")
    }

    @Test
    fun `member through a prefix`() {
        check(
            TestFile(
                "shape.dart",
                "class Shape { static int <def>count = 0; }",
            ),
            TestFile(
                "main.dart",
                "import 'shape.dart' as s;\nvoid f() { s.Shape.<ref>count; }",
            ),
        )
    }

    @Test
    fun `member used in an extension`() {
        one("class A { int <def>n = 0; } extension Ext on A { int twice() => <ref>n * 2; }")
    }

    @Test
    fun `message beside an array and a brace in a text`() {
        assertEquals(
            listOf("app_en.arb:\"title\""),
            messages(
                TestFile(
                    "main.dart",
                    "void f(dynamic context) { context.l10n.<ref>title; }",
                ),
                TestFile(
                    "app_en.arb",
                    "{ \"list\": [{ \"title\": 1 }], \"quote\": \"a \\\" { b\", \"title\": \"Home\", \"@title\": {} "
                    + "}",
                ),
            ),
        )
    }

    @Test
    fun `message keeps the type of its getter`() {
        assertEquals(
            listOf("String trim"),
            found("$generated void f(Object c) { AppLocalizations.of(c).helloWorld.<ref>trim(); }"),
        )
    }

    @Test
    fun `message of every locale`() {
        assertEquals(
            listOf(
                "lib/l10n/app_en.arb:\"helloWorld\"",
                "lib/l10n/app_fr.arb:\"helloWorld\"",
            ),
            messages(
                TestFile(
                    "lib/main.dart",
                    "$use<ref>helloWorld; }",
                ),
                *bundles,
            ),
        )
    }

    @Test
    fun `message whose key is written another way`() {
        assertEquals(
            listOf(
                "lib/l10n/app_en.arb:\"Button_Cancel\"",
                "lib/l10n/app_fr.arb:\"Button_Cancel\"",
            ),
            messages(
                TestFile(
                    "lib/main.dart",
                    "$use<ref>buttonCancel; }",
                ),
                *bundles,
            ),
        )
    }

    @Test
    fun `message with placeholders`() {
        assertEquals(
            listOf("lib/l10n/app_en.arb:\"greeting\""),
            messages(
                TestFile(
                    "lib/main.dart",
                    "$use<ref>greeting('x'); }",
                ),
                *bundles,
            ),
        )
    }

    @Test
    fun `message without the generated class`() {
        assertEquals(
            listOf(
                "lib/l10n/app_en.arb:\"helloWorld\"",
                "lib/l10n/app_fr.arb:\"helloWorld\"",
            ),
            messages(
                TestFile(
                    "lib/main.dart",
                    "void f(dynamic context) { context.l10n.<ref>helloWorld; }",
                ),
                *bundles,
            ),
        )
    }

    @Test
    fun `method of the class`() {
        one("class A { void <def>m() {} void n() { <ref>m(); } }")
    }

    @Test
    fun `mixin application`() {
        one("mixin M { void <def>m() {} } class B {} class A = B with M; void f(A a) { a.<ref>m(); }")
    }

    @Test
    fun `most specific extension`() {
        assertEquals(
            listOf("extension OnSub on Sub"),
            owners(
                "class V {} class Sub extends V {} extension OnV on V { void go() {} } extension OnSub on Sub { "
                + "void go() {} } void "
                + "f(Sub s) { s.<ref>go(); }",
            ),
        )
    }

    @Test
    fun `name not shown`() {
        assertEmpty(targets(
            TestFile(
                "shape.dart",
                "class Shape {} class Other {}",
            ),
            TestFile(
                "main.dart",
                "import 'shape.dart' show Shape;\nvoid f(<ref>Other s) {}",
            ),
        ))
    }

    @Test
    fun `name of a show list`() {
        check(
            TestFile("shape.dart", "class <def>Shape {}"),
            TestFile(
                "main.dart",
                "import 'shape.dart' show <ref>Shape;",
            ),
        )
    }

    @Test
    fun `name of the library from a part`() {
        check(
            TestFile(
                "main.dart",
                "part 'part.dart';\nclass <def>Shape {}",
            ),
            TestFile(
                "part.dart",
                "part of 'main.dart';\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `named argument after const`() {
        one("class A { const A({int <def>size = 0}); } void f() { const A(<ref>size: 1); }")
    }

    @Test
    fun `named argument of a constructor`() {
        one("class A { A({int <def>size = 0}); } void f() { A(<ref>size: 1); }")
    }

    @Test
    fun `named argument of a function`() {
        one("void g({int <def>size = 0}) {} void f() { g(<ref>size: 1); }")
    }

    @Test
    fun `named argument of a method`() {
        one("class A { void g({int <def>size = 0}) {} } void f(A a) { a.g(<ref>size: 1); }")
    }

    @Test
    fun `named argument of a named constructor`() {
        one("class A { A.of({int <def>size = 0}); } void f() { A.of(<ref>size: 1); }")
    }

    @Test
    fun `named argument of a redirection`() {
        one("class A { A({int <def>size = 0}); A.one() : this(<ref>size: 1); }")
    }

    @Test
    fun `named argument of a super call`() {
        one("class B { B({int <def>size = 0}); } class A extends B { A() : super(<ref>size: 1); }")
    }

    @Test
    fun `named argument of an annotation`() {
        one("class Tag { const Tag({String <def>label = ''}); } @Tag(<ref>label: 'x') void f() {}")
    }

    @Test
    fun `named argument that is a field`() {
        one("class A { final int <def>size; A({required this.size}); } void f() { A(<ref>size: 1); }")
    }

    @Test
    fun `named constructor`() {
        one("class A { A.<def>empty(); } void f() { A.<ref>empty(); }")
    }

    @Test
    fun `named constructor after new`() {
        one("class A { A.<def>empty(); } void f() { new A.<ref>empty(); }")
    }

    @Test
    fun `named constructor call keeps the class`() {
        one("class <def>A { A(); A.named(); } void f() { <ref>A.named(); }")
    }

    @Test
    fun `named field of a record literal`() {
        one("$v void f(V a) { final r = (1, n: a); r.n.<ref>m(); }")
    }

    @Test
    fun `named generic extension`() {
        typed(
            "$v extension Firsts<T> on List<T> { T get one => this[0]; } void f(List<V> xs) { "
            + "Firsts(xs).one.<ref>m(); }",
        )
    }

    @Test
    fun `named parameter`() {
        one("int f({required int <def>a}) => <ref>a;")
    }

    @Test
    fun `named record field`() {
        one("$v void f((V, {V n}) r) { r.n.<ref>m(); }")
    }

    @Test
    fun `nearest declaration`() {
        one("void f() { var x = 1; { var <def>x = 2; <ref>x; } }")
    }

    @Test
    fun `nested patterns`() {
        one("$v void f(((int, V), int) r) { final ((a, b), c) = r; b.<ref>m(); }")
    }

    @Test
    fun `new with a written constructor`() {
        one("class A { <def>A(); } void f() { new <ref>A(); }")
    }

    @Test
    fun `null assertion`() {
        one("class A { void <def>m() {} } void f(A? a) { a!.<ref>m(); }")
    }

    @Test
    fun `nullable record`() {
        one("$v void f((V, V)? r) { r?.${'$'}1.<ref>m(); }")
    }

    @Test
    fun `object member`() {
        check(
            TestFile(
                "main.dart",
                "class A {} void f(A a) { a.<ref>toString(); }",
            ),
            *sdk.map { TestFile(
                it.path,
                it.text.replace(
                    "String toString()",
                    "String <def>toString()",
                ),
            ) }.toTypedArray(),
        )
    }

    @Test
    fun `object pattern field`() {
        one("$v $c void f(Object o) { switch (o) { case C(v: var w): w.<ref>m(); } }")
    }

    @Test
    fun `object pattern field by its own name`() {
        one("$v $c void f(Object o) { switch (o) { case C(:final v): v.<ref>m(); } }")
    }

    @Test
    fun `object pattern in a switch expression`() {
        one("$v $c int f(Object o) => switch (o) { C(:final v) => v.<ref>m(), _ => 0 };")
    }

    @Test
    fun `object pattern label`() {
        one(
            "class V {} class C { final V <def>v; C(this.v); } void f(Object o) { switch (o) { case C(<ref>v: var "
            + "w): break; } }",
        )
    }

    @Test
    fun `object pattern takes the type arguments of the value`() {
        typed("$v void f(Map<String, V> m) { for (final MapEntry(:key, :value) in m.entries) { value.<ref>m(); } }")
    }

    @Test
    fun `operator in an initializer`() {
        one("$v void f(V a) { final b = a + a; b.<ref>m(); }")
    }

    @Test
    fun `optional positional parameter`() {
        one("int f([int <def>a = 1]) => <ref>a;")
    }

    @Test
    fun `own member hides the inherited one`() {
        one("class B { void m() {} } class A extends B { void <def>m() {} void n() { <ref>m(); } }")
    }

    @Test
    fun `package import far below the package`() {
        check(
            TestFile("pubspec.yaml", "name: app\n"),
            TestFile("lib/shape.dart", "class <def>Shape {}"),
            TestFile(
                "test/a/b/c/d/e/f/g/h/i/j/k/l/m/shape_test.dart",
                "import 'package:app/shape.dart';\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `package import in a copy of the package`() {
        check(
            TestFile("app/pubspec.yaml", "name: app\n"),
            TestFile("app/lib/shape.dart", "class Shape {}"),
            TestFile(
                "app/copies/one/pubspec.yaml",
                "name: app\n",
            ),
            TestFile(
                "app/copies/one/lib/shape.dart",
                "class <def>Shape {}",
            ),
            TestFile(
                "app/copies/one/test/shape_test.dart",
                "import 'package:app/shape.dart';\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `package import of a dependency`() {
        check(
            TestFile(
                "packages/shapes/lib/shapes.dart",
                "class <def>Shape {}",
            ),
            TestFile(
                "lib/main.dart",
                "import 'package:shapes/shapes.dart';\nvoid f(<ref>Shape s) {}",
            ),
            *sdk,
        )
    }

    @Test
    fun `package import of the project`() {
        check(
            TestFile("pubspec.yaml", "name: app\n"),
            TestFile(
                "lib/src/shape.dart",
                "class <def>Shape {}",
            ),
            TestFile(
                "test/shape_test.dart",
                "import 'package:app/src/shape.dart';\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `package uri`() {
        val targets = targets(
            TestFile(
                "packages/shapes/lib/shapes.dart",
                "class Shape {}",
            ),
            TestFile(
                "lib/main.dart",
                "import '<ref>package:shapes/shapes.dart';",
            ),
            *sdk,
        )
        assertEquals(
            listOf("shapes.dart"),
            targets.map { (it as PsiFile).name },
        )
    }

    @Test
    fun `package without an sdk of its own keeps the one of the project`() {
        check(
            TestFile(
                "packages/shapes/.dart_tool/package_config.json",
                """{"configVersion": 2, "packages": []}""",
            ),
            TestFile(
                "packages/shapes/lib/shapes.dart",
                "String label() => '';",
            ),
            TestFile(
                "lib/main.dart",
                "import 'package:shapes/shapes.dart';\nint f() => label().<ref>length;",
            ),
            *sdk.map { TestFile(
                it.path,
                it.text.replace(
                    "int get length => 0",
                    "int get <def>length => 0",
                ),
            ) }.toTypedArray(),
        )
    }

    @Test
    fun `parameter`() {
        one("int f(int <def>a) => <ref>a;")
    }

    @Test
    fun `part`() {
        check(
            TestFile(
                "src/part.dart",
                "part of '../main.dart';\nclass <def>Shape {}",
            ),
            TestFile(
                "main.dart",
                "part 'src/part.dart';\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `part of a named library`() {
        check(
            TestFile(
                "main.dart",
                "library app;\npart 'part.dart';\nclass <def>Shape {}",
            ),
            TestFile(
                "part.dart",
                "part of app;\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `pattern after a cast`() {
        one("$v $c void f(Object o) { if (o case (C(:final v) || C(:final v))) { v.<ref>m(); } }")
    }

    @Test
    fun `positional record field`() {
        one("$v void f((V, {V n}) r) { r.${'$'}1.<ref>m(); }")
    }

    /** The search of the prefix must not need the supertype that it is in: its empty result stayed in the cache. */
    @Test
    fun `prefix in a supertype`() {
        myFixture.addFileToProject("lib.dart", "class B { void m() {} }")
        val file = myFixture.configureByText(
            "main.dart",
            "import 'lib.dart' as p;\nclass A extends p.B { void f() { m(); } }",
        )
        val names = PsiTreeUtil
            .findChildrenOfType(file, DartRef::class.java)
            .filter { it.isName && DartResolver.resolve(it).isNotEmpty() }
            .map { it.text }
        assertEquals(listOf("p", "B", "m"), names)
    }

    @Test
    fun `prefixed name needs its prefix`() {
        assertEmpty(targets(
            TestFile("shape.dart", "class Shape {}"),
            TestFile(
                "main.dart",
                "import 'shape.dart' as s;\nvoid f(<ref>Shape x) {}",
            ),
        ))
    }

    @Test
    fun `private name is not imported`() {
        assertEmpty(targets(
            TestFile("shape.dart", "class _Shape {}"),
            TestFile(
                "main.dart",
                "import 'shape.dart';\nvoid f(<ref>_Shape s) {}",
            ),
        ))
    }

    @Test
    fun `private name of the library in a part`() {
        check(
            TestFile(
                "main.dart",
                "part 'part.dart';\nclass <def>_Shape {}",
            ),
            TestFile(
                "part.dart",
                "part of 'main.dart';\nvoid f(<ref>_Shape s) {}",
            ),
        )
    }

    @Test
    fun `record behind a typedef`() {
        one("$v typedef P = (V, V); void f(P p) { p.${'$'}1.<ref>m(); }")
    }

    @Test
    fun `record destructuring`() {
        one("void f() { final (a, <def>b) = (1, 2); <ref>b; }")
    }

    @Test
    fun `record field name`() {
        one("class V {} void f((V, {V <def>n}) r) { r.<ref>n; }")
    }

    @Test
    fun `record literal`() {
        one("$v void f(V a) { final r = (1, a, n: a); r.${'$'}2.<ref>m(); }")
    }

    @Test
    fun `record literal field name`() {
        one("void f() { final r = (1, <def>n: 2); r.<ref>n; }")
    }

    @Test
    fun `record literal label alone names nothing else`() {
        myFixture.configureByText(
            "main.dart",
            "void f() { final r = (n: 1); }",
        )
        assertNull(myFixture.file.findReferenceAt(myFixture.file.text.indexOf("n: 1"))?.resolve())
    }

    @Test
    fun `record literal label behind a typedef`() {
        one("class V {} typedef P = ({V <def>n, int m}); P make(V a) => (<ref>n: a, m: 1);")
    }

    @Test
    fun `record literal label of a named argument`() {
        one("class V {} void take({({V <def>n})? r}) {} void f(V a) { take(r: (<ref>n: a)); }")
    }

    @Test
    fun `record literal label of a result`() {
        one("class V {} ({V <def>n}) make(V a) => (<ref>n: a);")
    }

    @Test
    fun `record literal label of a returned value`() {
        one("class V {} ({V <def>n}) make(V a) { return (<ref>n: a); }")
    }

    @Test
    fun `record literal label of a typed variable`() {
        one("$shape void f(V a) { final ({V <def>n}) r = (<ref>n: a); }")
    }

    @Test
    fun `record literal label of an argument`() {
        one("class V {} void take(int i, ({V <def>n}) r) {} void f(V a) { take(1, (<ref>n: a)); }")
    }

    @Test
    fun `record literal label of an assignment`() {
        one("class V {} void f(V a, ({V <def>n}) r) { r = (<ref>n: a); }")
    }

    @Test
    fun `record literal label of an async result`() {
        one("class V {} Future<({V <def>n})> make(V a) async => (<ref>n: a);")
    }

    @Test
    fun `record pattern label`() {
        one("class V {} void f((V, {V <def>n}) r) { if (r case (_, <ref>n: final y)) {} }")
    }

    @Test
    fun `record pattern of a case`() {
        one("$v void f((V, {V n}) r) { if (r case (_, n: final y)) { y.<ref>m(); } }")
    }

    @Test
    fun `record result`() {
        one("$v (int, V) pair() => throw 0; void f() { pair().${'$'}2.<ref>m(); }")
    }

    @Test
    fun `record with a type parameter`() {
        one("$v class Box<T> { (T, int) get both => throw 0; } void f(Box<V> b) { b.both.${'$'}1.<ref>m(); }")
    }

    @Test
    fun `second cascade section`() {
        one("class A { void m() {} void <def>n() {} } void f() { A()..m()..<ref>n(); }")
    }

    @Test
    fun `second closure parameter`() {
        one("$a void two(void Function(int, A) g) {} void f() { two((i, x) => x.<ref>m()); }")
    }

    @Test
    fun `second variable of a list`() {
        one("void f() { int a = 1, <def>b = 2; <ref>b; }")
    }

    @Test
    fun `set built with a for`() {
        typed("$v void f(List<V> xs) { final s = {for (final x in xs) x}; s.first.<ref>m(); }")
    }

    @Test
    fun `set literal`() {
        typed("$v void f(V a) { final s = {a}; s.first.<ref>m(); }")
    }

    @Test
    fun `setter and getter share a name`() {
        assertEquals(
            2,
            targets(TestFile(
                "main.dart",
                "class A { int get v => 1; set v(int x) {} } void f(A a) { a.<ref>v = 2; }",
            )).size,
        )
    }

    @Test
    fun `setter of the class and getter of its parent`() {
        one(
            "class A { void <def>m() {} } abstract class B { A get v; } abstract class C extends B { set v(A x); } "
            + "void f(C c) { "
            + "c.v.<ref>m(); }",
        )
    }

    @Test
    fun `shift is declared by int`() {
        assertEquals(
            listOf("int abs"),
            found("void f() { (1 << 2).<ref>abs(); }"),
        )
    }

    @Test
    fun `short string template`() {
        one("void f() { var <def>x = 1; print('v \$<ref>x'); }")
    }

    @Test
    fun `show`() {
        check(
            TestFile(
                "shape.dart",
                "class <def>Shape {} class Other {}",
            ),
            TestFile(
                "main.dart",
                "import 'shape.dart' show Shape;\nvoid f(<ref>Shape s) {}",
            ),
        )
    }

    @Test
    fun `spread inside an if`() {
        typed("$v void f(List<V> xs, bool c) { final l = [if (c) ...xs]; l.first.<ref>m(); }")
    }

    @Test
    fun `static member`() {
        one("class A { static int <def>count = 0; } void f() { A.<ref>count; }")
    }

    @Test
    fun `static member of an extension`() {
        one("class V {} extension Ext on V { static int <def>count = 0; } void f() { Ext.<ref>count; }")
    }

    @Test
    fun `string concatenation`() {
        assertEquals(
            listOf("String trim"),
            found("void f(String s) { (s + 'x').<ref>trim(); }"),
        )
    }

    @Test
    fun `sum of ints is an int`() {
        assertEquals(
            listOf("int abs"),
            found("void f() { (1 + 2).<ref>abs(); }"),
        )
    }

    @Test
    fun `sum with a double is a double`() {
        assertEquals(
            listOf("double abs"),
            found("void f() { (1 + 2.0).<ref>abs(); }"),
        )
    }

    @Test
    fun `super member`() {
        one("class B { void <def>m() {} } class A extends B { void m() { super.<ref>m(); } }")
    }

    @Test
    fun `super parameter`() {
        one("class B { B({int <def>size = 0}); } class A extends B { A({super.<ref>size}); }")
    }

    @Test
    fun `switch case pattern`() {
        one("void f(Object o) { switch (o) { case int <def>n when <ref>n > 1: break; } }")
    }

    @Test
    fun `switch case pattern in the body`() {
        one("void f(Object o) { switch (o) { case final int <def>n: print(<ref>n); } }")
    }

    @Test
    fun `switch expression`() {
        one("$v void f(V a, int n) { final x = switch (n) { 1 => a, _ => a }; x.<ref>m(); }")
    }

    @Test
    fun `then of a future`() {
        check(
            TestFile(
                "main.dart",
                "$a Future<A> load() => throw 0; void f() { load().then((v) => v.<ref>m()); }",
            ),
            *sdk,
        )
    }

    @Test
    fun `this field`() {
        one("class A { int <def>n = 0; void m() { this.<ref>n++; } }")
    }

    @Test
    fun `this in a method`() {
        one("class A { void <def>m() {} A self() => this; void n() { self().<ref>m(); } }")
    }

    @Test
    fun `top level function`() {
        one("void <def>g() {} void f() { <ref>g(); }")
    }

    @Test
    fun `top level variable`() {
        one("int <def>total = 0; void f() { <ref>total++; }")
    }

    @Test
    fun `type of a variable leads to the class`() {
        one("class <def>A { A(); } void f(<ref>A a) {}")
    }

    @Test
    fun `type of the second value of a condition`() {
        typed("$v void f(bool b) { (b ? null : V()).<ref>m(); }")
    }

    @Test
    fun `type of the value in place of null`() {
        typed("$v void f() { (null ?? V()).<ref>m(); }")
    }

    @Test
    fun `type parameter from a named argument`() {
        one("$a T same<T>({required T v}) => v; void f() { same(v: A()).<ref>m(); }")
    }

    @Test
    fun `type parameter from an argument`() {
        one("$a T same<T>(T v) => v; void f() { same(A()).<ref>m(); }")
    }

    @Test
    fun `type parameter from the return of a block`() {
        one("$box void f(Box<B> b) { b.map((x) { return x.a; }).value.<ref>m(); }")
    }

    @Test
    fun `type parameter from what a closure returns`() {
        one("$box void f(Box<B> b) { b.map((x) => x.a).value.<ref>m(); }")
    }

    @Test
    fun `type parameter inside a type`() {
        one("$a class Box<T> { T? value; } T open<T>(Box<T> b) => throw 0; void f(Box<A> b) { open(b).<ref>m(); }")
    }

    @Test
    fun `type parameter of a class`() {
        one("class Box<<def>T> { <ref>T? value; }")
    }

    @Test
    fun `type parameter of a constructed variable`() {
        one("$a class Box<T> { final T value; Box(this.value); } void f() { final b = Box(A()); b.value.<ref>m(); }")
    }

    @Test
    fun `type parameter of a constructor`() {
        one("$a class Box<T> { final T value; Box(this.value); } void f() { Box(A()).value.<ref>m(); }")
    }

    @Test
    fun `type parameter of a function`() {
        one("T f<<def>T>(<ref>T x) => x;")
    }

    @Test
    fun `type parameter of a named constructor`() {
        one("$a class Box<T> { T? value; Box.of(T v); } void f() { Box.of(A()).value.<ref>m(); }")
    }

    @Test
    fun `type parameter through a supertype`() {
        check(
            TestFile(
                "main.dart",
                "$a T head<T>(Iterable<T> xs) => throw 0; void f(List<A> xs) { head(xs).<ref>m(); }",
            ),
            *sdk,
        )
    }

    @Test
    fun `typed local`() {
        one("void f() { final int <def>x = 1; <ref>x; }")
    }

    @Test
    fun `typed map literal`() {
        typed("$v void f() { final m = <String, V>{}; m['k'].<ref>m(); }")
    }

    @Test
    fun `typed set literal`() {
        typed("$v void f() { final s = <V>{}; s.first.<ref>m(); }")
    }

    @Test
    fun `typedef`() {
        one("typedef <def>Op = int Function(int); int f(<ref>Op op) => op(1);")
    }

    @Test
    fun `unary operator`() {
        one("$v void f(V a) { (-a).<ref>m(); }")
    }

    @Test
    fun `unknown member of something else is no message`() {
        assertEmpty(messages(
            TestFile(
                "lib/main.dart",
                "void f(dynamic context) { context.theme.<ref>helloWorld; }",
            ),
            *bundles,
        ))
    }

    @Test
    fun `unknown name`() {
        unresolved("void f() { <ref>missing; }")
    }

    @Test
    fun `unknown named argument`() {
        unresolved("void g({int size = 0}) {} void f() { g(<ref>other: 1); }")
    }

    @Test
    fun `unknown package`() {
        assertEmpty(targets(TestFile(
            "main.dart",
            "import '<ref>package:nothing/x.dart';",
        )))
    }

    @Test
    fun `untyped case variable`() {
        one("$v void f(V o) { if (o case final x) { x.<ref>m(); } }")
    }

    @Test
    fun `untyped closure parameter has no members`() {
        unresolved("class A { void m() {} } void f(List<A> xs) { xs.map((e) => e.<ref>m()); }")
    }

    @Test
    fun `variable is not visible before its declaration`() {
        one("var <def>x = 0; void f() { <ref>x; var x = 1; }")
    }

    @Test
    fun `variable is not visible in its own initializer`() {
        one("var <def>x = 0; void f() { var x = <ref>x; }")
    }

    @Test
    fun `where then first`() {
        check(
            TestFile(
                "main.dart",
                "$a void f(List<A> xs) { xs.where((e) => true).first.<ref>m(); }",
            ),
            *sdk,
        )
    }

    @Test
    fun `written closure parameter type wins`() {
        one(
            "class B { void <def>m() {} } class A { void m() {} } void each(void action(A a)) {} void f() { each((B "
            + "x) => x.<ref>m()); }",
        )
    }

    @Test
    fun `written type arguments of a call`() {
        one("$a T make<T>() => throw 0; void f() { make<A>().<ref>m(); }")
    }

    private fun messages(vararg files: TestFile): List<String> {
        return targets(*files)
            .map { "${it.containingFile.virtualFile.path.removePrefix("/src/")}:${it.text.take(24)}" }
            .sorted()
    }

    private fun owners(text: String): List<String> {
        return targets(TestFile("main.dart", text), *sdk).map { it.parent.parent.parent.text.substringBefore(" {") }
    }

    private fun typed(text: String) {
        check(TestFile("main.dart", text), *sdk)
    }

    private fun unresolved(text: String) {
        resolve.none(TestFile("main.dart", text))
    }
}

package me.kevinlot.lite.dart

import com.intellij.psi.PsiFile

/** Ctrl/Cmd+Click: what each reference resolves to. */
class DartResolveTest : DartTestCase() {
    private val two = "class V {} class W {} extension OnV on V { void go() {} } extension OnW on W { void go() {} }"

    private val box = "$a class B { A get a => A(); } class Box<T> { Box<R> map<R>(R convert(T item)) => throw 0; T get value => throw 0; }"

    fun `test a record field is no variable of a pattern`() = unresolved("void f(Object o) { if (o case ({int n}) r) { <ref>n; } }")

    fun `test assignment has the type of its value`() = one("$v void f(V a, V? b) { (b = a).<ref>m(); }")

    fun `test async block closure`() {
        typed("$v T run<T>(T Function() body) => body(); void f(V a) async { (await run(() async { return a; })).<ref>m(); }")
    }

    fun `test async closure given to a generic function`() {
        typed("$v Future<T> run<T>(Future<T> Function() body) => body(); void f(V a) async { (await run(() async => a)).<ref>m(); }")
    }

    fun `test async closure gives a future`() = typed("$v void f(V a) async { final g = () async => a; (await g()).<ref>m(); }")

    fun `test async closure returning a future is not wrapped twice`() {
        typed("$v Future<V> load() => throw 0; void f() async { final g = () async => load(); (await g()).<ref>m(); }")
    }

    fun `test await`() {
        check("main.dart" to "class A { void <def>m() {} } Future<A> load() => throw 0; void f() async { (await load()).<ref>m(); }", *sdk)
    }

    fun `test awaited variable`() = check(
        "main.dart" to "class A { void <def>m() {} } Future<A> load() => throw 0; void f() async { final a = await load(); a.<ref>m(); }",
        *sdk,
    )

    fun `test binary minus is not the unary one`() {
        assertEquals(listOf("int abs"), found("$v void f(V a) { (a - a).<ref>abs(); }".replace("<def>", "")))
    }

    fun `test binary operator`() = one("$v void f(V a) { (a + a).<ref>m(); }")

    fun `test bundle named like the class`() = assertEquals(
        listOf("lib/l10n/arb/casino/casino_en.arb:\"title\""),
        messages(
            "lib/main.dart" to "import 'l10n/casino/casino_localizations.dart';\nvoid f(CasinoLocalizations l) { l.<ref>title; }",
            "pubspec.yaml" to "name: app\n",
            "lib/l10n/casino/casino_localizations.dart" to "abstract class CasinoLocalizations { String get title; }",
            "lib/l10n/arb/casino/casino_en.arb" to "{ \"title\": \"Casino\" }",
            "lib/l10n/arb/sport/sport_en.arb" to "{ \"title\": \"Sport\" }",
            "lib/l10n/arb/other/en.arb" to "{ \"title\": \"Other\" }",
        ),
    )

    fun `test bundle of another package than its class`() = assertEquals(
        listOf("app/lib/l10n/sport_en.arb:\"title\""),
        messages(
            "app/lib/main.dart" to "import '../../l10n/lib/sport_localizations.dart';\nvoid f(SportLocalizations l) { l.<ref>title; }",
            "app/pubspec.yaml" to "name: app\n",
            "l10n/pubspec.yaml" to "name: l10n\n",
            "l10n/lib/sport_localizations.dart" to
                "abstract class SportLocalizations { String get title; }\nclass SportLocalizationsEn extends SportLocalizations {}",
            "app/lib/l10n/sport_en.arb" to "{ \"title\": \"Sport\" }",
            "app/lib/l10n/casino_en.arb" to "{ \"title\": \"Casino\" }",
        ),
    )

    fun `test bundles of another package are left out`() = assertEquals(
        listOf("lib/l10n/app_en.arb:\"helloWorld\"", "lib/l10n/app_fr.arb:\"helloWorld\""),
        messages(
            "lib/main.dart" to "$use<ref>helloWorld; }",
            *bundles,
            "other/pubspec.yaml" to "name: other\n",
            "other/lib/l10n/app_en.arb" to english,
        ),
    )

    fun `test call of a function typed field`() {
        one("$a class W { final A Function(int) make; W(this.make); } void f(W w) { w.make(1).<ref>m(); }")
    }

    fun `test call of a function typed variable`() = one("$a void f(A Function() make) { make().<ref>m(); }")

    fun `test call of a variable holding a closure`() = one("$a void f() { final make = () => A(); make().<ref>m(); }")

    fun `test call of a written constructor`() = one("class A { <def>A(int x); } void f() { <ref>A(1); }")

    fun `test call of a written factory`() = one("class A { A._(); factory <def>A() => A._(); } void f() { <ref>A(); }")

    fun `test call without a written constructor leads to the class`() = one("class <def>A {} void f() { <ref>A(); }")

    fun `test cascade`() = one("class A { void <def>m() {} } void f(A a) { a..<ref>m()..m(); }")

    fun `test cast`() = one("class A { void <def>m() {} } void f(Object o) { (o as A).<ref>m(); }")

    fun `test catch variables`() = one("void f() { try {} on Error catch (e, <def>st) { <ref>st; } }")

    fun `test chained generic calls`() = one("$box void f(Box<B> b) { b.map((x) => x).map((y) => y.a).value.<ref>m(); }")

    fun `test class in a type`() = one("class <def>A {} void f(<ref>A a) {}")

    fun `test closure after another argument`() = one("$a void run(int n, void Function(A) g) {} void f() { run(1, (x) => x.<ref>m()); }")

    fun `test closure assigned to a field`() = one("$a class W { void Function(A)? cb; void set() { cb = (x) => x.<ref>m(); } }")

    fun `test closure assigned to a typed variable`() = one("$a void f() { void Function(A)? g; g = (x) => x.<ref>m(); }")

    fun `test closure given by name`() {
        one("$a void each({required void Function(A) action}) {} void f() { each(action: (x) => x.<ref>m()); }")
    }

    fun `test closure given to a field`() {
        one("$a class W { final void Function(A) cb; W({required this.cb}); } void f() { W(cb: (x) => x.<ref>m()); }")
    }

    fun `test closure held by a typed variable`() = one("$a void f() { final void Function(A) g = (x) => x.<ref>m(); }")

    fun `test closure in a typed list`() = one("$a void f() { final l = <void Function(A)>[(x) => x.<ref>m()]; }")

    fun `test closure in a typed map`() = one("$a void f() { final l = <String, void Function(A)>{'k': (x) => x.<ref>m()}; }")

    fun `test closure in parentheses`() = one("$a void each(void Function(A) action) {} void f() { each(((x) => x.<ref>m())); }")

    fun `test closure of a ternary`() = one("$a void f(bool c) { final void Function(A) g = c ? (x) => x.<ref>m() : (x) {}; }")

    fun `test closure of an unknown function has no members`() = unresolved("$a void f() { missing((x) => x.<ref>m()); }")

    fun `test closure parameter`() = one("void f() { var g = (int <def>v) => <ref>v + 1; }")

    fun `test closure parameter from a function type`() {
        one("$a void each(void Function(A) action) {} void f() { each((x) => x.<ref>m()); }")
    }

    fun `test closure parameter from a function typed parameter`() {
        one("$a void each(void action(A a)) {} void f() { each((x) => x.<ref>m()); }")
    }

    fun `test closure parameter from a generic typedef`() {
        one("$a typedef Use<T> = void Function(T value); void each(Use<A> use) {} void f() { each((x) => x.<ref>m()); }")
    }

    fun `test closure parameter from a typedef`() {
        one("$a typedef Use = void Function(A a); void each(Use use) {} void f() { each((x) => x.<ref>m()); }")
    }

    fun `test closure parameter from an old typedef`() {
        one("$a typedef void Use(A a); void each(Use use) {} void f() { each((x) => x.<ref>m()); }")
    }

    fun `test closure parameter from the type argument of the receiver`() {
        one("$a class Box<T> { void each(void action(T item)) {} } void f(Box<A> b) { b.each((x) => x.<ref>m()); }")
    }

    fun `test closure returned by a closure has no members`() = unresolved("$a void f() { final g = () => (x) => x.<ref>m(); }")

    fun `test closure returned by a function`() = one("$a void Function(A) make() => (x) => x.<ref>m();")

    fun `test closure returned by a statement`() = one("$a void Function(A) make() { return (x) { x.<ref>m(); }; }")

    fun `test closure returned by an async function`() = typed("$v Future<void Function(V)> make() async => (x) => x.<ref>m();")

    fun `test closure with a block body`() {
        one("$a class Box<T> { void each(void action(T item)) {} } void f(Box<A> b) { b.each((x) { x.<ref>m(); }); }")
    }

    fun `test comparison is no operand`() = unresolved("$v void f(V a) { (a == a).<ref>m(); }")

    fun `test const with a written constructor`() = one("class A { const <def>A(); } void f() { const <ref>A(); }")

    fun `test constructed value keeps its type`() = one("class A { A(); void <def>m() {} } void f() { A().<ref>m(); }")

    fun `test core class of a part`() = check(
        "main.dart" to "<ref>String f() => '';",
        *sdk.map { it.first to it.second.replace("class String {", "class <def>String {") }.toTypedArray(),
    )

    fun `test core function`() = check(
        "main.dart" to "void f() { <ref>print(1); }",
        *sdk.map { it.first to it.second.replace("void print(", "void <def>print(") }.toTypedArray(),
    )

    fun `test cyclic hierarchy ends`() = unresolved("class A extends B {} class B extends A {} void f(A a) { a.<ref>m(); }")

    fun `test dart import`() = check(
        "main.dart" to "import 'dart:async';\nvoid f(<ref>Timer t) {}",
        *sdk.map { it.first to it.second.replace("class Timer", "class <def>Timer") }.toTypedArray(),
    )

    fun `test destructured field by its own name`() = one("$v void f((V, {V n}) r) { var (u, :n) = r; n.<ref>m(); }")

    fun `test destructured literal`() = one("$v void f(V a) { final (p, q) = (1, a); q.<ref>m(); }")

    fun `test destructured loop variable`() = typed("$v void f(List<(int, V)> xs) { for (final (k, w) in xs) { w.<ref>m(); } }")

    fun `test destructured named field`() = one("$v void f((V, {V n}) r) { final (p, n: q) = r; q.<ref>m(); }")

    fun `test destructured positional field`() = one("$v void f((V, {V n}) r) { final (p, n: q) = r; p.<ref>m(); }")

    fun `test division is a double`() = assertEquals(listOf("double abs"), found("void f() { (1 / 2).<ref>abs(); }"))

    fun `test element of a for`() = typed("$v void f(List<V> xs) { final l = [for (final x in xs) x]; l.first.<ref>m(); }")

    fun `test element of a list by index`() = typed("$v void f(List<V> xs) { xs[0].<ref>m(); }")

    fun `test element of a list literal`() {
        check("main.dart" to "class A { void <def>m() {} } void f() { var xs = [A()]; for (final x in xs) { x.<ref>m(); } }", *sdk)
    }

    fun `test element of a typed list literal`() {
        check("main.dart" to "class A { void <def>m() {} } void f() { var xs = <A>[]; xs.first.<ref>m(); }", *sdk)
    }

    fun `test element of an else`() = typed("$v void f(V a, bool c) { final l = [if (c) null else a]; l.first.<ref>m(); }")

    fun `test element of an if`() = typed("$v void f(V a, bool c) { final l = [if (c) a]; l.first.<ref>m(); }")

    fun `test elements of a null aware spread after another element`() {
        typed("$v void f(List<V>? xs) { final l = [null, ...?xs]; l.first.<ref>m(); }")
    }

    fun `test elements of a spread`() = typed("$v void f(List<V> xs) { final l = [...xs]; l.first.<ref>m(); }")

    fun `test entries of a map`() = typed("$v void f(Map<String, V> m) { for (final e in m.entries) { e.value.<ref>m(); } }")

    fun `test enum index`() = check(
        "main.dart" to "enum Color { red } int f(Color c) => c.<ref>index;",
        *sdk.map { it.first to it.second.replace("int get index;", "int get <def>index;") }.toTypedArray(),
    )

    fun `test enum member`() = one("enum Color { red; int get <def>code => 1; } int f(Color c) => c.<ref>code;")

    fun `test enum value`() = one("enum Color { red, <def>green } void f() { Color.<ref>green; }")

    fun `test explicit type arguments of a constructor`() {
        one("class A { void <def>m() {} } class Box<T> { T? value; } void f() { Box<A>().value.<ref>m(); }")
    }

    fun `test export`() = check(
        "src/shape.dart" to "class <def>Shape {}",
        "shapes.dart" to "export 'src/shape.dart';",
        "main.dart" to "import 'shapes.dart';\nvoid f(<ref>Shape s) {}",
    )

    fun `test export chain`() = check(
        "a.dart" to "class <def>Shape {}",
        "b.dart" to "export 'a.dart';",
        "c.dart" to "export 'b.dart';\nexport 'c.dart';",
        "main.dart" to "import 'c.dart';\nvoid f(<ref>Shape s) {}",
    )

    fun `test export with show`() = assertEmpty(
        targets(
            "src/shape.dart" to "class Shape {} class Hidden {}",
            "shapes.dart" to "export 'src/shape.dart' show Shape;",
            "main.dart" to "import 'shapes.dart';\nvoid f(<ref>Hidden s) {}",
        ),
    )

    fun `test extension chosen by its type`() = assertEquals(listOf("extension OnW on W"), owners("$two void f(W w) { w.<ref>go(); }"))

    fun `test extension method`() = one("class A {} extension Ext on A { void <def>twice() {} } void f(A a) { a.<ref>twice(); }")

    fun `test extension name`() = one("class V {} extension <def>Ext on V { void go() {} } void f(V a) { <ref>Ext(a).go(); }")

    fun `test extension name of an import`() = check(
        "ext.dart" to "extension <def>Ext on String {}",
        "main.dart" to "import 'ext.dart';\nvoid f(String s) { <ref>Ext(s); }",
    )

    fun `test extension of an import`() = check(
        "ext.dart" to "extension Ext on String { void <def>shout() {} }",
        "main.dart" to "import 'ext.dart';\nvoid f(String s) { s.<ref>shout(); }",
    )

    fun `test extension on a class wins over one on a type parameter`() = assertEquals(
        listOf("extension OnV on V"),
        owners("class V {} extension Any<T> on T { void go() {} } extension OnV on V { void go() {} } void f(V v) { v.<ref>go(); }"),
    )

    fun `test extension on a generic type`() {
        typed("$v extension Firsts<T> on List<T> { T get one => this[0]; } void f(List<V> xs) { xs.one.<ref>m(); }")
    }

    fun `test extension on a supertype`() {
        assertEquals(listOf("extension OnV on V"), owners("$two class Sub extends V {} void f(Sub s) { s.<ref>go(); }"))
    }

    fun `test extension on a type parameter`() = one("$v extension Any<T> on T { T get self => this; } void f(V a) { a.self.<ref>m(); }")

    fun `test extension on an enum`() {
        one("enum Color { red } extension Named on Color { String get <def>label => ''; } void f() { Color.red.<ref>label; }")
    }

    fun `test extension type member`() = one("extension type Id(int value) { int get <def>next => 1; } int f(Id id) => id.<ref>next;")

    fun `test extensions of an unknown receiver are all kept`() = assertEquals(2, owners("$two void f(dynamic d) { d.<ref>go(); }").size)

    fun `test extensions of another type are kept when none fits`() {
        assertEquals(2, owners("$two class X {} void f(X x) { x.<ref>go(); }").size)
    }

    fun `test extensions on unrelated fitting types are all kept`() = assertEquals(
        2,
        owners(
            "class I {} class J {} class V implements I, J {} extension OnI on I { void go() {} } extension OnJ on J { void go() {} } void f(V v) { v.<ref>go(); }",
        )
            .size,
    )

    fun `test factory constructor`() = one("class A { A(); factory A.<def>make() => A(); } void f() { A.<ref>make(); }")

    fun `test field formal parameter`() = one("class A { final int <def>n; A(this.<ref>n); }")

    fun `test field formal parameter used in an initializer`() = one("class A { final int <def>n; final int m; A(this.n) : m = <ref>n; }")

    fun `test for in over a list`() {
        check("main.dart" to "class A { void <def>m() {} } void f(List<A> xs) { for (var x in xs) { x.<ref>m(); } }", *sdk)
    }

    fun `test for in over a mapped list`() = check(
        "main.dart" to "$a class B { A get a => A(); } void f(List<B> xs) { for (final x in xs.map((e) => e.a)) { x.<ref>m(); } }",
        *sdk,
    )

    fun `test for in variable`() = one("void f(List<int> xs) { for (final <def>x in xs) { <ref>x; } }")

    fun `test for variable`() = one("void f() { for (var <def>i = 0; <ref>i < 3; i++) {} }")

    fun `test for variable in the body`() = one("void f() { for (var <def>i = 0; i < 3; i++) { <ref>i; } }")

    fun `test function typed parameter`() = one("int f(int <def>op(int x)) => <ref>op(1);")

    fun `test generic field`() {
        one("class A { void <def>m() {} } class Box<T> { T value; Box(this.value); } void f(Box<A> b) { b.value.<ref>m(); }")
    }

    fun `test generic method result`() {
        one("class A { void <def>m() {} } class Box<T> { T get() => throw 0; } void f(Box<A> b) { b.get().<ref>m(); }")
    }

    fun `test generic supertype`() {
        one("class A { void <def>m() {} } class Box<T> { T? value; } class ABox extends Box<A> {} void f(ABox b) { b.value.<ref>m(); }")
    }

    fun `test getter`() = one("class A { int get <def>size => 1; } int f(A a) => a.<ref>size;")

    fun `test hidden name`() = assertEmpty(
        targets("shape.dart" to "class Shape {}", "main.dart" to "import 'shape.dart' hide Shape;\nvoid f(<ref>Shape s) {}"),
    )

    fun `test if case pattern`() = one("void f(Object o) { if (o case final String <def>s) { <ref>s; } }")

    fun `test implicit this field`() = one("class A { int <def>n = 0; void m() { <ref>n++; } }")

    fun `test import`() = check(
        "lib/shape.dart" to "class <def>Shape {}",
        "lib/main.dart" to "import 'shape.dart';\nvoid f(<ref>Shape s) {}",
    )

    fun `test import in another folder`() = check(
        "lib/src/shape.dart" to "class <def>Shape {}",
        "lib/main.dart" to "import 'src/shape.dart';\nvoid f(<ref>Shape s) {}",
    )

    fun `test import prefix`() = check(
        "shape.dart" to "class <def>Shape {}",
        "main.dart" to "import 'shape.dart' as s;\nvoid f(s.<ref>Shape x) {}",
    )

    fun `test import prefix itself`() = one("import 'shape.dart' as <def>s;\nvoid f(<ref>s.Shape x) {}")

    fun `test import seen from a part`() = check(
        "shape.dart" to "class <def>Shape {}",
        "main.dart" to "import 'shape.dart';\npart 'part.dart';",
        "part.dart" to "part of 'main.dart';\nvoid f(<ref>Shape s) {}",
    )

    fun `test import uri`() {
        val targets = targets("lib/shape.dart" to "class Shape {}", "lib/main.dart" to "import '<ref>shape.dart';")
        assertEquals(listOf("shape.dart"), targets.map { (it as PsiFile).name })
    }

    fun `test index in a cascade`() = one("$v void f(V a) { a..[0].<ref>m(); }")

    fun `test index operator`() = one("$v void f(V a) { a[0].<ref>m(); }")

    fun `test inherited generic member`() {
        check("main.dart" to "class A { void <def>m() {} } void f(List<A> xs) { xs.first.<ref>m(); }", *sdk)
    }

    fun `test inherited member`() = one("class B { void <def>m() {} } class A extends B { void n() { <ref>m(); } }")

    fun `test list concatenation`() = typed("$v void f(List<V> xs) { (xs + xs).first.<ref>m(); }")

    fun `test list pattern`() = typed("$v void f(List<V> xs) { if (xs case [var h, ...]) { h.<ref>m(); } }")

    fun `test local function`() = one("void f() { <ref>g(); void <def>g() {} }")

    fun `test local variable`() = one("void f() { var <def>x = 1; print(<ref>x); }")

    fun `test long string template`() = one("void f(String <def>s) { print(\"n \${<ref>s.length}\"); }")

    fun `test map built with a for`() = typed("$v void f(List<V> xs) { final m = {for (final x in xs) 'k': x}; m['k'].<ref>m(); }")

    fun `test map built with a spread`() = typed("$v void f(Map<String, V> o) { final m = {...o}; m['k'].<ref>m(); }")

    fun `test map built with an if`() = typed("$v void f(V a, bool c) { final m = {if (c) 'k': a}; m['k'].<ref>m(); }")

    fun `test map literal`() = typed("$v void f(V a) { final m = {'k': a}; m['k'].<ref>m(); }")

    fun `test map of a list`() = check("main.dart" to "$a void f(List<A> xs) { xs.map((e) => e.<ref>m()); }", *sdk)

    fun `test map pattern`() = typed("$v void f(Map<String, V> m) { if (m case {'k': final w}) { w.<ref>m(); } }")

    fun `test map then first`() {
        check("main.dart" to "$a class B { A get a => A(); } void f(List<B> xs) { xs.map((e) => e.a).first.<ref>m(); }", *sdk)
    }

    fun `test member of a call result`() = one("class A { void <def>m() {} } A make() => A(); void f() { make().<ref>m(); }")

    fun `test member of a const value`() = one("class A { const A(); void <def>m() {} } void f() { final a = const A(); a.<ref>m(); }")

    fun `test member of a constructed value`() = one("class A { void <def>m() {} } void f() { var a = A(); a.<ref>m(); }")

    fun `test member of a core type`() = check(
        "main.dart" to "int f(String s) => s.<ref>length;",
        *sdk.map { it.first to it.second.replace("int get length => 0", "int get <def>length => 0") }.toTypedArray(),
    )

    fun `test member of a declared type`() = one("class A { void <def>m() {} } void f(A a) { a.<ref>m(); }")

    fun `test member of a method result`() {
        one("class A { void <def>m() {} } class B { A next() => A(); } void f(B b) { b.next().<ref>m(); }")
    }

    fun `test member of a mixin`() = one("mixin M { void <def>m() {} } class A with M {} void f(A a) { a.<ref>m(); }")

    fun `test member of a named constructor value`() {
        one("class A { A.empty(); void <def>m() {} } void f() { final a = A.empty(); a.<ref>m(); }")
    }

    fun `test member of a named extension`() {
        one("class V {} extension Ext on V { void <def>go() {} } extension Other on V { void go() {} } void f(V a) { Ext(a).<ref>go(); }")
    }

    fun `test member of a nullable type`() = one("class A { void <def>m() {} } void f(A? a) { a?.<ref>m(); }")

    fun `test member of a string literal`() = check(
        "main.dart" to "void f() { 'a'.<ref>trim(); }",
        *sdk.map { it.first to it.second.replace("String trim()", "String <def>trim()") }.toTypedArray(),
    )

    fun `test member of a variable typed by another`() {
        one("class A { void <def>m() {} } void f(A a) { var b = a; var c = b; c.<ref>m(); }")
    }

    fun `test member of an interface`() {
        one("abstract class I { void <def>m(); } abstract class A implements I {} void f(A a) { a.<ref>m(); }")
    }

    fun `test member of another class is no message`() = assertEquals(
        listOf("lib/main.dart:helloWorld"),
        messages("lib/main.dart" to "class Other { String get helloWorld => ''; } void f(Other o) { o.<ref>helloWorld; }", *bundles),
    )

    fun `test member of the on type of a mixin`() = one("class B { void <def>m() {} } mixin M on B { void n() { <ref>m(); } }")

    fun `test member that is no message`() {
        assertEquals(listOf("lib/l10n/app_localizations.dart:locale"), messages("lib/main.dart" to "$use<ref>locale; }", *bundles))
    }

    fun `test member through a field`() = one("class A { void <def>m() {} } class B { final A a = A(); } void f(B b) { b.a.<ref>m(); }")

    fun `test member through a getter`() = one("class A { void <def>m() {} } class B { A get a => A(); } void f(B b) { b.a.<ref>m(); }")

    fun `test member through a prefix`() = check(
        "shape.dart" to "class Shape { static int <def>count = 0; }",
        "main.dart" to "import 'shape.dart' as s;\nvoid f() { s.Shape.<ref>count; }",
    )

    fun `test member used in an extension`() = one("class A { int <def>n = 0; } extension Ext on A { int twice() => <ref>n * 2; }")

    fun `test message keeps the type of its getter`() {
        assertEquals(listOf("String trim"), found("$generated void f(Object c) { AppLocalizations.of(c).helloWorld.<ref>trim(); }"))
    }

    fun `test message of every locale`() = assertEquals(
        listOf("lib/l10n/app_en.arb:\"helloWorld\"", "lib/l10n/app_fr.arb:\"helloWorld\""),
        messages("lib/main.dart" to "$use<ref>helloWorld; }", *bundles),
    )

    fun `test message whose key is written another way`() = assertEquals(
        listOf("lib/l10n/app_en.arb:\"Button_Cancel\"", "lib/l10n/app_fr.arb:\"Button_Cancel\""),
        messages("lib/main.dart" to "$use<ref>buttonCancel; }", *bundles),
    )

    fun `test message with placeholders`() {
        assertEquals(listOf("lib/l10n/app_en.arb:\"greeting\""), messages("lib/main.dart" to "$use<ref>greeting('x'); }", *bundles))
    }

    fun `test message without the generated class`() = assertEquals(
        listOf("lib/l10n/app_en.arb:\"helloWorld\"", "lib/l10n/app_fr.arb:\"helloWorld\""),
        messages("lib/main.dart" to "void f(dynamic context) { context.l10n.<ref>helloWorld; }", *bundles),
    )

    fun `test method of the class`() = one("class A { void <def>m() {} void n() { <ref>m(); } }")

    fun `test mixin application`() = one("mixin M { void <def>m() {} } class B {} class A = B with M; void f(A a) { a.<ref>m(); }")

    fun `test most specific extension`() = assertEquals(
        listOf("extension OnSub on Sub"),
        owners(
            "class V {} class Sub extends V {} extension OnV on V { void go() {} } extension OnSub on Sub { void go() {} } void f(Sub s) { s.<ref>go(); }",
        ),
    )

    fun `test name not shown`() = assertEmpty(
        targets("shape.dart" to "class Shape {} class Other {}", "main.dart" to "import 'shape.dart' show Shape;\nvoid f(<ref>Other s) {}"),
    )

    fun `test name of a show list`() = check("shape.dart" to "class <def>Shape {}", "main.dart" to "import 'shape.dart' show <ref>Shape;")

    fun `test name of the library from a part`() = check(
        "main.dart" to "part 'part.dart';\nclass <def>Shape {}",
        "part.dart" to "part of 'main.dart';\nvoid f(<ref>Shape s) {}",
    )

    fun `test named argument after const`() = one("class A { const A({int <def>size = 0}); } void f() { const A(<ref>size: 1); }")

    fun `test named argument of a constructor`() = one("class A { A({int <def>size = 0}); } void f() { A(<ref>size: 1); }")

    fun `test named argument of a function`() = one("void g({int <def>size = 0}) {} void f() { g(<ref>size: 1); }")

    fun `test named argument of a method`() = one("class A { void g({int <def>size = 0}) {} } void f(A a) { a.g(<ref>size: 1); }")

    fun `test named argument of a named constructor`() = one("class A { A.of({int <def>size = 0}); } void f() { A.of(<ref>size: 1); }")

    fun `test named argument of a redirection`() = one("class A { A({int <def>size = 0}); A.one() : this(<ref>size: 1); }")

    fun `test named argument of a super call`() {
        one("class B { B({int <def>size = 0}); } class A extends B { A() : super(<ref>size: 1); }")
    }

    fun `test named argument of an annotation`() {
        one("class Tag { const Tag({String <def>label = ''}); } @Tag(<ref>label: 'x') void f() {}")
    }

    fun `test named argument that is a field`() {
        one("class A { final int <def>size; A({required this.size}); } void f() { A(<ref>size: 1); }")
    }

    fun `test named constructor`() = one("class A { A.<def>empty(); } void f() { A.<ref>empty(); }")

    fun `test named constructor after new`() = one("class A { A.<def>empty(); } void f() { new A.<ref>empty(); }")

    fun `test named constructor call keeps the class`() = one("class <def>A { A(); A.named(); } void f() { <ref>A.named(); }")

    fun `test named field of a record literal`() = one("$v void f(V a) { final r = (1, n: a); r.n.<ref>m(); }")

    fun `test named generic extension`() {
        typed("$v extension Firsts<T> on List<T> { T get one => this[0]; } void f(List<V> xs) { Firsts(xs).one.<ref>m(); }")
    }

    fun `test named parameter`() = one("int f({required int <def>a}) => <ref>a;")

    fun `test named record field`() = one("$v void f((V, {V n}) r) { r.n.<ref>m(); }")

    fun `test nearest declaration`() = one("void f() { var x = 1; { var <def>x = 2; <ref>x; } }")

    fun `test nested patterns`() = one("$v void f(((int, V), int) r) { final ((a, b), c) = r; b.<ref>m(); }")

    fun `test new with a written constructor`() = one("class A { <def>A(); } void f() { new <ref>A(); }")

    fun `test null assertion`() = one("class A { void <def>m() {} } void f(A? a) { a!.<ref>m(); }")

    fun `test nullable record`() = one("$v void f((V, V)? r) { r?.${'$'}1.<ref>m(); }")

    fun `test object member`() = check(
        "main.dart" to "class A {} void f(A a) { a.<ref>toString(); }",
        *sdk.map { it.first to it.second.replace("String toString()", "String <def>toString()") }.toTypedArray(),
    )

    fun `test object pattern field`() = one("$v $c void f(Object o) { switch (o) { case C(v: var w): w.<ref>m(); } }")

    fun `test object pattern field by its own name`() = one("$v $c void f(Object o) { switch (o) { case C(:final v): v.<ref>m(); } }")

    fun `test object pattern in a switch expression`() = one("$v $c int f(Object o) => switch (o) { C(:final v) => v.<ref>m(), _ => 0 };")

    fun `test object pattern label`() {
        one("class V {} class C { final V <def>v; C(this.v); } void f(Object o) { switch (o) { case C(<ref>v: var w): break; } }")
    }

    fun `test object pattern takes the type arguments of the value`() {
        typed("$v void f(Map<String, V> m) { for (final MapEntry(:key, :value) in m.entries) { value.<ref>m(); } }")
    }

    fun `test operator in an initializer`() = one("$v void f(V a) { final b = a + a; b.<ref>m(); }")

    fun `test optional positional parameter`() = one("int f([int <def>a = 1]) => <ref>a;")

    fun `test own member hides the inherited one`() {
        one("class B { void m() {} } class A extends B { void <def>m() {} void n() { <ref>m(); } }")
    }

    fun `test package import of a dependency`() = check(
        "packages/shapes/lib/shapes.dart" to "class <def>Shape {}",
        "lib/main.dart" to "import 'package:shapes/shapes.dart';\nvoid f(<ref>Shape s) {}",
        *sdk,
    )

    fun `test package import of the project`() = check(
        "pubspec.yaml" to "name: app\n",
        "lib/src/shape.dart" to "class <def>Shape {}",
        "test/shape_test.dart" to "import 'package:app/src/shape.dart';\nvoid f(<ref>Shape s) {}",
    )

    fun `test package uri`() {
        val targets = targets(
            "packages/shapes/lib/shapes.dart" to "class Shape {}",
            "lib/main.dart" to "import '<ref>package:shapes/shapes.dart';",
            *sdk,
        )
        assertEquals(listOf("shapes.dart"), targets.map { (it as PsiFile).name })
    }

    fun `test package without an sdk of its own keeps the one of the project`() = check(
        "packages/shapes/.dart_tool/package_config.json" to """{"configVersion": 2, "packages": []}""",
        "packages/shapes/lib/shapes.dart" to "String label() => '';",
        "lib/main.dart" to "import 'package:shapes/shapes.dart';\nint f() => label().<ref>length;",
        *sdk.map { it.first to it.second.replace("int get length => 0", "int get <def>length => 0") }.toTypedArray(),
    )

    fun `test parameter`() = one("int f(int <def>a) => <ref>a;")

    fun `test part`() = check(
        "src/part.dart" to "part of '../main.dart';\nclass <def>Shape {}",
        "main.dart" to "part 'src/part.dart';\nvoid f(<ref>Shape s) {}",
    )

    fun `test part of a named library`() = check(
        "main.dart" to "library app;\npart 'part.dart';\nclass <def>Shape {}",
        "part.dart" to "part of app;\nvoid f(<ref>Shape s) {}",
    )

    fun `test pattern after a cast`() = one("$v $c void f(Object o) { if (o case (C(:final v) || C(:final v))) { v.<ref>m(); } }")

    fun `test positional record field`() = one("$v void f((V, {V n}) r) { r.${'$'}1.<ref>m(); }")

    fun `test prefixed name needs its prefix`() = assertEmpty(
        targets("shape.dart" to "class Shape {}", "main.dart" to "import 'shape.dart' as s;\nvoid f(<ref>Shape x) {}"),
    )

    fun `test private name is not imported`() = assertEmpty(
        targets("shape.dart" to "class _Shape {}", "main.dart" to "import 'shape.dart';\nvoid f(<ref>_Shape s) {}"),
    )

    fun `test private name of the library in a part`() = check(
        "main.dart" to "part 'part.dart';\nclass <def>_Shape {}",
        "part.dart" to "part of 'main.dart';\nvoid f(<ref>_Shape s) {}",
    )

    fun `test record behind a typedef`() = one("$v typedef P = (V, V); void f(P p) { p.${'$'}1.<ref>m(); }")

    fun `test record destructuring`() = one("void f() { final (a, <def>b) = (1, 2); <ref>b; }")

    fun `test record field name`() = one("class V {} void f((V, {V <def>n}) r) { r.<ref>n; }")

    fun `test record literal`() = one("$v void f(V a) { final r = (1, a, n: a); r.${'$'}2.<ref>m(); }")

    fun `test record literal field name`() = one("void f() { final r = (1, <def>n: 2); r.<ref>n; }")

    fun `test record literal label alone names nothing else`() {
        myFixture.configureByText("main.dart", "void f() { final r = (n: 1); }")
        assertNull(myFixture.file.findReferenceAt(myFixture.file.text.indexOf("n: 1"))?.resolve())
    }

    fun `test record literal label behind a typedef`() {
        leads("class V {} typedef P = ({V <def>n, int m}); P make(V a) => (<ref>n: a, m: 1);")
    }

    fun `test record literal label of a named argument`() {
        leads("class V {} void take({({V <def>n})? r}) {} void f(V a) { take(r: (<ref>n: a)); }")
    }

    fun `test record literal label of a result`() = leads("class V {} ({V <def>n}) make(V a) => (<ref>n: a);")

    fun `test record literal label of a returned value`() = leads("class V {} ({V <def>n}) make(V a) { return (<ref>n: a); }")

    fun `test record literal label of a typed variable`() = leads("$shape void f(V a) { final ({V <def>n}) r = (<ref>n: a); }")

    fun `test record literal label of an argument`() {
        leads("class V {} void take(int i, ({V <def>n}) r) {} void f(V a) { take(1, (<ref>n: a)); }")
    }

    fun `test record literal label of an assignment`() = leads("class V {} void f(V a, ({V <def>n}) r) { r = (<ref>n: a); }")

    fun `test record literal label of an async result`() = leads("class V {} Future<({V <def>n})> make(V a) async => (<ref>n: a);")

    fun `test record pattern label`() = one("class V {} void f((V, {V <def>n}) r) { if (r case (_, <ref>n: final y)) {} }")

    fun `test record pattern of a case`() = one("$v void f((V, {V n}) r) { if (r case (_, n: final y)) { y.<ref>m(); } }")

    fun `test record result`() = one("$v (int, V) pair() => throw 0; void f() { pair().${'$'}2.<ref>m(); }")

    fun `test record with a type parameter`() {
        one("$v class Box<T> { (T, int) get both => throw 0; } void f(Box<V> b) { b.both.${'$'}1.<ref>m(); }")
    }

    fun `test second cascade section`() = one("class A { void m() {} void <def>n() {} } void f() { A()..m()..<ref>n(); }")

    fun `test second closure parameter`() = one("$a void two(void Function(int, A) g) {} void f() { two((i, x) => x.<ref>m()); }")

    fun `test second variable of a list`() = one("void f() { int a = 1, <def>b = 2; <ref>b; }")

    fun `test set built with a for`() = typed("$v void f(List<V> xs) { final s = {for (final x in xs) x}; s.first.<ref>m(); }")

    fun `test set literal`() = typed("$v void f(V a) { final s = {a}; s.first.<ref>m(); }")

    fun `test setter and getter share a name`() {
        assertEquals(2, targets("main.dart" to "class A { int get v => 1; set v(int x) {} } void f(A a) { a.<ref>v = 2; }").size)
    }

    fun `test setter of the class and getter of its parent`() = one(
        "class A { void <def>m() {} } abstract class B { A get v; } abstract class C extends B { set v(A x); } void f(C c) { c.v.<ref>m(); }",
    )

    fun `test shift is declared by int`() = assertEquals(listOf("int abs"), found("void f() { (1 << 2).<ref>abs(); }"))

    fun `test short string template`() = one("void f() { var <def>x = 1; print('v \$<ref>x'); }")

    fun `test show`() = check(
        "shape.dart" to "class <def>Shape {} class Other {}",
        "main.dart" to "import 'shape.dart' show Shape;\nvoid f(<ref>Shape s) {}",
    )

    fun `test spread inside an if`() = typed("$v void f(List<V> xs, bool c) { final l = [if (c) ...xs]; l.first.<ref>m(); }")

    fun `test static member`() = one("class A { static int <def>count = 0; } void f() { A.<ref>count; }")

    fun `test static member of an extension`() {
        one("class V {} extension Ext on V { static int <def>count = 0; } void f() { Ext.<ref>count; }")
    }

    fun `test string concatenation`() = assertEquals(listOf("String trim"), found("void f(String s) { (s + 'x').<ref>trim(); }"))

    fun `test sum of ints is an int`() = assertEquals(listOf("int abs"), found("void f() { (1 + 2).<ref>abs(); }"))

    fun `test sum with a double is a double`() = assertEquals(listOf("double abs"), found("void f() { (1 + 2.0).<ref>abs(); }"))

    fun `test super member`() = one("class B { void <def>m() {} } class A extends B { void m() { super.<ref>m(); } }")

    fun `test super parameter`() = one("class B { B({int <def>size = 0}); } class A extends B { A({super.<ref>size}); }")

    fun `test switch case pattern`() = one("void f(Object o) { switch (o) { case int <def>n when <ref>n > 1: break; } }")

    fun `test switch case pattern in the body`() = one("void f(Object o) { switch (o) { case final int <def>n: print(<ref>n); } }")

    fun `test switch expression`() = one("$v void f(V a, int n) { final x = switch (n) { 1 => a, _ => a }; x.<ref>m(); }")

    fun `test then of a future`() {
        check("main.dart" to "$a Future<A> load() => throw 0; void f() { load().then((v) => v.<ref>m()); }", *sdk)
    }

    fun `test this field`() = one("class A { int <def>n = 0; void m() { this.<ref>n++; } }")

    fun `test this in a method`() = one("class A { void <def>m() {} A self() => this; void n() { self().<ref>m(); } }")

    fun `test top level function`() = one("void <def>g() {} void f() { <ref>g(); }")

    fun `test top level variable`() = one("int <def>total = 0; void f() { <ref>total++; }")

    fun `test type of a variable leads to the class`() = one("class <def>A { A(); } void f(<ref>A a) {}")

    fun `test type parameter from a named argument`() = one("$a T same<T>({required T v}) => v; void f() { same(v: A()).<ref>m(); }")

    fun `test type parameter from an argument`() = one("$a T same<T>(T v) => v; void f() { same(A()).<ref>m(); }")

    fun `test type parameter from the return of a block`() = one("$box void f(Box<B> b) { b.map((x) { return x.a; }).value.<ref>m(); }")

    fun `test type parameter from what a closure returns`() = one("$box void f(Box<B> b) { b.map((x) => x.a).value.<ref>m(); }")

    fun `test type parameter inside a type`() {
        one("$a class Box<T> { T? value; } T open<T>(Box<T> b) => throw 0; void f(Box<A> b) { open(b).<ref>m(); }")
    }

    fun `test type parameter of a class`() = one("class Box<<def>T> { <ref>T? value; }")

    fun `test type parameter of a constructed variable`() {
        one("$a class Box<T> { final T value; Box(this.value); } void f() { final b = Box(A()); b.value.<ref>m(); }")
    }

    fun `test type parameter of a constructor`() {
        one("$a class Box<T> { final T value; Box(this.value); } void f() { Box(A()).value.<ref>m(); }")
    }

    fun `test type parameter of a function`() = one("T f<<def>T>(<ref>T x) => x;")

    fun `test type parameter of a named constructor`() {
        one("$a class Box<T> { T? value; Box.of(T v); } void f() { Box.of(A()).value.<ref>m(); }")
    }

    fun `test type parameter through a supertype`() {
        check("main.dart" to "$a T head<T>(Iterable<T> xs) => throw 0; void f(List<A> xs) { head(xs).<ref>m(); }", *sdk)
    }

    fun `test typed local`() = one("void f() { final int <def>x = 1; <ref>x; }")

    fun `test typed map literal`() = typed("$v void f() { final m = <String, V>{}; m['k'].<ref>m(); }")

    fun `test typed set literal`() = typed("$v void f() { final s = <V>{}; s.first.<ref>m(); }")

    fun `test typedef`() = one("typedef <def>Op = int Function(int); int f(<ref>Op op) => op(1);")

    fun `test unary operator`() = one("$v void f(V a) { (-a).<ref>m(); }")

    fun `test unknown member of something else is no message`() {
        assertEmpty(messages("lib/main.dart" to "void f(dynamic context) { context.theme.<ref>helloWorld; }", *bundles))
    }

    fun `test unknown name`() = unresolved("void f() { <ref>missing; }")

    fun `test unknown named argument`() = unresolved("void g({int size = 0}) {} void f() { g(<ref>other: 1); }")

    fun `test unknown package`() = assertEmpty(targets("main.dart" to "import '<ref>package:nothing/x.dart';"))

    fun `test untyped case variable`() = one("$v void f(V o) { if (o case final x) { x.<ref>m(); } }")

    fun `test untyped closure parameter has no members`() {
        unresolved("class A { void m() {} } void f(List<A> xs) { xs.map((e) => e.<ref>m()); }")
    }

    fun `test variable is not visible before its declaration`() = one("var <def>x = 0; void f() { <ref>x; var x = 1; }")

    fun `test variable is not visible in its own initializer`() = one("var <def>x = 0; void f() { var x = <ref>x; }")

    fun `test where then first`() = check("main.dart" to "$a void f(List<A> xs) { xs.where((e) => true).first.<ref>m(); }", *sdk)

    fun `test written closure parameter type wins`() {
        one("class B { void <def>m() {} } class A { void m() {} } void each(void action(A a)) {} void f() { each((B x) => x.<ref>m()); }")
    }

    fun `test written type arguments of a call`() = one("$a T make<T>() => throw 0; void f() { make<A>().<ref>m(); }")

    /** The reference at `<ref>` (any kind) leads to `<def>`. */
    private fun leads(text: String) {
        val marked = text.replace("<def>", "")
        myFixture.configureByText("main.dart", marked.replace("<ref>", ""))
        val target = myFixture.file.findReferenceAt(marked.indexOf("<ref>"))?.resolve()
        assertEquals(text.replace("<ref>", "").indexOf("<def>"), target?.textOffset)
    }

    private fun messages(vararg files: Pair<String, String>): List<String> {
        return targets(*files).map { "${it.containingFile.virtualFile.path.removePrefix("/src/")}:${it.text.take(24)}" }.sorted()
    }

    private fun owners(text: String): List<String> {
        return targets("main.dart" to text, *sdk).map { it.parent.parent.parent.parent.text.substringBefore(" {") }
    }

    private fun typed(text: String) = check("main.dart" to text, *sdk)

    private fun unresolved(text: String) = resolve.none("main.dart" to text)
}

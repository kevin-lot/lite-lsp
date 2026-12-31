package me.kevinlot.lite.dart

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class DartTestCase : BasePlatformTestCase() {
    protected val sdk = arrayOf(
        TestFile(
            ".dart_tool/package_config.json",
            """{"configVersion": 2, "flutterRoot": "file:///src/flutter", "packages": [
            {"name": "shapes", "rootUri": "../packages/shapes", "packageUri": "lib/"}]}""",
        ),
        TestFile(
            "flutter/bin/cache/dart-sdk/lib/core/core.dart",
            """
            library dart.core;
            part 'string.dart';
            class Object { String toString() => ''; int get hashCode => 0; }
            abstract class num { num operator +(num other); num operator -(num other); double operator /(num other); num operator -(); }
            class int extends num { int abs() => this; int operator <<(int count) => this; }
            class double extends num { double abs() => this; }
            class bool {}
            abstract class Enum { int get index; }
            abstract class Iterable<E> { E get first; int get length; Iterable<T> map<T>(T toElement(E e)); Iterable<E> where(bool test(E element)); }
            abstract class List<E> implements Iterable<E> { void add(E value); E operator [](int index); List<E> operator +(List<E> other); }
            abstract class Set<E> implements Iterable<E> {}
            abstract class Map<K, V> { V? operator [](Object? key); Iterable<MapEntry<K, V>> get entries; }
            class MapEntry<K, V> { final K key; final V value; }
            abstract class Future<T> { Future<R> then<R>(R onValue(T value)); }
            void print(Object? object) {}
        """,
        ),
        TestFile(
            "flutter/bin/cache/dart-sdk/lib/core/string.dart",
            "part of dart.core;\nclass String { int get length => 0; String trim() => this; String operator "
            + "+(String other) => this; }\n",
        ),
        TestFile(
            "flutter/bin/cache/dart-sdk/lib/async/async.dart",
            "class Timer { void cancel() {} }\n",
        ),
    )

    protected val v = (
        "class V { V operator +(V o) => o; V operator -() => this; int operator -(V o) => 0; "
        + "V operator [](int i) => this; void <def>m() {} }"
    )

    protected val c = "class C { final V v; C(this.v); }"

    protected val shape = "class V {} typedef P = ({V n, int m});"

    protected val fields = "$shape void f(P p) { p.n; final P q = (n: p.n, m: 1); if (p case (n: final x, m: _)) {} }"

    protected val generated = (
        "abstract class AppLocalizations { static AppLocalizations of(Object context) => throw 0; "
        + "String get helloWorld; String get buttonCancel; String greeting(String name); String get locale; }"
    )

    protected val english = """{ "@@locale": "en", "helloWorld": "Hello", "@helloWorld": { "placeholders": { "greeting": {} } },
        "Button_Cancel": "Cancel", "greeting": "Hi {name}" }"""

    protected val french = """{ "helloWorld": "Bonjour", "Button_Cancel": "Annuler" }"""

    protected val bundles = arrayOf(
        TestFile("pubspec.yaml", "name: app\n"),
        TestFile(
            "lib/l10n/app_localizations.dart",
            generated,
        ),
        TestFile("lib/l10n/app_en.arb", english),
        TestFile("lib/l10n/app_fr.arb", french),
    )

    protected val use = "import 'l10n/app_localizations.dart';\nvoid f(Object c) { AppLocalizations.of(c)."

    protected val a = "class A { void <def>m() {} }"

    protected val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture, single = true)
        }

    protected fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    protected fun clean(text: String): String {
        return text.trimIndent()
    }

    /** What `<ref>` names, as the head of its declaration: `int abs`. */
    protected fun found(text: String): List<String> {
        return targets(TestFile("main.dart", text), *sdk)
            .map { it.parent.text.substringBefore('(').substringBefore(" =>").trim() }
    }

    protected fun named(
        file: PsiFile,
        name: String,
    ): DartName {
        return PsiTreeUtil
            .findChildrenOfType(file, DartName::class.java)
            .first { it.name == name }
    }

    protected fun one(text: String) {
        check(TestFile("main.dart", text))
    }

    @IgnorableReturnValue
    protected fun targets(vararg files: TestFile): List<PsiElement> {
        return resolve.targets(*files)
    }
}

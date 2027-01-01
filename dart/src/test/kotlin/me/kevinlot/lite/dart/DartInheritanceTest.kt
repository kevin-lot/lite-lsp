package me.kevinlot.lite.dart

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.psi.PsiFile
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.core.implementations
import me.kevinlot.lite.dart.DartElementTypes as E
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Go to Implementation, the override a name points to, and the usages and rename of a chain of overrides. */
@RunWith(JUnit4::class)
class DartInheritanceTest : DartTestCase() {
    private val api = """
        abstract class Repo<T> { int get size; set limit(int value); T find(String id); void _log() {} }
        class LocalRepo implements Repo<User> { int size = 0; int limit = 0; User find(String id) => User(); void _log() {} }
        sealed class Shape { double area(); }
        mixin Named { String name = ''; }
        class User {}
        """
        .trimIndent()

    private val impl = """
        import 'api.dart';
        class UserRepo implements Repo<User> { int size = 0; int limit = 0; User find(String id) => User(); void _log() {} static int count() => 0; }
        class CachedRepo extends UserRepo { @override User find(String id) => User(); @override int get size => 1; final int limit = 2; }
        mixin Logged on UserRepo { set limit(int value) {} void size() {} }
        enum Level implements Repo<User> { low; User find(String id) => User(); }
        extension type Meters(int value) implements Shape { double area() => 0; }
        class Circle extends Shape { double area() => 3; }
        class Square extends Shape with Named { double area() => 1; set name(String value) {} }
        class Tagged = User with Named;
        class Holder { final Repo<User> repo; final List<Shape> shapes; }
        """
        .trimIndent()

    @Test
    fun `a field is implemented by a setter`() {
        assertEquals(
            listOf("Square.name="),
            implementations(nth(setup(), "name")),
        )
    }

    @Test
    fun `a getter is implemented by a getter or a field, not by a method`() {
        assertEquals(
            listOf(
                "CachedRepo.size",
                "LocalRepo.size",
                "UserRepo.size",
            ),
            implementations(nth(setup(), "size")),
        )
    }

    @Test
    fun `a member in a cycle of types does not override itself`() {
        val file = myFixture.configureByText(
            "a.dart",
            "class A extends B { void run() {} }\nclass B extends A {}",
        )
        assertEmpty(overridden(nth(file, "run")))
    }

    @Test
    fun `a name that overrides nothing has no reference`() {
        setup()
        val file = myFixture.configureFromTempProjectFile("impl.dart")
        listOf(
            nth(file, "_log"),
            nth(file, "count"),
            nth(file, "size", 2),
            nth(file, "UserRepo"),
            nth(file, "repo"),
            nth(file, "low"),
        )
            .forEach { assertNull(it.text, it.reference) }
    }

    @Test
    fun `a private member is implemented in its library only`() {
        assertEquals(
            listOf("LocalRepo._log"),
            implementations(nth(setup(), "_log")),
        )
    }

    @Test
    fun `a setter is implemented by a setter or a field that is not final`() {
        assertEquals(
            listOf(
                "LocalRepo.limit",
                "Logged.limit=",
                "UserRepo.limit",
            ),
            implementations(nth(setup(), "limit")),
        )
    }

    @Test
    fun `a type argument is no supertype`() {
        assertEquals(
            listOf("Tagged"),
            implementations(nth(setup(), "User")),
        )
    }

    @Test
    fun `an override of a member of a package`() {
        check(
            TestFile(
                "packages/shapes/lib/shapes.dart",
                "abstract class State<T> { Object <def>build(Object context); }",
            ),
            TestFile(
                "lib/main.dart",
                "import 'package:shapes/shapes.dart';\nclass _Home extends State<int> { Object <ref>build(Object "
                + "context) => 0; }",
            ),
            *sdk,
        )
    }

    @Test
    fun `an override of a member of the SDK`() {
        assertEquals(
            listOf("String toString"),
            found("class A { String <ref>toString() => 'a'; }"),
        )
    }

    @Test
    fun `an override points to the nearest member it overrides`() {
        setup()
        val file = myFixture.configureFromTempProjectFile("impl.dart")
        assertEquals(
            listOf("Repo.find"),
            overridden(nth(file, "find")),
        )
        assertEquals(
            listOf("UserRepo.find"),
            overridden(nth(file, "find", 1)),
        )
        assertEquals(
            listOf("UserRepo.size"),
            overridden(nth(file, "size", 1)),
        )
        assertEquals(
            listOf("Repo.limit="),
            overridden(nth(file, "limit")),
        )
        assertEquals(
            listOf("UserRepo.limit"),
            overridden(nth(file, "limit", 1)),
        )
        assertEquals(
            listOf("UserRepo.limit"),
            overridden(nth(file, "limit", 2)),
        )
        assertEquals(
            listOf("Named.name"),
            overridden(nth(file, "name")),
        )
    }

    @Test
    fun `click on an operator goes to the one of the same arity`() {
        one(
            "class V { V operator -() => this; V operator <def>-(V o) => o; }\nclass W extends V { V operator "
            + "<ref>-(V o) => o; }",
        )
    }

    @Test
    fun `click on an override goes through the declaration action`() {
        myFixture.configureByText(
            "a.dart",
            "abstract class Api { void run(); }\nclass Impl implements Api { void ru<caret>n() {} }",
        )
        val targets = GotoDeclarationAction.findAllTargetElements(
            project,
            myFixture.editor,
            myFixture.caretOffset,
        )
        assertEquals(
            listOf("void run();"),
            targets.map { it.parent.text },
        )
    }

    @Test
    fun `click on an override goes to the getter a field implements`() {
        one("abstract class Api { int get <def>size; }\nclass Impl extends Api { final int <ref>size = 0; }")
    }

    @Test
    fun `click on an override goes to the member of another file`() {
        check(
            TestFile(
                "api.dart",
                "abstract class Repo<T> { T <def>find(String id); }",
            ),
            TestFile(
                "main.dart",
                "import 'api.dart';\nclass A {}\nclass Impl implements Repo<A> { @override A <ref>find(String id) "
                + "=> A(); }",
            ),
        )
    }

    @Test
    fun `implementations in a cycle of types`() {
        val file = myFixture.configureByText(
            "a.dart",
            "class A extends B { void run() {} }\nclass B extends A {}",
        )
        assertEquals(
            listOf("A", "B"),
            implementations(nth(file, "A")),
        )
    }

    @Test
    fun `implementations of a generic interface are found through extends, implements and on`() {
        assertEquals(
            listOf(
                "CachedRepo",
                "Level",
                "LocalRepo",
                "Logged",
                "UserRepo",
            ),
            implementations(nth(setup(), "Repo")),
        )
    }

    @Test
    fun `implementations of a method`() {
        val file = setup()
        assertEquals(
            listOf(
                "CachedRepo.find",
                "Level.find",
                "LocalRepo.find",
                "UserRepo.find",
            ),
            implementations(nth(file, "find")),
        )
        assertEquals(
            listOf(
                "Circle.area",
                "Meters.area",
                "Square.area",
            ),
            implementations(nth(file, "area")),
        )
    }

    @Test
    fun `implementations of a sealed class, a mixin and a mixin application`() {
        val file = setup()
        assertEquals(
            listOf("Circle", "Meters", "Square"),
            implementations(nth(file, "Shape")),
        )
        assertEquals(
            listOf("Square", "Tagged"),
            implementations(nth(file, "Named")),
        )
    }

    @Test
    fun `rename from an override renames the base and the other overrides`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "api.dart",
                "abstract class Api { void <ref>run(); }\nclass Other implements Api { void <ref>run() {} }\n"
                + "void g(Api a) => a.<ref>run();",
            ),
            TestFile(
                "impl.dart",
                "import 'api.dart';\nclass Impl implements Api { @override void <caret>run() {} }\nvoid f(Impl i) "
                + "=> i.<ref>run();",
            ),
        )
    }

    @Test
    fun `rename from the base renames the overrides and their calls`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "impl.dart",
                "import 'api.dart';\nclass Impl implements Api { void <ref>run() {} }\nclass Sub extends Impl { "
                + "void <ref>run() {} }\n"
                + "void f(Sub s, Impl i) { s.<ref>run(); i.<ref>run(); }",
            ),
            TestFile(
                "api.dart",
                "abstract class Api { void <caret>run(); }\nvoid g(Api a) => a.<ref>run();",
            ),
        )
    }

    @Test
    fun `rename of a field renames the accessors overriding it`() {
        myFixture.checkRename(
            "size",
            "width",
            TestFile(
                "a.dart",
                "class Base { int <ref>size = 0; }\nclass Impl extends Base { int get <ref>size => 1; set "
                + "<caret>size(int v) {} }\n"
                + "void f(Impl i, Base b) { i.<ref>size = b.<ref>size; }",
            ),
        )
    }

    @Test
    fun `rename of a getter renames its setter and the overrides of both`() {
        myFixture.checkRename(
            "size",
            "width",
            TestFile(
                "a.dart",
                "abstract class Api { int get <caret>size; set <ref>size(int v); }\nclass Impl extends Api { set "
                + "<ref>size(int v) {} }\n"
                + "void f(Impl i) { i.<ref>size = 1; }",
            ),
        )
    }

    @Test
    fun `rename of a getter renames the fields implementing it, their parameters and named arguments`() {
        myFixture.checkRename(
            "size",
            "width",
            TestFile(
                "a.dart",
                "abstract class Api { int get <caret>size; }\nclass Impl implements Api { final int <ref>size; "
                + "Impl({required "
                + "this.<ref>size}); }\nint f(Api a) => a.<ref>size + Impl(<ref>size: 1).<ref>size;",
            ),
        )
    }

    @Test
    fun `rename of a getter renames the parameters of the field that overrides it`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.dart",
                "abstract class A { int get <caret>run; }\nclass B implements A { @override final int <ref>run; "
                + "B({required this.<ref>run}); }\nvar b = B(<ref>run: 1);",
            ),
        )
    }

    @Test
    fun `rename of a member of two supertypes renames both`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.dart",
                "abstract class A { void <ref>run(); }\nabstract class B { void <ref>run(); }\n"
                + "class C implements A, B { void <caret>run() {} }\nclass D implements B { void <ref>run() {} }\n"
                + "void f(B b) => b.<ref>run();",
            ),
        )
    }

    @Test
    fun `rename of a private member leaves the same name of another library`() {
        myFixture.checkRename(
            "_run",
            "_start",
            TestFile(
                "impl.dart",
                "import 'api.dart';\nclass Impl extends Api { void _run() {} }",
            ),
            TestFile(
                "api.dart",
                "class Api { void <caret>_run() {} }\nclass Local extends Api { void <ref>_run() {} }",
            ),
        )
    }

    @Test
    fun `usages of a member include its overrides, down the chain`() {
        val file = setup()
        assertEquals(
            4,
            ReferencesSearch.search(nth(file, "find")).findAll().size,
        )
        assertEquals(
            3,
            myFixture.findUsages(nth(file, "area")).size,
        )
    }

    private fun implementations(element: DartName): List<String> {
        return implementations(element) { label(it as DartName) }
    }

    /** `UserRepo` for a type, `UserRepo.find` for a member, `UserRepo.find=` for a setter. */
    private fun label(name: DartName): String {
        val declaration = name.declaration
        if (declaration.elementType in DartResolver.CLASSES) return name.text
        val setter = "="
            .takeIf { declaration.elementType == E.SETTER_DECLARATION }
            .orEmpty()
        return "${DartInheritance.ownerOf(name)?.text}.${name.text}$setter"
    }

    private fun nth(
        file: PsiFile,
        name: String,
        index: Int = 0,
    ): DartName {
        return PsiTreeUtil.findChildrenOfType(file, DartName::class.java).filter { it.name == name }[index]
    }

    private fun overridden(name: DartName): List<String> {
        return DartInheritance
            .overridden(name)
            .filterIsInstance<DartName>()
            .map(::label)
    }

    @IgnorableReturnValue
    private fun setup(): PsiFile {
        myFixture.addFileToProject("impl.dart", impl)
        return myFixture.addFileToProject("api.dart", api)
    }
}

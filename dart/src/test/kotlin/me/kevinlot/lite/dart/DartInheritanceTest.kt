package me.kevinlot.lite.dart

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.psi.PsiFile
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.implementations
import me.kevinlot.lite.dart.upstream.DartTokenTypes as T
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
    fun `a field is implemented by a setter`() = assertEquals(listOf("Square.name="), implementations(nth(setup(), "name")))

    @Test
    fun `a getter is implemented by a getter or a field, not by a method`() {
        assertEquals(listOf("CachedRepo.size", "LocalRepo.size", "UserRepo.size"), implementations(nth(setup(), "size")))
    }

    @Test
    fun `a name that overrides nothing has no reference`() {
        setup()
        val file = myFixture.configureFromTempProjectFile("impl.dart")
        listOf(nth(file, "_log"), nth(file, "count"), nth(file, "size", 2), nth(file, "UserRepo"), nth(file, "repo"), nth(file, "low"))
            .forEach { assertNull(it.text, it.reference) }
    }

    @Test
    fun `a private member is implemented in its library only`() {
        assertEquals(listOf("LocalRepo._log"), implementations(nth(setup(), "_log")))
    }

    @Test
    fun `a setter is implemented by a setter or a field that is not final`() {
        assertEquals(listOf("LocalRepo.limit", "Logged.limit=", "UserRepo.limit"), implementations(nth(setup(), "limit")))
    }

    @Test
    fun `a type argument is no supertype`() = assertEquals(listOf("Tagged"), implementations(nth(setup(), "User")))

    @Test
    fun `an override of a member of a package`() {
        check(
            TestFile("packages/shapes/lib/shapes.dart", "abstract class State<T> { Object <def>build(Object context); }"),
            TestFile(
                "lib/main.dart",
                "import 'package:shapes/shapes.dart';\nclass _Home extends State<int> { Object <ref>build(Object context) => 0; }",
            ),
            *sdk,
        )
    }

    @Test
    fun `an override of a member of the SDK`() {
        assertEquals(listOf("String toString"), found("class A { String <ref>toString() => 'a'; }"))
    }

    @Test
    fun `an override points to the nearest member it overrides`() {
        setup()
        val file = myFixture.configureFromTempProjectFile("impl.dart")
        assertEquals(listOf("Repo.find"), overridden(nth(file, "find")))
        assertEquals(listOf("UserRepo.find"), overridden(nth(file, "find", 1)))
        assertEquals(listOf("UserRepo.size"), overridden(nth(file, "size", 1)))
        assertEquals(listOf("Repo.limit="), overridden(nth(file, "limit")))
        assertEquals(listOf("UserRepo.limit"), overridden(nth(file, "limit", 1)))
        assertEquals(listOf("UserRepo.limit"), overridden(nth(file, "limit", 2)))
        assertEquals(listOf("Named.name"), overridden(nth(file, "name")))
    }

    @Test
    fun `click on an operator goes to the one of the same arity`() {
        one("class V { V operator -() => this; V operator <def>-(V o) => o; }\nclass W extends V { V operator <ref>-(V o) => o; }")
    }

    @Test
    fun `click on an override goes through the declaration action`() {
        myFixture.configureByText("a.dart", "abstract class Api { void run(); }\nclass Impl implements Api { void ru<caret>n() {} }")
        val targets = GotoDeclarationAction.findAllTargetElements(project, myFixture.editor, myFixture.caretOffset)
        assertEquals(listOf("void run();"), targets.map { it.parent.text })
    }

    @Test
    fun `click on an override goes to the getter a field implements`() {
        one("abstract class Api { int get <def>size; }\nclass Impl extends Api { final int <ref>size = 0; }")
    }

    @Test
    fun `click on an override goes to the member of another file`() {
        check(
            TestFile("api.dart", "abstract class Repo<T> { T <def>find(String id); }"),
            TestFile(
                "main.dart",
                "import 'api.dart';\nclass A {}\nclass Impl implements Repo<A> { @override A <ref>find(String id) => A(); }",
            ),
        )
    }

    @Test
    fun `implementations of a generic interface are found through extends, implements and on`() {
        assertEquals(listOf("CachedRepo", "Level", "LocalRepo", "Logged", "UserRepo"), implementations(nth(setup(), "Repo")))
    }

    @Test
    fun `implementations of a method`() {
        val file = setup()
        assertEquals(listOf("CachedRepo.find", "Level.find", "LocalRepo.find", "UserRepo.find"), implementations(nth(file, "find")))
        assertEquals(listOf("Circle.area", "Meters.area", "Square.area"), implementations(nth(file, "area")))
    }

    @Test
    fun `implementations of a sealed class, a mixin and a mixin application`() {
        val file = setup()
        assertEquals(listOf("Circle", "Meters", "Square"), implementations(nth(file, "Shape")))
        assertEquals(listOf("Square", "Tagged"), implementations(nth(file, "Named")))
    }

    @Test
    fun `rename from an override renames the base and the other overrides`() {
        myFixture.addFileToProject(
            "api.dart",
            "abstract class Api { void run(); }\nclass Other implements Api { void run() {} }\nvoid g(Api a) => a.run();",
        )
        myFixture.configureByText(
            "impl.dart",
            "import 'api.dart';\nclass Impl implements Api { @override void ru<caret>n() {} }\nvoid f(Impl i) => i.run();",
        )
        myFixture.renameElementAtCaret("start")
        myFixture.checkResult("import 'api.dart';\nclass Impl implements Api { @override void start() {} }\nvoid f(Impl i) => i.start();")
        assertEquals(
            "abstract class Api { void start(); }\nclass Other implements Api { void start() {} }\nvoid g(Api a) => a.start();",
            psiManager.findFile(myFixture.findFileInTempDir("api.dart"))?.text,
        )
    }

    @Test
    fun `rename from the base renames the overrides and their calls`() {
        myFixture.addFileToProject(
            "impl.dart",
            "import 'api.dart';\nclass Impl implements Api { void run() {} }\nclass Sub extends Impl { void run() {} }\n"
            + "void f(Sub s, Impl i) { s.run(); i.run(); }",
        )
        myFixture.configureByText("api.dart", "abstract class Api { void ru<caret>n(); }\nvoid g(Api a) => a.run();")
        myFixture.renameElementAtCaret("start")
        myFixture.checkResult("abstract class Api { void start(); }\nvoid g(Api a) => a.start();")
        assertEquals(
            "import 'api.dart';\nclass Impl implements Api { void start() {} }\nclass Sub extends Impl { void start() {} }\n"
            + "void f(Sub s, Impl i) { s.start(); i.start(); }",
            psiManager.findFile(myFixture.findFileInTempDir("impl.dart"))?.text,
        )
    }

    @Test
    fun `rename of a field renames the accessors overriding it`() {
        myFixture.configureByText(
            "a.dart",
            "class Base { int size = 0; }\nclass Impl extends Base { int get size => 1; set si<caret>ze(int v) {} }\n"
            + "void f(Impl i, Base b) { i.size = b.size; }",
        )
        myFixture.renameElementAtCaret("width")
        myFixture.checkResult(
            "class Base { int width = 0; }\nclass Impl extends Base { int get width => 1; set width(int v) {} }\n"
            + "void f(Impl i, Base b) { i.width = b.width; }",
        )
    }

    @Test
    fun `rename of a getter renames its setter and the overrides of both`() {
        myFixture.configureByText(
            "a.dart",
            "abstract class Api { int get si<caret>ze; set size(int v); }\nclass Impl extends Api { set size(int v) {} }\n"
            + "void f(Impl i) { i.size = 1; }",
        )
        myFixture.renameElementAtCaret("width")
        myFixture.checkResult(
            "abstract class Api { int get width; set width(int v); }\nclass Impl extends Api { set width(int v) {} }\n"
            + "void f(Impl i) { i.width = 1; }",
        )
    }

    @Test
    fun `rename of a getter renames the fields implementing it, their parameters and named arguments`() {
        myFixture.configureByText(
            "a.dart",
            "abstract class Api { int get si<caret>ze; }\n"
            + "class Impl implements Api { final int size; Impl({required this.size}); }\nint f(Api a) => a.size + Impl(size: 1).size;",
        )
        myFixture.renameElementAtCaret("width")
        myFixture.checkResult(
            "abstract class Api { int get width; }\nclass Impl implements Api { final int width; Impl({required this.width}); }\n"
            + "int f(Api a) => a.width + Impl(width: 1).width;",
        )
    }

    @Test
    fun `rename of a private member leaves the same name of another library`() {
        myFixture.addFileToProject("impl.dart", "import 'api.dart';\nclass Impl extends Api { void _run() {} }")
        myFixture.configureByText("api.dart", "class Api { void _ru<caret>n() {} }\nclass Local extends Api { void _run() {} }")
        myFixture.renameElementAtCaret("_start")
        myFixture.checkResult("class Api { void _start() {} }\nclass Local extends Api { void _start() {} }")
        assertEquals(
            "import 'api.dart';\nclass Impl extends Api { void _run() {} }",
            psiManager.findFile(myFixture.findFileInTempDir("impl.dart"))?.text,
        )
    }

    @Test
    fun `usages of a member include its overrides, down the chain`() {
        val file = setup()
        assertEquals(4, ReferencesSearch.search(nth(file, "find")).findAll().size)
        assertEquals(3, myFixture.findUsages(nth(file, "area")).size)
    }

    private fun implementations(element: DartName): List<String> = implementations(element) { label(it as DartName) }

    /** `UserRepo` for a type, `UserRepo.find` for a member, `UserRepo.find=` for a setter. */
    private fun label(name: DartName): String {
        val declaration = name.declaration
        if (declaration.elementType in DartResolver.CLASSES) return name.text
        val setter = "="
            .takeIf { declaration.elementType == T.SETTER_DECLARATION }
            .orEmpty()
        return "${DartInheritance.ownerOf(name)?.let { DartType(it).name }}.${name.text}$setter"
    }

    private fun nth(
        file: PsiFile,
        name: String,
        index: Int = 0,
    ): DartName = PsiTreeUtil.findChildrenOfType(file, DartName::class.java).filter { it.name == name }[index]

    private fun overridden(name: DartName): List<String> = DartInheritance.overridden(name).map(::label)

    @IgnorableReturnValue
    private fun setup(): PsiFile {
        myFixture.addFileToProject("impl.dart", impl)
        return myFixture.addFileToProject("api.dart", api)
    }
}

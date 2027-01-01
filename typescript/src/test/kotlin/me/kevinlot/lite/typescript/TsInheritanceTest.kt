package me.kevinlot.lite.typescript

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.core.implementations
import me.kevinlot.lite.typescript.ide.TsRefactoringSupportProvider
import me.kevinlot.lite.typescript.psi.TsClass
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Supertypes and overrides: Go to Implementation, the reference of an overriding name, Find Usages and rename through
 * the chain.
 */
@RunWith(JUnit4::class)
class TsInheritanceTest : TsTestCase() {
    private val api = """
        export interface Repo<T> {
            size: number;
            find(id: string): T;
        }
        export interface CachedRepo<T> extends Repo<T> { evict(): void; }
        """
        .trimIndent()

    private val impl = """
        import { CachedRepo, Repo } from './api';
        export class User { id = ''; }
        export abstract class BaseRepo implements Repo<User> {
            size = 0;
            abstract find(id: string): User;
        }
        export class DbRepo extends BaseRepo {
            find(id: string): User { return new User(); }
        }
        export class MemoryRepo implements CachedRepo<User> {
            get size() { return 1; }
            find(id: string) { return new User(); }
            evict() {}
        }
        export class Holder { repos: Repo<User>[] = []; }
        export function first(repo: Repo<User>, db: DbRepo) { return repo.find('1') ?? db.find('2'); }
        """
        .trimIndent()

    @Test
    fun `a member in a cycle of types does not override itself`() {
        val file = myFixture.configureByText(
            "a.ts",
            "class A extends B {\n  run() {}\n}\nclass B extends A {}\n",
        )
        assertNull(file.member("A", "run").reference?.resolve())
    }

    @Test
    fun `a name that overrides nothing has no reference`() {
        setup()
        val file = implFile()
        assertNull(file.member("User", "id").reference)
        assertNull(file.member("Holder", "repos").reference)
        assertNull(file.type("DbRepo").reference)
    }

    @Test
    fun `a private member is not renamed as a local variable`() {
        val file = myFixture.configureByText(
            "a.ts",
            "class A { private get run() { const size = 1; return size } private set run(v: number) {} }",
        )
        val support = TsRefactoringSupportProvider()
        assertFalse(support.isInplaceRenameAvailable(file.member("A", "run"), null))
        val size = PsiTreeUtil
            .findChildrenOfType(file, TsNamedDecl::class.java)
            .first { it.name == "size" }
        assertTrue(support.isInplaceRenameAvailable(size, null))
    }

    @Test
    fun `an overriding name points to the member of the nearest supertype`() {
        setup()
        val file = implFile()
        assertEquals(
            listOf("BaseRepo.find"),
            overridden(file.member("DbRepo", "find")),
        )
        assertEquals(
            listOf("Repo.find"),
            overridden(file.member("BaseRepo", "find")),
        )
        assertEquals(
            listOf("Repo.find"),
            overridden(file.member("MemoryRepo", "find")),
        )
        assertEquals(
            listOf("Repo.size"),
            overridden(file.member("MemoryRepo", "size")),
        )
        assertEquals(
            listOf("CachedRepo.evict"),
            overridden(file.member("MemoryRepo", "evict")),
        )
    }

    @Test
    fun `click on an overriding name goes to the overridden member`() {
        setup()
        implFile()
        myFixture
            .editor
            .caretModel
            .moveToOffset(myFixture.file.text.indexOf("evict") + 1)
        val targets = GotoDeclarationAction.findAllTargetElements(
            project,
            myFixture.editor,
            myFixture.caretOffset,
        )
        assertEquals(
            listOf("CachedRepo.evict"),
            targets.map(::label),
        )
    }

    @Test
    fun `implementations in a cycle of types`() {
        val file = myFixture.configureByText(
            "a.ts",
            "class A extends B {\n  run() {}\n}\nclass B extends A {}\n",
        )
        assertEquals(
            listOf("A", "B"),
            implementations(file.type("A")),
        )
    }

    @Test
    fun `implementations of a class are its subclasses, not the users of the type`() {
        setup()
        assertEquals(
            listOf("DbRepo"),
            implementations(implFile().type("BaseRepo")),
        )
        assertEmpty(implementations(implFile().type("User")))
    }

    @Test
    fun `implementations of an abstract member`() {
        setup()
        assertEquals(
            listOf("DbRepo.find"),
            implementations(implFile().member("BaseRepo", "find")),
        )
        assertEmpty(implementations(
            implFile().member("DbRepo", "find"),
        ))
    }

    @Test
    fun `implementations of an interface are its classes and interfaces, transitively`() {
        val file = setup()
        assertEquals(
            listOf(
                "BaseRepo",
                "CachedRepo",
                "DbRepo",
                "MemoryRepo",
            ),
            implementations(file.type("Repo")),
        )
        assertEquals(
            listOf("MemoryRepo"),
            implementations(file.type("CachedRepo")),
        )
    }

    @Test
    fun `implementations of an interface member`() {
        val file = setup()
        assertEquals(
            listOf(
                "BaseRepo.find",
                "DbRepo.find",
                "MemoryRepo.find",
            ),
            implementations(file.member("Repo", "find")),
        )
        assertEquals(
            listOf("BaseRepo.size", "MemoryRepo.size"),
            implementations(file.member("Repo", "size")),
        )
        assertEquals(
            listOf("MemoryRepo.evict"),
            implementations(file.member("CachedRepo", "evict")),
        )
    }

    @Test
    fun `object literal annotated with the interface`() {
        val file = myFixture.configureByText(
            "a.ts",
            "interface Api {\n  run(): void;\n  name: string;\n}\nconst local: Api = { run() {}, name: 'x' };\n",
        )
        assertEquals(
            listOf("local"),
            implementations(file.type("Api")),
        )
        assertEquals(
            listOf("local.run"),
            implementations(file.member("Api", "run")),
        )
        assertEquals(
            listOf("local.name"),
            implementations(file.member("Api", "name")),
        )
        val run = PsiTreeUtil
            .findChildrenOfType(file, TsNamedDecl::class.java)
            .last { it.name == "run" }
        assertSame(
            file.member("Api", "run"),
            run.reference?.resolve(),
        )
    }

    @Test
    fun `plain javascript subclass`() {
        val base = myFixture.addFileToProject(
            "a.js",
            "export class A {\n  run() {}\n  stop() {}\n}\n",
        )
        val sub = myFixture.addFileToProject(
            "b.js",
            "import { A } from './a';\nexport class B extends A {\n  run() {}\n}\nnew B().run();\n",
        )
        assertEquals(
            listOf("B"),
            implementations(base.type("A")),
        )
        assertEquals(
            listOf("B.run"),
            implementations(base.member("A", "run")),
        )
        assertEmpty(implementations(
            base.member("A", "stop"),
        ))
        assertSame(
            base.member("A", "run"),
            sub.member("B", "run").reference?.resolve(),
        )
    }

    @Test
    fun `private members and constructors override nothing`() {
        val file = myFixture.configureByText(
            "a.ts",
            "class A {\n  constructor() {}\n  private cache = 1;\n  #key = 1;\n}\n"
            + "class B extends A {\n  constructor() { super(); }\n  cache = 2;\n  #key = 2;\n}\n",
        )
        assertEmpty(implementations(
            file.member("A", "constructor"),
        ))
        assertEmpty(implementations(
            file.member("A", "cache"),
        ))
        assertEmpty(implementations(
            file.member("A", "#key"),
        ))
        assertNull(file.member("B", "constructor").reference)
        assertNull(file.member("B", "cache").reference)
    }

    @Test
    fun `rename from a class of a member of the second part of an interface`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "interface A { stop(): void }\ninterface A { <ref>run(): void }\nclass C implements A { stop() {} "
                + "<caret>run() {} }",
            ),
        )
    }

    @Test
    fun `rename from an override renames the whole chain`() {
        val marked = impl.replace("find", "<ref>find")
        myFixture.checkRename(
            "find",
            "get",
            TestFile(
                "api.ts",
                api.replace("find", "<ref>find"),
            ),
            TestFile(
                "impl.ts",
                marked.replace(
                    "<ref>find(id: string): User {",
                    "<caret>find(id: string): User {",
                ),
            ),
        )
    }

    @Test
    fun `rename from the interface renames every override and call`() {
        myFixture.checkRename(
            "find",
            "get",
            TestFile(
                "api.ts",
                api.replace("find", "<caret>find"),
            ),
            TestFile(
                "impl.ts",
                impl.replace("find", "<ref>find"),
            ),
        )
    }

    @Test
    fun `rename from the interface renames the object literal`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "interface Api { <caret>run(): void; }\nconst local: Api = { <ref>run() {} };\nlocal.<ref>run();\n",
            ),
        )
    }

    @Test
    fun `rename of a getter renames its setter`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "class A { get <caret>run() { return 1 } set <ref>run(v: number) {} }\nnew A().<ref>run = 2",
            ),
        )
    }

    @Test
    fun `rename of a member of an interface in two parts`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "interface A { <caret>run(a: string): void }\ninterface A { <ref>run(a: number): void }\nfunction "
                + "f(a: A) { a.<ref>run(2) }",
            ),
        )
    }

    @Test
    fun `rename of a member of the second part of an interface`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "interface A { stop(): void }\ninterface A { <caret>run(): void }\nclass C implements A { stop() {} "
                + "<ref>run() {} }",
            ),
        )
    }

    @Test
    fun `rename of a member of two supertypes renames both`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "interface A { <ref>run(): void }\ninterface B { <ref>run(): void }\n"
                + "class C implements A, B { <caret>run() {} }\nclass D implements B { <ref>run() {} }\n"
                + "function f(b: B) { b.<ref>run() }",
            ),
        )
    }

    @Test
    fun `rename of a member renames the constructor parameter that declares it`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "interface A { <caret>run: string }\nclass C implements A { constructor(readonly <ref>run: string) "
                + "{} }\nnew C('').<ref>run",
            ),
        )
    }

    @Test
    fun `rename of a member that overrides nothing keeps the same name elsewhere`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "class A {\n  <caret>run() {}\n}\nclass B {\n  run() {}\n}\nnew A().<ref>run();\nnew B().run();\n",
            ),
        )
    }

    @Test
    fun `rename of a private constructor parameter renames its uses`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "class A { constructor(private <caret>run: string) { <ref>run.trim() } m() { return this.<ref>run } "
                + "}\nclass B { constructor(run: string) {} }",
            ),
        )
    }

    @Test
    fun `rename of a private setter renames its getter`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "class A { private get <ref>run() { return 1 } private set <caret>run(v: number) {} }\nclass B "
                + "extends A { run() {} }",
            ),
        )
    }

    @Test
    fun `rename of a public constructor parameter reaches another file`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "export class A { constructor(public <caret>run: string) {} }",
            ),
            TestFile(
                "b.ts",
                "import { A } from './a'\nnew A('').<ref>run",
            ),
        )
    }

    @Test
    fun `rename of an overload renames the other ones`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "class A { <ref>run(a: string): void; <ref>run(a: number): void; <caret>run(a: any) {} }\nnew "
                + "A().<ref>run(2)",
            ),
        )
    }

    @Test
    fun `rename through the supertype of the second part of an interface`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.ts",
                "interface Z { <ref>run(): void }\ninterface A { stop(): void }\ninterface A extends Z { }\nclass C "
                + "implements A { stop() {} <caret>run() {} }",
            ),
        )
    }

    @Test
    fun `static and instance members do not override each other`() {
        val file = myFixture.configureByText(
            "a.ts",
            "class A {\n  static make() {}\n  make() {}\n}\nclass B extends A {\n  static make() {}\n}\nclass C "
            + "extends A {\n  make() "
            + "{}\n}\n",
        )
        assertEquals(
            listOf("B.make"),
            implementations(file.member("A", "make", 0)),
        )
        assertEquals(
            listOf("C.make"),
            implementations(file.member("A", "make", 1)),
        )
        assertSame(
            file.member("A", "make", 0),
            file.member("B", "make").reference?.resolve(),
        )
        assertSame(
            file.member("A", "make", 1),
            file.member("C", "make").reference?.resolve(),
        )
    }

    @Test
    fun `usages of a base member include its overrides`() {
        val file = setup()
        val usages = ReferencesSearch
            .search(file.member("Repo", "find"))
            .findAll()
            .map { it.element }
        assertEquals(
            listOf(
                "BaseRepo.find",
                "DbRepo.find",
                "MemoryRepo.find",
            ),
            usages.filterIsInstance<TsNamedDecl>().map(::label).sorted(),
        )
        assertEquals(
            listOf("repo.find"),
            usages.filter { it !is TsNamedDecl }.map { it.text },
        )
        val overrides = ReferencesSearch
            .search(implFile().member("BaseRepo", "find"))
            .findAll()
            .map { it.element }
        assertEquals(
            listOf("DbRepo.find"),
            overrides.filterIsInstance<TsNamedDecl>().map(::label),
        )
    }

    private fun implementations(element: PsiElement): List<String> {
        return implementations(element, ::label)
    }

    @IgnorableReturnValue
    private fun implFile(): PsiFile {
        return myFixture.configureFromTempProjectFile("impl.ts")
    }

    private fun label(element: PsiElement): String {
        val name = (element as PsiNamedElement).name
        if (element is TsClass || element.parent?.parent is PsiFile) return "$name"
        return "${(element.parent.parent as PsiNamedElement).name}.$name"
    }

    private fun overridden(member: PsiElement): List<String> {
        return (member.reference as? PsiPolyVariantReference)
            ?.multiResolve(false)
            .orEmpty()
            .mapNotNull { it.element }
            .map(::label)
    }

    @IgnorableReturnValue
    private fun setup(): PsiFile {
        myFixture.addFileToProject("impl.ts", impl)
        return myFixture.addFileToProject("api.ts", api)
    }

    private fun PsiElement.member(
        type: String,
        name: String,
        index: Int = 0,
    ): TsNamedDecl {
        return type(type).members.filterIsInstance<TsNamedDecl>().filter { it.name == name }[index]
    }

    private fun PsiElement.type(name: String): TsClass {
        return PsiTreeUtil
            .findChildrenOfType(this, TsClass::class.java)
            .first { it.name == name }
    }
}

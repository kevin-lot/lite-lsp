package me.kevinlot.lite.rust

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.core.implementations
import me.kevinlot.lite.core.tempPsi
import me.kevinlot.lite.rust.parser.RsElementTypes
import me.kevinlot.lite.rust.psi.RsImplItem
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.ancestor
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Traits and impls: Go to Implementation, an implementing item to the trait item, usages and rename through both. */
@RunWith(JUnit4::class)
class RsInheritanceTest : BasePlatformTestCase() {
    private val api = """
        pub trait Shape {
            const SIDES: u32;
            type Unit;
            fn area(&self) -> f64;
            fn name(&self) -> u8 { 0 }
        }
        pub trait Solid: Shape { fn volume(&self) -> f64; }
        pub trait Cube: Solid {}
        pub trait Convert<T> { fn convert(&self) -> T; }
        pub fn total<S: Shape>(s: &S) -> f64 { s.area() }
        """
        .trimIndent()

    private val shapes = """
        use crate::api::{Convert, Shape, Solid};
        pub struct Square;
        impl Square {
            fn area(&self) -> f64 { 0.0 }
            fn name() {}
        }
        impl Shape for Square {
            const SIDES: u32 = 4;
            type Unit = u8;
            fn area(&self) -> f64 { 1.0 }
        }
        impl Solid for Square { fn volume(&self) -> f64 { 1.0 } }
        pub struct Wrap<T>(T);
        impl<T> Convert<T> for Wrap<T> { fn convert(&self) -> T { todo!() } }
        impl<T> crate::api::Shape for Wrap<T>
        where
            T: Shape,
        {
            const SIDES: u32 = 0;
            type Unit = T;
            fn area(&self) -> f64 { 2.0 }
            fn name(&self) -> u8 { 1 }
        }
        pub enum Kind { Flat }
        impl Kind { fn convert(&self) {} }
        impl Convert<Square> for Kind { fn convert(&self) -> Square { Square } }
        fn holder(_: &dyn Shape, _: Vec<Box<dyn Convert<Kind>>>) {}
        """
        .trimIndent()

    private val renamedImpl = """
        use crate::api::Api;
        pub struct A;
        pub struct B<T>(T);
        pub struct Other;
        impl Api for A { fn <ref>run(&self) {} }
        impl<T> Api for B<T> { fn <ref>run(&self) {} }
        impl Other { fn run(&self) {} }
        fn f(a: A, b: B<u8>, o: Other, d: &dyn Api) {
            a.<ref>run(); b.<ref>run(); o.run(); d.<ref>run();
            Api::<ref>run(&a); <A as Api>::<ref>run(&a);
        }
        """
        .trimIndent()

    private val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture)
        }

    @Test
    fun `an impl block is listed by its header and opens on impl`() {
        val code = "trait Tr<T> {}\nstruct S;\n/// doc\n#[cfg(test)]\nunsafe impl<T>\n    Tr<T> for S\nwhere T: Copy {}"
        val file = myFixture.configureByText("lib.rs", code)
        val impl = DefinitionsScopedSearch.search(file.named("Tr")).findAll().single() as RsImplItem
        assertEquals(
            "impl<T> Tr<T> for S where T: Copy",
            impl.presentation.presentableText,
        )
        assertEquals(
            "lib.rs",
            impl.presentation.locationString,
        )
        assertEquals(
            file.text.indexOf("impl"),
            impl.textOffset,
        )
    }

    @Test
    fun `click on an implementing function goes to the trait function`() {
        myFixture.configureByText(
            "lib.rs",
            "trait Api { fn run(&self); }\nstruct Impl;\nimpl Api for Impl { fn ru<caret>n(&self) {} }",
        )
        val targets = GotoDeclarationAction.findAllTargetElements(
            project,
            myFixture.editor,
            myFixture.caretOffset,
        )
        assertEquals(
            listOf("fn run(&self);"),
            targets.map { it.text },
        )
    }

    @Test
    fun `function missing from the trait resolves to nothing`() {
        resolve.none(TestFile(
            "src/lib.rs",
            "trait Tr { fn run(&self); } struct S; impl Tr for S { fn <ref>walk(&self) {} }",
        ))
    }

    @Test
    fun `implementations in a cycle of types`() {
        val file = myFixture.configureByText("a.rs", "trait A: B {}\ntrait B: A {}")
        assertEquals(
            listOf("trait B: A"),
            implementations(file.named("A")),
        )
    }

    @Test
    fun `implementations of a default function`() {
        val name = setup().named("name")
        assertEquals(
            listOf("impl<T> crate::api::Shape for Wrap<T> where T: Shape, :: fn name(&self) -> u8"),
            memberImplementations(name),
        )
    }

    @Test
    fun `implementations of a generic trait function`() {
        val convert = setup().named("convert")
        val expected = listOf(
            "impl Convert<Square> for Kind :: fn convert(&self) -> Square",
            "impl<T> Convert<T> for Wrap<T> :: fn convert(&self) -> T",
        )
        assertEquals(expected, memberImplementations(convert))
    }

    @Test
    fun `implementations of a generic trait leave out its type arguments and bounds`() {
        val convert = setup().named("Convert")
        assertEquals(
            listOf(
                "impl Convert<Square> for Kind",
                "impl<T> Convert<T> for Wrap<T>",
            ),
            implementations(convert),
        )
    }

    @Test
    fun `implementations of a struct and an enum are their impl blocks`() {
        setup()
        val file = shapesFile()
        assertEquals(
            listOf(
                "impl Shape for Square",
                "impl Solid for Square",
                "impl Square",
            ),
            implementations(file.named("Square")),
        )
        assertEquals(
            listOf(
                "impl Convert<Square> for Kind",
                "impl Kind",
            ),
            implementations(file.named("Kind")),
        )
        val wrap = listOf(
            "impl<T> Convert<T> for Wrap<T>",
            "impl<T> crate::api::Shape for Wrap<T> where T: Shape,",
        )
        assertEquals(
            wrap,
            implementations(file.named("Wrap")),
        )
    }

    @Test
    fun `implementations of a trait are its impl blocks and sub-traits`() {
        val shape = setup().named("Shape")
        val expected = listOf(
            "impl Shape for Square",
            "impl<T> crate::api::Shape for Wrap<T> where T: Shape,",
            "pub trait Cube: Solid",
            "pub trait Solid: Shape",
        )
        assertEquals(expected, implementations(shape))
    }

    @Test
    fun `implementations of a trait function skip the inherent one`() {
        val area = setup().named("area")
        val expected = listOf(
            "impl Shape for Square :: fn area(&self) -> f64",
            "impl<T> crate::api::Shape for Wrap<T> where T: Shape, :: fn area(&self) -> f64",
        )
        assertEquals(expected, memberImplementations(area))
    }

    @Test
    fun `implementations of a trait honour the scope`() {
        val shape = setup().named("Shape")
        val onlyApi = GlobalSearchScope.fileScope(shape.containingFile)
        val found = DefinitionsScopedSearch
            .search(shape, onlyApi)
            .findAll()
            .map(::header)
            .sorted()
        assertEquals(
            listOf(
                "pub trait Cube: Solid",
                "pub trait Solid: Shape",
            ),
            found,
        )
    }

    @Test
    fun `implementations of a union`() {
        val file = myFixture.configureByText(
            "lib.rs",
            "union Bits { a: u32, b: f32 }\nimpl Bits { fn zero() {} }",
        )
        assertEquals(
            listOf("impl Bits"),
            implementations(file.named("Bits")),
        )
    }

    @Test
    fun `implementations of an associated const and type`() {
        val file = setup()
        val impls = listOf(
            "impl Shape for Square",
            "impl<T> crate::api::Shape for Wrap<T> where T: Shape,",
        )
        assertEquals(
            listOf(
                "${impls[0]} :: const SIDES: u32",
                "${impls[1]} :: const SIDES: u32",
            ),
            memberImplementations(file.named("SIDES")),
        )
        assertEquals(
            listOf(
                "${impls[0]} :: type Unit",
                "${impls[1]} :: type Unit",
            ),
            memberImplementations(file.named("Unit")),
        )
    }

    @Test
    fun `implementing const points to the trait const`() {
        resolve.check(TestFile(
            "src/lib.rs",
            "trait Tr { const <def>N: u8; fn N() {} } struct S; impl Tr for S { const <ref>N: u8 = 1; }",
        ))
    }

    @Test
    fun `implementing function of a generic trait`() {
        resolve.check(TestFile(
            "src/lib.rs",
            "trait Tr<T> { fn <def>get(&self) -> T; } struct W<T>(T); impl<T> Tr<T> for W<T> { fn <ref>get(&self) "
            + "-> T { todo!() } }",
        ))
    }

    @Test
    fun `implementing function points to the trait function`() {
        resolve.check(
            TestFile("src/lib.rs", "mod api; mod imp;"),
            TestFile(
                "src/api.rs",
                "pub trait Shape { fn <def>area(&self); }",
            ),
            TestFile(
                "src/imp.rs",
                "use crate::api::Shape; struct S; impl Shape for S { fn <ref>area(&self) {} }",
            ),
        )
    }

    @Test
    fun `implementing function through an aliased trait`() {
        resolve.check(TestFile(
            "src/lib.rs",
            "mod m { pub trait Tr { fn <def>run(&self); } } use m::Tr as Other; struct S; impl Other for S { fn "
            + "<ref>run(&self) {} }",
        ))
    }

    @Test
    fun `implementing type points to the trait type`() {
        resolve.check(TestFile(
            "src/lib.rs",
            "trait Tr { type <def>Out; } struct S; impl Tr for S { type <ref>Out = u8; }",
        ))
    }

    @Test
    fun `inherent function has no reference to the trait function`() {
        resolve.noReference(TestFile(
            "src/lib.rs",
            "trait Tr { fn run(&self); } struct S; impl S { fn <ref>run(&self) {} } impl Tr for S { fn run(&self) "
            + "{} }",
        ))
    }

    @Test
    fun `inherent items and plain functions have no implementation`() {
        setup()
        val file = shapesFile()
        assertEmpty(implementations(file.named("area")))
        assertEmpty(implementations(file.named("holder")))
    }

    @Test
    fun `rename from an implementation renames the trait and the other implementations`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "src/api.rs",
                "pub trait Api { fn <ref>run(&self); }\npub fn g<T: Api>(t: T) { t.<ref>run(); }",
            ),
            TestFile(
                "src/imp.rs",
                renamedImpl.replace("B<T> { fn <ref>", "B<T> { fn <caret>"),
            ),
            TestFile("src/lib.rs", "mod api; mod imp;"),
        )
    }

    @Test
    fun `rename from the trait renames the implementations and the calls`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "src/api.rs",
                "pub trait Api { fn <caret>run(&self); }\npub fn g<T: Api>(t: T) { t.<ref>run(); }",
            ),
            TestFile("src/imp.rs", renamedImpl),
            TestFile("src/lib.rs", "mod api; mod imp;"),
        )
    }

    @Test
    fun `rename of an associated const from its implementation`() {
        myFixture.checkRename(
            "N",
            "M",
            TestFile(
                "lib.rs",
                "trait Tr { const <ref>N: u8; }\nstruct S;\nimpl Tr for S { const <caret>N: u8 = 1; }\nfn f() { "
                + "S::<ref>N; }",
            ),
        )
    }

    @Test
    fun `rename of an associated type renames its implementations`() {
        myFixture.checkRename(
            "Out",
            "Res",
            TestFile(
                "lib.rs",
                "trait Tr { type <caret>Out; fn get(&self) -> Self::<ref>Out; }\nstruct S;\n"
                + "impl Tr for S { type <ref>Out = u8; fn get(&self) -> u8 { 0 } }",
            ),
        )
    }

    @Test
    fun `rename of an inherent function leaves the trait alone`() {
        myFixture.checkRename(
            "run",
            "go",
            TestFile(
                "lib.rs",
                "trait Tr { fn run(&self); }\nstruct S;\nstruct O;\nimpl Tr for S { fn run(&self) {} }\n"
                + "impl O { fn <caret>run(&self) {} }\nfn f(o: O) { o.<ref>run(); }",
            ),
        )
    }

    @Test
    fun `trait function has no reference`() {
        resolve.noReference(TestFile(
            "src/lib.rs",
            "trait A { fn run(&self); } trait B: A { fn <ref>run(&self); }",
        ))
    }

    @Test
    fun `usages of a trait function include its implementations`() {
        val area = setup().named("area")
        val usages = ReferencesSearch
            .search(area)
            .findAll()
            .map { "${it.element.containingFile.name}:${it.element.text.substringBefore('{').trim()}" }
        assertEquals(
            listOf(
                "api.rs:area()",
                "shapes.rs:fn area(&self) -> f64",
                "shapes.rs:fn area(&self) -> f64",
            ),
            usages.sorted(),
        )
    }

    @Test
    fun `usages of an associated type include its implementations`() {
        val unit = setup().named("Unit")
        assertEquals(
            listOf("shapes.rs", "shapes.rs"),
            ReferencesSearch.search(unit).findAll().map { it.element.containingFile.name },
        )
    }

    @Test
    fun `usages of an inherent function leave out the trait implementations`() {
        setup()
        assertEmpty(ReferencesSearch.search(shapesFile().named("area")).findAll())
    }

    private fun header(element: PsiElement): String {
        return (element as? RsImplItem)?.header ?: element.text.substringBefore('{').trim()
    }

    private fun implementations(element: PsiElement): List<String> {
        return implementations(element, ::header)
    }

    /** `impl header :: item`, to tell the items of one impl block from another's. */
    private fun memberImplementations(element: PsiElement): List<String> {
        return DefinitionsScopedSearch
            .search(element)
            .findAll()
            .map { (
                "${it.ancestor(RsElementTypes.IMPL_ITEM)?.let(::header)} :: "
                + "${it.text.substringBefore('{').substringBefore('=').trim()}"
            ) }
            .sorted()
    }

    @IgnorableReturnValue
    private fun setup(): PsiFile {
        myFixture.addFileToProject("src/lib.rs", "mod api; mod shapes;")
        myFixture.addFileToProject("src/shapes.rs", shapes)
        return myFixture.addFileToProject("src/api.rs", api)
    }

    private fun shapesFile(): PsiFile {
        return myFixture.tempPsi("src/shapes.rs")
    }

    private fun PsiElement.named(
        name: String,
        index: Int = 0,
    ): RsNamedElement {
        return PsiTreeUtil.findChildrenOfType(this, RsNamedElement::class.java).filter { it.name == name }[index]
    }
}

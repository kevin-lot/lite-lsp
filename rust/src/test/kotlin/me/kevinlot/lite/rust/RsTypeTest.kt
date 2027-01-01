package me.kevinlot.lite.rust

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** What the type of an expression tells: the library is a short copy of the real one. */
@RunWith(JUnit4::class)
class RsTypeTest : BasePlatformTestCase() {
    private companion object {
        /** The name alone finds its methods too: a type that is unknown gives two targets. */
        const val OTHER = "struct Q; impl Q { fn m(&self) {} fn x(&self) {} }"
    }

    private val library = """
        enum Option<T> { None, Some(T) }
        enum Result<T, E> { Err(E), Ok(T) }
        struct Arc<T> { data: T }
        struct Box<T: ?Sized>(T);
        struct Enumerate<I> { iter: I }
        struct Global;
        struct Iter<'a, T> { slice: &'a [T] }
        struct Map<I, F> { f: F, iter: I }
        struct Vec<T, A = Global> { alloc: A, items: [T] }
        struct Zip<A, B> { a: A, b: B }
        trait Add<Rhs = Self> { type Output; fn add(self, other: Rhs) -> Self::Output; }
        trait Clone { fn clone(&self) -> Self; }
        trait Deref { type Target: ?Sized; }
        trait FromIterator<A> {}
        trait Future { type Output; }
        trait Index<I> { type Output; }
        trait IntoIterator { type Item; type IntoIter: Iterator<Item = Self::Item>; fn into_iter(self) -> Self::IntoIter; }
        trait Sub<Rhs = Self> { type Output; }
        trait Iterator {
            type Item;
            fn collect<B: FromIterator<Self::Item>>(self) -> B { todo!() }
            fn enumerate(self) -> Enumerate<Self> { todo!() }
            fn map<B, F: FnMut(Self::Item) -> B>(self, f: F) -> Map<Self, F> { todo!() }
            fn next(&mut self) -> Option<Self::Item>;
            fn zip<U: IntoIterator>(self, other: U) -> Zip<Self, U::IntoIter> { todo!() }
        }
        impl<'a, T> IntoIterator for &'a [T] { type Item = &'a T; type IntoIter = Iter<'a, T>; }
        impl<'a, T, A> IntoIterator for &'a Vec<T, A> { type Item = &'a T; type IntoIter = Iter<'a, T>; }
        impl<A: Iterator, B: Iterator> Iterator for Zip<A, B> { type Item = (A::Item, B::Item); }
        impl<B, I: Iterator, F: FnMut(I::Item) -> B> Iterator for Map<I, F> { type Item = B; }
        impl<I: Iterator> IntoIterator for I { type Item = I::Item; type IntoIter = I; }
        impl<I: Iterator> Iterator for Enumerate<I> { type Item = (usize, I::Item); }
        impl<T> Arc<T> { fn new(data: T) -> Arc<T> { todo!() } }
        impl<T> Deref for Arc<T> { type Target = T; }
        impl<T: ?Sized> Deref for Box<T> { type Target = T; }
        impl<T> FromIterator<T> for Vec<T> {}
        impl<T> Option<T> {
            fn and_then<U, F: FnOnce(T) -> Option<U>>(self, f: F) -> Option<U> { todo!() }
            fn as_ref(&self) -> Option<&T> { todo!() }
            fn map<U, F>(self, f: F) -> Option<U> where F: FnOnce(T) -> U { todo!() }
            fn unwrap(self) -> T { todo!() }
        }
        impl<T> [T] {
            fn first(&self) -> Option<&T> { todo!() }
            fn iter(&self) -> Iter<'_, T> { todo!() }
        }
        impl<T, A> Deref for Vec<T, A> { type Target = [T]; }
        impl<T, A> IntoIterator for Vec<T, A> { type Item = T; type IntoIter = IntoIter<T>; }
        impl<T, E> Result<T, E> { fn unwrap(self) -> T { todo!() } }
        impl<T, I> Index<I> for Vec<T> { type Output = T; }
        struct IntoIter<T> { items: [T] }
        use Option::*;
        use Result::*;
        """
        .trimIndent()

    @Test
    fun `a bare star in a group of imports`() {
        typed(
            """
                mod a { pub struct A; impl A { pub fn <def>m(&self) {} } }
                mod b { use crate::{a::*, *}; fn f(a: A) { a.<ref>m(); } }
            """,
        )
    }

    @Test
    fun `a binding with an at sign`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a: A = x; match a { z @ _ => z.<ref>m() } }
            """,
        )
    }

    @Test
    fun `a block`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a = { let z = A { v: 1 }; z }; a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a block with a label`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a = 'a: { if c { break 'a A { v: 1 }; } return; }; a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a bound with a default`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                trait G<Y = A> { fn g(&self) -> Y; }
                fn f<T: G>(t: T) { t.g().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a boxed trait with an impl of its own`() {
        typed(
            """
                trait T {}
                impl dyn T { fn <def>m(&self) {} }
                fn f(a: Box<dyn T>) { a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a break in a block with a label`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a = loop { let b = 'b: { if c { break 1; } break 'b A { v: 1 }; }; b.<ref>m(); }; }
            """,
        )
    }

    @Test
    fun `a break of the outer loop`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { 'b: loop { let a = loop { if c { break 'b; } break A { v: 1 }; }; a.<ref>m(); } }
            """,
        )
    }

    @Test
    fun `a break through a block with a label`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a = loop { let b = 'b: { if c { break A { v: 1 }; } 1 }; }; a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a call of a closure`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let g = || A { v: 1 }; g().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a call of a function in a parameter`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn f(g: fn() -> A) { g().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a call of a function with a bound`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn f<F: Fn(u8) -> A>(g: F) { g(1).<ref>m(); }
            """,
        )
    }

    @Test
    fun `a call with written type arguments`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn make<T>() -> T { todo!() }
                fn main() { make::<A>().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a chain of methods that give self`() {
        typed(
            """
                struct B;
                impl B { fn a(self) -> Self { self } fn <def>x(self) -> Self { self } }
                fn f() { B.a().x().a().<ref>x(); }
            """,
        )
    }

    @Test
    fun `a circle of imports does not lose a name`() {
        typed(
            """
                mod a { use crate::*; pub struct X { pub a: A } }
                mod b { use crate::*; pub struct A; impl A { pub fn <def>m(&self) {} } }
                mod c { pub use super::b::A; }
                pub use a::X;
                pub use c::A;
                fn f(x: X) { x.a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a closure given to a bound`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn run<F: Fn(A)>(f: F) {}
                fn main() { run(|a| a.<ref>m()); }
            """,
        )
    }

    @Test
    fun `a closure given to a where clause`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn run<F>(f: F) where F: FnOnce(&A) {}
                fn main() { run(|a| a.<ref>m()); }
            """,
        )
    }

    @Test
    fun `a closure given to an impl parameter`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn run(f: impl FnOnce(&mut A)) {}
                fn main() { run(|a| { a.<ref>m(); }); }
            """,
        )
    }

    @Test
    fun `a closure with a return`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn run<R>(f: impl FnOnce() -> R) -> R { f() }
                fn main() { run(|| return A { v: 1 }).<ref>m(); }
            """,
        )
    }

    @Test
    fun `a closure with a return in a condition`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn run<R>(f: impl FnOnce() -> R) -> R { f() }
                fn main() { run(|| { if c { return A { v: 1 }; } return x; }).<ref>m(); }
            """,
        )
    }

    @Test
    fun `a closure with a return of an async block`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn run<R>(f: impl FnOnce() -> R) -> R { f() }
                fn main() { run(|| { let t = async { return 1; }; return A { v: 1 }; }).<ref>m(); }
            """,
        )
    }

    @Test
    fun `a collection that the code names with an underscore`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v: Vec<A> = x; let w = v.into_iter().collect::<Vec<_>>(); w.first().unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a constant of a type`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                impl A { const Z: A = A { v: 1 }; }
                fn f() { A::Z.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a constructor as a function`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct W(A);
                fn main() { let o: Option<A> = None; o.map(W).unwrap().0.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a default of a default`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct W<X = A, Y = X> { x: X, y: Y }
                fn f(w: W) { w.y.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a field of a generic struct`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct W<T> { a: T }
                fn main() { let w: W<A> = x; w.a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a function of a generic struct`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct W<T> { a: T }
                impl<T> W<T> { fn new(a: T) -> Self { W { a } } }
                fn main() { W::new(A { v: 1 }).a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a generic function`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn id<T>(t: T) -> T { t }
                fn main() { id(A { v: 1 }).<ref>m(); }
            """,
        )
    }

    @Test
    fun `a generic function on a slice`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn first<T>(t: &[T]) -> &T { &t[0] }
                fn main() { first(&[A { v: 1 }]).<ref>m(); }
            """,
        )
    }

    @Test
    fun `a let with a part of its type`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let r: Result<_, A> = Ok(1); if let Err(a) = r { a.<ref>m(); } }
            """,
        )
    }

    @Test
    fun `a literal of a generic struct`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct W<T> { a: T }
                fn main() { let w = W { a: A { v: 1 } }; w.a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a loop in a loop with a label`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a = 'a: loop { let b = loop { break 'a A { v: 1 }; break 1; }; }; a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a loop on a reference to a vector`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v: Vec<A> = x; for a in &v { a.<ref>m(); } }
            """,
        )
    }

    @Test
    fun `a loop that breaks with a value`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a = loop { break A { v: 1 }; }; a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a loop with a label`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a = 'a: loop { loop { break 'a A { v: 1 }; } }; a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a loop with an index`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v: Vec<A> = x; for (i, a) in v.iter().enumerate() { a.<ref>m(); } }
            """,
        )
    }

    @Test
    fun `a match whose first arm returns`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a = match c { 1 => return, _ => A { v: 1 } }; a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a match with a condition`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let o: Option<A> = None; let a = match o { Some(z) if z.v == 1 => z, _ => return }; a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a method as a function`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let o: Option<A> = None; o.map(A::m).unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a method of a trait for all the types`() {
        typed(
            """
                trait X { fn x(&self); }
                impl<T> X for T { fn <def>x(&self) {} }
                struct A;
                fn f(a: A) { a.<ref>x(); }
            """,
        )
    }

    @Test
    fun `a method of a trait that a macro implements`() {
        typed(
            """
                trait X { fn <def>x(&self); }
                macro_rules! i { (${'$'}t: ty) => { impl X for ${'$'}t { fn x(&self) {} } } }
                i!(A);
                struct A;
                fn f(a: A) { a.<ref>x(); }
            """,
        )
    }

    @Test
    fun `a method of the reference`() {
        typed(
            """
                trait X { fn x(self); }
                struct A;
                impl X for A { fn x(self) {} }
                impl X for &A { fn <def>x(self) {} }
                fn f(a: &A) { a.<ref>x(); }
            """,
        )
    }

    @Test
    fun `a name that a module of the same name exports`() {
        typed(
            """
                mod make { pub fn make() -> A { todo!() } }
                pub use self::make::make;
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn f() { make().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a nested pattern`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let o: Option<Result<A, u8>> = x; if let Some(Ok(a)) = o { a.<ref>m(); } }
            """,
        )
    }

    @Test
    fun `a parameter with the default of another one`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                trait G<X, Y = X> { fn g(&self) -> Y; }
                struct W;
                impl G<A> for W { }
                fn f(w: W) { w.g().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a pattern of a reference`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let o: Option<&A> = x; if let Some(&a) = o { a.<ref>m(); } }
            """,
        )
    }

    @Test
    fun `a pattern of a slice`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v: &[A] = x; if let [.., a] = v { a.<ref>m(); } }
            """,
        )
    }

    @Test
    fun `a pattern of a struct`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct W { a: A }
                fn main() { let w: W = x; let W { a } = w; a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a pattern of a struct with another name`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct W { a: A }
                fn main() { let w: W = x; let W { a: z } = w; z.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a pattern of a tuple after the rest`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let (.., a) = (1, 2, A { v: 1 }); a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a pattern of a variant with names`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                enum W { P { a: A } }
                fn main() { let w: W = x; match w { W::P { a } => a.<ref>m() } }
            """,
        )
    }

    @Test
    fun `a question mark on a result`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn f(o: Result<A, u8>) -> Result<A, u8> { let a = o?; a.<ref>m(); Ok(a) }
            """,
        )
    }

    @Test
    fun `a repeated element`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn m(&self) -> A { A { v: 1 } } }
                struct B;
                impl B { fn <def>x(&self) {} }
                fn main() { let x = B; let v = [x; A { v: 1 }]; v[0].<ref>x(); }
            """,
        )
    }

    @Test
    fun `a slice at a computed index`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v: &[A] = x; let i = 1; v[i + 1].<ref>m(); }
            """,
        )
    }

    @Test
    fun `a static`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                static X: A = A { v: 1 };
                fn f() { X.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a supertrait with an argument`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                trait G<T> { fn k(&self) -> T; }
                trait H: G<A> {}
                fn f(x: &dyn H) { x.k().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a text and another one`() {
        typed(
            """
                struct String;
                impl Deref for String { type Target = str; }
                impl Add<&str> for String { type Output = String; fn add(self, o: &str) -> String { self } }
                impl String { fn <def>m(&self) {} }
                fn f(s: String) { (s + "a").<ref>m(); }
            """,
        )
    }

    @Test
    fun `a trait with an argument`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                trait G<T> { fn g(&self) -> T; }
                fn f(x: &dyn G<A>) { x.g().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a type argument after a constant`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                const N: usize = 1;
                struct W<const M: usize, T> { a: T }
                fn main() { let w: W<N, A> = x; w.a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a vector at an index`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v: Vec<A> = x; v[0].<ref>m(); }
            """,
        )
    }

    @Test
    fun `a vector macro`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { vec![A { v: 1 }].first().unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `a written type argument after a constant`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                const N: usize = 1;
                fn make<const M: usize, T>() -> T { todo!() }
                fn main() { make::<N, A>().<ref>m(); }
            """,
        )
    }

    @Test
    fun `an alias with a default`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                type R<T, E = A> = Result<T, E>;
                fn main() { let r: R<u8> = x; if let Err(a) = r { a.<ref>m(); } }
            """,
        )
    }

    @Test
    fun `an alias with arguments`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                type R<T> = Result<T, u8>;
                fn main() { let o: R<A> = x; o.unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `an array of a constant`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                const X: [A; 1] = [];
                fn f() { X[0].<ref>m(); }
            """,
        )
    }

    @Test
    fun `an associated type of a bound`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn f<I: Iterator<Item = A>>(i: I) { for a in i { a.<ref>m(); } }
            """,
        )
    }

    @Test
    fun `an associated type of a parameter`() {
        typed(
            """
                trait T { type O; }
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct W;
                impl T for W { type O = A; }
                fn f(a: <W as T>::O) { a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `an associated type of self`() {
        typed(
            """
                trait T { type O; fn o(&self) -> Self::O; }
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct W;
                impl T for W { type O = A; fn o(&self) -> A { A { v: 1 } } }
                fn f(w: W) { w.o().<ref>m(); }
            """,
        )
    }

    @Test
    fun `an associated type of the right trait`() {
        typed(
            """
                trait T<X> { type O; }
                struct Z;
                impl T<u8> for Z { type O = Q; }
                impl T<char> for Z { type O = A; }
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn g<X, I: T<char>>(i: I) -> I::O { todo!() }
                fn f() { g::<u8, Z>(Z).<ref>m(); }
            """,
        )
    }

    @Test
    fun `an async block with a return`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a = async { if c { return A { v: 1 }; } todo!() }; a.await.<ref>m(); }
            """,
        )
    }

    @Test
    fun `an async function`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                async fn k() -> A { todo!() }
                async fn f() { k().await.<ref>m(); }
            """,
        )
    }

    @Test
    fun `an empty array in a branch`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v = if c { [] } else { [A { v: 1 }] }; v[0].<ref>m(); }
            """,
        )
    }

    @Test
    fun `an index by a number`() {
        typed(
            """
                struct W;
                struct D;
                struct A;
                impl A { fn <def>x(&self) {} }
                impl Index<&str> for W { type Output = D; }
                impl Index<usize> for W { type Output = A; }
                fn f(w: W) { w[0].<ref>x(); }
            """,
        )
    }

    @Test
    fun `an index by a text`() {
        typed(
            """
                struct W;
                struct D;
                struct A;
                impl A { fn <def>x(&self) {} }
                impl Index<usize> for W { type Output = D; }
                impl Index<&str> for W { type Output = A; }
                fn f(w: W) { w["a"].<ref>x(); }
            """,
        )
    }

    @Test
    fun `an iterator of the code`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct It;
                impl Iterator for It { type Item = A; fn next(&mut self) -> Option<A> { None } }
                fn f(i: It) { i.map(|a| a.<ref>m()); }
            """,
        )
    }

    @Test
    fun `an iterator that a function returns`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn k() -> impl Iterator<Item = A> { todo!() }
                fn f() { k().next().unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `an iterator whose impl is in a macro`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v: Vec<A> = x; v.iter().next().unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `an operator`() {
        typed(
            """
                struct N;
                impl Add for N { type Output = A; fn add(self, o: N) -> A { todo!() } }
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn f(a: N, b: N) { (a + b).<ref>m(); }
            """,
        )
    }

    @Test
    fun `an operator with another operand`() {
        typed(
            """
                struct N;
                struct D;
                impl D { fn <def>x(&self) {} }
                impl Sub<D> for N { type Output = N; }
                impl Sub<N> for N { type Output = D; }
                fn f(a: N, b: N) { (a - b).<ref>x(); }
            """,
        )
    }

    @Test
    fun `an operator with the default operand`() {
        typed(
            """
                struct N;
                struct D;
                impl D { fn <def>x(&self) {} }
                impl Sub for N { type Output = N; }
                impl Sub<D> for N { type Output = D; }
                fn f(a: N, d: D) { (a - d).<ref>x(); }
            """,
        )
    }

    @Test
    fun `an option by reference`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let o: Option<A> = None; o.as_ref().unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `an option in a match by reference`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let o: Option<A> = None; match &o { Some(a) => a.<ref>m(), None => {} } }
            """,
        )
    }

    @Test
    fun `an option with another closure`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let o: Option<A> = None; o.and_then(|a| Some(a.m())).unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `the clone of a derived struct`() {
        typed(
            """
                #[derive(Clone)] struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn f(a: &A) { a.clone().<ref>m(); }
            """,
        )
    }

    @Test
    fun `the closure after a value of the same type`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn fold<B>(first: B, f: impl FnMut(B) -> B) {}
                fn main() { fold(A { v: 1 }, |found| found.<ref>m()); }
            """,
        )
    }

    @Test
    fun `the field of a typed struct gives the type of a closure`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                struct S { f: fn(A) -> A }
                fn main() { let s = S { f: |a| a.<ref>m() }; }
            """,
        )
    }

    @Test
    fun `the method of a trait in the trait itself`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                trait T { fn a(&self) -> A; fn b(&self) { self.a().<ref>m(); } }
            """,
        )
    }

    @Test
    fun `the pointer to a value`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let b = Arc::new(A { v: 1 }); b.<ref>m(); }
            """,
        )
    }

    @Test
    fun `the second element of a vector`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v = vec![None, Some(A { v: 1 })]; v[0].unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `the second element of an array`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v = [None, Some(A { v: 1 })]; v[0].unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `the two types of a result`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                enum Error { A }
                fn f(c: u8) { let o = match c { 1 => Err(Error::A), _ => Ok(A { v: 1 }) }; o.unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `the type that a let asks for`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn make<T>() -> T { todo!() }
                fn main() { let a: A = make(); let b: Option<A> = Some(make()); b.unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `the types of two branches`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let o = if c { None } else { Some(A { v: 1 }) }; o.unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `the types of two breaks`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let o = loop { if c { break None; } break Some(A { v: 1 }); }; o.unwrap().<ref>m(); }
            """,
        )
    }

    @Test
    fun `the value of a condition`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let a = if c { return } else { A { v: 1 } }; a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `two iterators together`() {
        typed(
            """
                struct A { v: u8 }
                impl A { fn <def>m(&self) -> A { A { v: 1 } } }
                fn main() { let v: Vec<A> = x; for (a, b) in v.iter().zip(v.iter()) { b.<ref>m(); } }
            """,
        )
    }

    private fun typed(code: String) {
        val text = listOf(code.trimIndent(), OTHER, library).joinToString("\n")
        MarkedResolve(myFixture).check(TestFile("src/main.rs", text))
    }
}

package me.kevinlot.lite.typescript

import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** What the type of an expression tells: the library is a short copy of the real one. */
@RunWith(JUnit4::class)
class TsTypeTest : TsTestCase() {
    private val types = """
        interface Array<T> {
            filter<S extends T>(predicate: (value: T) => value is S): S[];
            filter(predicate: (value: T) => unknown): T[];
            flatMap<U>(callback: (value: T) => U | ReadonlyArray<U>): U[];
            reduce(callback: (found: T, value: T) => T): T;
            reduce<U>(callback: (found: U, value: T) => U, first: U): U;
        }
        interface ArrayConstructor { from<T>(iterable: Iterable<T> | ArrayLike<T>): T[]; }
        interface ArrayLike<T> {}
        interface Iterable<T> {}
        interface ObjectConstructor { entries<T>(o: { [s: string]: T } | ArrayLike<T>): [string, T][]; }
        interface PromiseConstructor {
            all<T extends readonly unknown[] | []>(values: T): Promise<{ -readonly [P in keyof T]: Awaited<T[P]> }>;
            resolve<T>(value: T | PromiseLike<T>): Promise<Awaited<T>>;
        }
        interface PromiseLike<T> {}
        interface ReadonlyArray<T> {}
        interface Set<T> {}
        interface SetConstructor { new <T = any>(values?: readonly T[] | null): Set<T>; }
        type Awaited<T> = T extends object & { then(f: infer F): any } ? F : T;
        type Pick<T, K extends keyof T> = { [P in K]: T[P] };
        type Record<K, T> = { [P in K]: T };
        declare var Array: ArrayConstructor;
        declare var Object: ObjectConstructor;
        declare var Promise: PromiseConstructor;
        declare var Set: SetConstructor;
        """
        .trimIndent()

    @Test
    fun `a call of a union of functions`() {
        typed(
            """
                class A { <def>m() {} }
                declare const f: number | (() => A);
                f().<ref>m();
            """,
        )
    }

    @Test
    fun `a callback before the value that gives its type`() {
        typed(
            """
                class A { <def>m() {} }
                declare const xs: number[];
                xs.reduce((found, x) => { found.<ref>m(); return found; }, new A());
            """,
        )
    }

    @Test
    fun `a callback in a conditional expression`() {
        typed(
            """
                class A { <def>m() {} }
                declare const xs: A[], c: boolean;
                xs.forEach(c ? (x => x.<ref>m()) : null);
            """,
        )
    }

    @Test
    fun `a callback in a typed object`() {
        typed(
            """
                class A { <def>m() {} }
                const o: { on: (x: A) => void } = { on: x => x.<ref>m() };
            """,
        )
    }

    @Test
    fun `a callback in an array`() {
        typed(
            """
                class A { <def>m() {} }
                const fs: ((x: A) => void)[] = [x => x.<ref>m()];
            """,
        )
    }

    @Test
    fun `a callback in parentheses`() {
        typed(
            """
                class A { <def>m() {} }
                declare const xs: A[];
                xs.forEach((x => x.<ref>m()));
            """,
        )
    }

    @Test
    fun `a callback method of a typed object`() {
        typed(
            """
                class A { <def>m() {} }
                const o: { on(x: A): void } = { on(x) { x.<ref>m(); } };
            """,
        )
    }

    @Test
    fun `a callback that a function returns`() {
        typed(
            """
                class A { <def>m() {} }
                function f(): (x: A) => void { return x => x.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a callback that gives an array`() {
        typed(
            """
                class A { <def>m() {} }
                declare const xs: number[];
                xs.flatMap(x => [new A()]).find(x => true).<ref>m();
            """,
        )
    }

    @Test
    fun `a callback whose result type comes from the place`() {
        typed(
            """
                class A { <def>m() {} }
                interface Op<T, R> { (x: T): R; }
                declare function pipe<X>(a: A[], op: Op<A, X>): X;
                declare function op<T, R>(f: (x: T) => R): Op<T, R>;
                pipe([], op(x => x.<ref>m()));
            """,
        )
    }

    @Test
    fun `a callback with a name`() {
        typed(
            """
                class A { <def>m() {} }
                declare const xs: number[];
                function make(n: number): A { return new A(); }
                xs.map(make).find(x => true).<ref>m();
            """,
        )
    }

    @Test
    fun `a class given as an argument`() {
        typed(
            """
                class A { <def>m() {} }
                interface Type<T> { new (...args: any[]): T; }
                declare function inject<T>(token: Type<T>): T;
                inject(A).<ref>m();
            """,
        )
    }

    @Test
    fun `a class that extends an array`() {
        typed(
            """
                class A { <def>m() {} }
                class L extends Array<A> {}
                for (const x of new L()) x.<ref>m();
            """,
        )
    }

    @Test
    fun `a class that implements an iterable`() {
        typed(
            """
                class A { <def>m() {} }
                class L implements Iterable<A> {}
                for (const x of new L()) x.<ref>m();
            """,
        )
    }

    @Test
    fun `a constant tuple`() {
        typed(
            """
                class A { <def>m() {} }
                const t = [1, new A()] as const;
                t.find(x => true).<ref>m();
            """,
        )
    }

    @Test
    fun `a constructor that the superclass has`() {
        typed(
            """
                class A { <def>m() {} }
                class Box<T> { value: T; constructor(v: T) {} }
                class C<U> extends Box<U> {}
                new C(new A()).value.<ref>m();
            """,
        )
    }

    @Test
    fun `a default type argument`() {
        typed(
            """
                class A { <def>m() {} }
                interface G<T = A> { t: T }
                declare const g: G;
                g.t.<ref>m();
            """,
        )
    }

    @Test
    fun `a default value in a pattern`() {
        typed(
            """
                class A { <def>m() {} }
                function f({ a = new A() }) { a.<ref>m(); }
            """,
        )
    }

    @Test
    fun `a getter after its setter`() {
        typed(
            """
                class A { <def>m() {} }
                class C { set a(v) {} get a(): A { return new A(); } }
                new C().a.<ref>m();
            """,
        )
    }

    @Test
    fun `a getter without a type`() {
        typed(
            """
                class A { <def>m() {} }
                class C { get a() { return new A(); } }
                new C().a.<ref>m();
            """,
        )
    }

    @Test
    fun `a literal that satisfies a type`() {
        typed(
            """
                class A { <def>m() {} }
                const o = { a: new A() } satisfies object;
                o.a.<ref>m();
            """,
        )
    }

    @Test
    fun `a mapped type of a set`() {
        typed(
            """
                type Locked<T> = { readonly [P in keyof T]: T[P] };
                interface Set<T> { <def>has(x: T): boolean }
                declare const s: Locked<Set<number>>;
                s.<ref>has(1);
            """,
        )
    }

    @Test
    fun `a mapped type of an array`() {
        typed(
            """
                class A { <def>m() {} }
                declare const ps: Promise<A>[];
                async function f() { (await Promise.all(ps)).forEach(x => x.<ref>m()); }
            """,
        )
    }

    @Test
    fun `a mapped type with written keys`() {
        typed(
            """
                interface P { <def>x: number }
                declare const p: Pick<P, 'x'>;
                p.<ref>x;
            """,
        )
    }

    @Test
    fun `a member with its supertype argument`() {
        typed(
            """
                class A { <def>m() {} }
                class Box<T> { value: T; constructor(v: T) {} }
                class C<U> extends Box<U> {}
                class D extends C<A> {}
                declare const d: D;
                d.value.<ref>m();
            """,
        )
    }

    @Test
    fun `a promise of a value`() {
        typed(
            """
                class A { <def>m() {} }
                async function f() { (await Promise.resolve(new A())).<ref>m(); }
            """,
        )
    }

    @Test
    fun `a promise that a type extends`() {
        typed(
            """
                class A { <def>m() {} }
                interface L extends Promise<A> {}
                async function f(l: L) { (await l).<ref>m(); }
            """,
        )
    }

    @Test
    fun `a property without a type of a generic class`() {
        typed(
            """
                class A { <def>m() {} }
                class C<T> { a: T; get b() { return this.a; } }
                declare const c: C<A>;
                c.b.<ref>m();
            """,
        )
    }

    @Test
    fun `a record`() {
        typed(
            """
                class A { <def>m() {} }
                declare const o: Record<string, A>;
                o['x'].<ref>m();
            """,
        )
    }

    @Test
    fun `a rest parameter`() {
        typed(
            """
                class A { <def>m() {} }
                declare function f(g: (...xs: A[]) => void): void;
                f(x => x.<ref>m());
            """,
        )
    }

    @Test
    fun `a rest parameter of a callback`() {
        typed(
            """
                class A { <def>m() {} }
                declare function f(g: (...xs: A[]) => void): void;
                f((...xs) => xs.find(x => true).<ref>m());
            """,
        )
    }

    @Test
    fun `a rest parameter of a callback with other parameters`() {
        typed(
            """
                class B { m() {} }
                class A { <def>m() {} }
                declare function f(g: (a: number, b: B, c: A) => void): void;
                f((a, ...xs) => xs[1].<ref>m());
            """,
        )
    }

    @Test
    fun `a set made from an array`() {
        typed(
            """
                class A { <def>m() {} }
                Array.from(new Set([new A()])).forEach(x => x.<ref>m());
            """,
        )
    }

    @Test
    fun `a tuple by its index`() {
        typed(
            """
                class A { <def>m() {} }
                class B { m() {} }
                declare const t: [B, A];
                t[1].<ref>m();
            """,
        )
    }

    @Test
    fun `a tuple by its pattern`() {
        typed(
            """
                class A { <def>m() {} }
                class B { m() {} }
                declare const t: [B, n: B, ...A[]];
                const [, , x] = t;
                x.<ref>m();
            """,
        )
    }

    @Test
    fun `a type argument behind an optional parameter`() {
        typed(
            """
                class A { <def>m() {} }
                declare function f<T>(x: T | undefined): T;
                f(new A()).<ref>m();
            """,
        )
    }

    @Test
    fun `a type argument from a constructor`() {
        typed(
            """
                class A { <def>m() {} }
                class Box<T> { value: T; constructor(v: T) {} }
                new Box(new A()).value.<ref>m();
            """,
        )
    }

    @Test
    fun `a type argument from a generic type`() {
        typed(
            """
                class A { <def>m() {} }
                class Box<T> { value: T; constructor(v: T) {} }
                declare function f<T>(x: Box<T>): T;
                declare const x: Box<A>;
                f(x).<ref>m();
            """,
        )
    }

    @Test
    fun `a type argument from an object`() {
        typed(
            """
                class A { <def>m() {} }
                declare function f<T>(x: { a: T }): T;
                f({ a: new A() }).<ref>m();
            """,
        )
    }

    @Test
    fun `a type argument from its bound`() {
        typed(
            """
                class A { <def>m() {} }
                declare function f<T extends A>(): T;
                f().<ref>m();
            """,
        )
    }

    @Test
    fun `a type argument from the bound that its receiver gives`() {
        typed(
            """
                class A { <def>m() {} }
                declare const xs: A[];
                xs.filter(x => true).find(x => true).<ref>m();
            """,
        )
    }

    @Test
    fun `a type argument from the rest of a tuple`() {
        typed(
            """
                class A { <def>m() {} }
                declare function f<T>(x: [number, ...T[]]): T;
                declare const t: [number, ...A[]];
                f(t).<ref>m();
            """,
        )
    }

    @Test
    fun `a type argument from the variable`() {
        typed(
            """
                class A { <def>m() {} }
                class Box<T> { value: T; constructor(v: T) {} }
                declare function f<T>(g: (x: T) => void): Box<T>;
                const b: Box<A> = f(x => x.<ref>m());
            """,
        )
    }

    @Test
    fun `a union gives the members of each part`() {
        val found = resolve.targets(
            TestFile("lib.d.ts", lib + "\n" + types),
            TestFile(
                "main.ts",
                "class A { m() {} }\nclass B { m() {} }\nfunction f(x: A | B) { x.<ref>m(); }",
            ),
        )
        assertEquals(2, found.size)
    }

    @Test
    fun `a value with type arguments`() {
        typed(
            """
                class A { <def>m() {} }
                declare function make<T>(x: T): A;
                const f = make<number>;
                f(1).<ref>m();
            """,
        )
    }

    @Test
    fun `an entry of a map`() {
        typed(
            """
                class A { <def>m() {} }
                declare const o: Map<string, A>;
                for (const [k, v] of o) v.<ref>m();
            """,
        )
    }

    @Test
    fun `an entry of an object`() {
        typed(
            """
                class A { <def>m() {} }
                declare const o: { [k: string]: A };
                for (const [k, v] of Object.entries(o)) v.<ref>m();
            """,
        )
    }

    @Test
    fun `an index signature`() {
        typed(
            """
                class A { <def>m() {} }
                declare const o: { [k: string]: A };
                o['x'].<ref>m();
            """,
        )
    }

    @Test
    fun `an index signature of numbers has no names`() {
        typed(
            """
                class A { <def>m() {} }
                interface Text { [index: number]: Text }
                declare const o: Text | { a: A[] };
                o.a.find(x => true).<ref>m();
            """,
        )
    }

    @Test
    fun `an inherited method that returns this`() {
        typed(
            """
                class C { self(): this { return this; } }
                class D extends C { <def>m() {} }
                new D().self().<ref>m();
            """,
        )
    }

    @Test
    fun `an overload after one without a parameter`() {
        typed(
            """
                class A { <def>m() {} }
                interface F { new(): number; new(x: number): A; }
                declare const F: F;
                new F(1).<ref>m();
            """,
        )
    }

    @Test
    fun `an overload with the written type arguments`() {
        typed(
            """
                class A { <def>m() {} }
                interface F { new(): number; new <T>(x?: T): T; }
                declare const F: F;
                new F<A>().<ref>m();
            """,
        )
    }

    @Test
    fun `the key of a mapped type is no member`() {
        unresolved("type R<T> = { [K in string]: T };\ndeclare const o: R<number>;\no.<ref>K;")
    }

    @Test
    fun `the rest of a tuple pattern`() {
        typed(
            """
                class B { m() {} }
                class A { <def>m() {} }
                declare const t: [B, A];
                const [b, ...r] = t;
                r[0].<ref>m();
            """,
        )
    }

    @Test
    fun `the rest of an object pattern`() {
        typed(
            """
                declare const o: { a: number, <def>b: number };
                const { a, ...rest } = o;
                rest.<ref>b;
            """,
        )
    }

    private fun typed(code: String) {
        check(
            TestFile("lib.d.ts", lib + "\n" + types),
            TestFile("main.ts", code.trimIndent()),
        )
    }
}

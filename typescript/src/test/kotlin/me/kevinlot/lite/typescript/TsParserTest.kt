package me.kevinlot.lite.typescript

import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class TsParserTest : TsTestCase() {
    @Test
    fun `an empty file has no element`() {
        listOf(
            "empty.ts",
            "empty.tsx",
            "empty.js",
            "empty.d.ts",
        ).forEach { name ->
            assertEmpty(
                name,
                myFixture.configureByText(name, "").children.toList(),
            )
        }
    }

    @Test
    fun `parses a value with type arguments`() {
        parses(
            "a.ts",
            """
        open(Table<Row>);
        const a = [Table<Row>, Table<Row[]>], b = { t: Table<Row> };
        open(a < b, c > d);
    """,
        )
    }

    @Test
    fun `parses an object type as a type argument of a call`() {
        parses(
            "a.ts",
            """
        const a = new Schema<{ id: string; name: string }>({ name: 'a' });
        const b = make<{ id: string; list: { x: number; }[] }>();
        for (let i = 0; a < b; c > (d)) {}
    """,
        )
    }

    @Test
    fun `parses javascript`() {
        parses(
            "a.js",
            """
        #!/usr/bin/env node
        'use strict';
        const fs = require('fs');
        module.exports = { a: 1 };
        exports.b = function () { return this; };
        var self = this, x = a ? b : c;
        class K { #p = 1; static s() { return new.target; } }
        const t = tag`a${'$'}{b}c${'$'}{`nested ${'$'}{d}`}`;
        if (x) /re/.test(x);
    """,
        )
    }

    @Test
    fun `parses jsx`() {
        parses(
            "a.tsx",
            """
        import React from "react";
        export const App = ({ items }: Props) => (
            <Layout title="t" {...rest} data-x='1' on:click={() => go(<b>x</b>)}>
                {items.map(i => <Item key={i.id} {...i} />)}
                <>text {/* comment */} &amp; more</>
                <ui.Button disabled>ok</ui.Button>
            </Layout>
        );
        const cmp = a < b && c > d;
    """,
        )
    }

    @Test
    fun `parses typescript`() {
        parses(
            "a.ts",
            """
        import type { A } from "./a";
        import def, * as ns from "x";
        export * from "./b";
        export { c as d, type E } from "./c";
        declare module "m" { export function f(): void; }
        declare global { interface Window { x: number } }
        namespace N.M { export const k = 1; }
        abstract class C<T extends object = {}> extends B<T> implements I, J<T> {
            private readonly x?: number = 1;
            static #count = 0;
            declare y: string;
            constructor(public a: string, protected b = 2) { super(); }
            get v(): T | undefined { return this.a as unknown as T; }
            abstract m<U>(u: U): asserts u is NonNullable<U>;
            [key: string]: unknown;
            static { C.#count++; }
        }
        type Fn = <T>(x: T, ...rest: T[]) => x is T;
        type M<T> = { readonly [K in keyof T]?: T[K] extends infer U ? U : never };
        type L = `a-${'$'}{string}` | 'b' | -1 | typeof import("./x").y;
        type Tup = [a: string, b?: number, ...c: boolean[]];
        enum E { A = 1, B, "c-d" }
        const enum F { X }
        function over(a: string): void;
        function over(a: any) { }
        let v = <T,>(x: T): T => x;
        const o = { a, b: 1, [k]: 2, m() {}, get g() { return 1 }, async *gen() {}, ...rest };
        const r = a?.b?.[c]?.(d)!.e satisfies X;
        for (const [k, v] of Object.entries(o)) { if (k in o) continue; }
        label: for (let i = 0; i < 10; i++) break label;
        const re = /[/]+/g.test(s) ? a / b / c : x >= y >> 2;
        async function* g() { yield* other(); await using res = x; }
        export default class {}
    """,
        )
    }
}

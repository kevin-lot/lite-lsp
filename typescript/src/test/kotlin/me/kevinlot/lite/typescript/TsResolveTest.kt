package me.kevinlot.lite.typescript

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LongChain
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import me.kevinlot.lite.typescript.psi.TsReferenceExpr
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Ctrl/Cmd+Click: what each reference resolves to. */
@RunWith(JUnit4::class)
class TsResolveTest : TsTestCase() {
    @Test
    fun `ambient module`() {
        check(
            TestFile(
                "types.d.ts",
                "declare module 'fsx' { export function <def>read(): string; }",
            ),
            TestFile(
                "main.ts",
                "import { read } from 'fsx';\n<ref>read();",
            ),
        )
    }

    @Test
    fun `annotated parameter`() {
        one("class A { <def>x = 1 }\nfunction f(a: A) { return a.<ref>x; }")
    }

    @Test
    fun `arrow parameter`() {
        one("const f = <def>x => <ref>x;")
    }

    @Test
    fun `as expression`() {
        one("class A { <def>x = 1 }\n(data as A).<ref>x;")
    }

    @Test
    fun `await promise`() {
        withLib(
            "class Item { <def>id = 1 }\ndeclare function load(): Promise<Item>;\nasync function f() { (await "
            + "load()).<ref>id; }",
        )
    }

    @Test
    fun `bare specifier never above the project`() {
        checkNotIn(
            "outer/node_modules",
            TestFile(
                "outer/node_modules/lib/index.d.ts",
                "export function run(): void;",
            ),
            TestFile("outer/app/package.json", "{}"),
            TestFile(
                "outer/app/main.ts",
                "import { run } from 'lib';\n<ref>run();",
            ),
        )
    }

    @Test
    fun `block scope`() {
        one("let <def>x = 1;\n{ let x = 2; }\nconsole.log(<ref>x);")
    }

    @Test
    fun `callback parameter`() {
        withLib("class Item { <def>id = 1 }\nconst xs: Item[] = [];\nxs.map(x => x.<ref>id);")
    }

    @Test
    fun `callback through generic return`() {
        withLib("class Item { <def>id = 1 }\nconst xs = [new Item()];\nxs.map(x => x).find(y => y.<ref>id === 1);")
    }

    @Test
    fun `catch parameter`() {
        one("try {} catch (<def>e) { <ref>e; }")
    }

    @Test
    fun `closure`() {
        one("const <def>limit = 3;\nconst f = () => () => <ref>limit;")
    }

    @Test
    fun `commonjs exported object member`() {
        check(
            TestFile(
                "util.js",
                "module.exports = {\n  <def>plain: function (a) { return a; },\n  value: 42,\n};",
            ),
            TestFile(
                "main.js",
                "const u = require('./util');\nu.<ref>plain(1);",
            ),
        )
    }

    @Test
    fun `commonjs exported object value`() {
        check(
            TestFile(
                "util.js",
                "module.exports = {\n  plain: function (a) { return a; },\n  <def>value: 42,\n};",
            ),
            TestFile(
                "main.js",
                "const u = require('./util');\nu.<ref>value;",
            ),
        )
    }

    @Test
    fun `commonjs module exports object`() {
        check(
            TestFile(
                "util.js",
                "function <def>helper() {}\nmodule.exports = { helper };",
            ),
            TestFile(
                "main.js",
                "const { helper } = require('./util');\n<ref>helper();",
            ),
        )
    }

    @Test
    fun `commonjs require`() {
        check(
            TestFile(
                "util.js",
                "exports.<def>helper = function () {};",
            ),
            TestFile(
                "main.js",
                "const u = require('./util');\nu.<ref>helper();",
            ),
        )
    }

    @Test
    fun `cyclic interfaces element`() {
        resolve.none(
            TestFile("lib.d.ts", lib),
            TestFile(
                "main.ts",
                "interface A extends B {}\ninterface B extends A {}\ndeclare const xs: A;\nfor (const x of xs) "
                + "x.<ref>nope;",
            ),
        )
    }

    @Test
    fun `deeply nested expression`() {
        val depth = 20_000
        val file = myFixture.configureByText(
            "a.ts",
            "x = " + "(".repeat(depth) + "1" + ")".repeat(depth) + ";\nconst after = 1;",
        )
        assertNotNull(PsiTreeUtil.findChildrenOfType(file, TsNamedDecl::class.java).firstOrNull { it.name == "after" })
    }

    @Test
    fun `default import`() {
        check(
            TestFile(
                "util.ts",
                "export default function <def>main() {}",
            ),
            TestFile(
                "main.ts",
                "import m from './util';\n<ref>m();",
            ),
        )
    }

    @Test
    fun `destructured member key`() {
        one("interface P { <def>name: string }\ndeclare const p: P;\nconst { <ref>name: n } = p;")
    }

    @Test
    fun `destructured parameter type`() {
        one("class A { <def>m() {} }\nfunction f({ a }: { a: A }) { a.<ref>m(); }")
    }

    @Test
    fun `destructuring`() {
        one("const { a, b: <def>c } = obj;\n<ref>c;")
    }

    @Test
    fun `each name of a long chain`() {
        LongChain(
            myFixture,
            TestFile(
                "a.ts",
                "class A { b(): A { return this; } g: A; c<T>(f: (x: A) => T): T { throw 0; } }\ndeclare const a: "
                + "A; a",
            ),
            ";",
        ).check(".b()", ".g", ".c(x => x)", ".g!")
    }

    @Test
    fun `enum member`() {
        one("enum Color { Red, <def>Green }\nColor.<ref>Green;")
    }

    @Test
    fun `es5 prototype method`() {
        check(
            TestFile(
                "queue.js",
                "function Queue() {}\nQueue.prototype.<def>push = function (x) {};\nmodule.exports = Queue;",
            ),
            TestFile(
                "main.js",
                "const Queue = require('./queue');\nconst q = new Queue();\nq.<ref>push(1);",
            ),
        )
    }

    @Test
    fun `es5 this member`() {
        check(TestFile(
            "main.js",
            "function Counter() {\n  this.<def>count = 0;\n}\nconst c = new Counter();\nc.<ref>count;",
        ))
    }

    /**
     * @types/node: `import assert from "node:assert/strict"`, `export =` a function merged with a namespace
     * re-exporting aliases.
     */
    @Test
    fun `export assignment of merged function and namespace`() {
        check(
            TestFile(
                "node.d.ts",
                """
            declare module "assert" {
                function assert(value: unknown): void;
                namespace assert { function <def>strictEqual(a: unknown, b: unknown): void; }
                export = assert;
            }
            declare module "node:assert" { import assert = require("assert"); export = assert; }
            declare module "assert/strict" {
                import { strictEqual } from "node:assert";
                function strict(value: unknown): void;
                namespace strict { export { strictEqual, strictEqual as equal }; }
                export = strict;
            }
            declare module "node:assert/strict" { import strict = require("assert/strict"); export = strict; }
        """,
            ),
            TestFile(
                "main.ts",
                "import assert from 'node:assert/strict';\nassert.<ref>equal(1, 1);",
            ),
        )
    }

    @Test
    fun `export star`() {
        check(
            TestFile("a.ts", "export class <def>A {}"),
            TestFile("lib/index.ts", "export * from '../a';"),
            TestFile(
                "main.ts",
                "import { A } from './lib';\n<ref>A;",
            ),
        )
    }

    @Test
    fun `for of element`() {
        withLib("class Item { <def>id = 1 }\ndeclare const xs: Item[];\nfor (const x of xs) x.<ref>id;")
    }

    @Test
    fun `function hoisting`() {
        one("<ref>g();\nfunction <def>g() {}")
    }

    @Test
    fun `generic argument`() {
        one(
            "class Item { <def>id = 1 }\ninterface Box<T> { value: T }\ndeclare const b: Box<Item>;\n"
            + "b.value.<ref>id;",
        )
    }

    @Test
    fun `generic base`() {
        one(
            "class Item { <def>id = 1 }\nclass Box<T> { value!: T }\nclass Items extends Box<Item> {}\nnew "
            + "Items().value.<ref>id;",
        )
    }

    @Test
    fun `global variable`() {
        check(
            TestFile(
                "lib.d.ts",
                lib.replace(
                    "declare var console: { log(",
                    "declare var console: { <def>log(",
                ),
            ),
            TestFile("main.ts", "console.<ref>log(1);"),
        )
    }

    @Test
    fun `hoisted var`() {
        one("function f() {\n  if (a) { var <def>v = 1; }\n  return <ref>v;\n}")
    }

    @Test
    fun `import alias`() {
        check(
            TestFile("util.ts", "export const <def>x = 1;"),
            TestFile(
                "main.ts",
                "import { x as y } from './util';\n<ref>y;",
            ),
        )
    }

    @Test
    fun `import specifier itself`() {
        check(
            TestFile("util.ts", "export const <def>x = 1;"),
            TestFile(
                "main.ts",
                "import { <ref>x } from './util';",
            ),
        )
    }

    @Test
    fun `imported class member`() {
        check(
            TestFile("a.ts", "export class A { <def>m() {} }"),
            TestFile(
                "main.ts",
                "import { A } from './a';\nnew A().<ref>m();",
            ),
        )
    }

    @Test
    fun `inferred return type`() {
        check(TestFile(
            "main.js",
            "class B { <def>done() {} }\nfunction make() { return new B(); }\nmake().<ref>done();",
        ))
    }

    @Test
    fun `inherited method`() {
        one("class B { <def>m() {} }\nclass A extends B {}\nnew A().<ref>m();")
    }

    @Test
    fun `interface extends`() {
        one("interface B { <def>b: number }\ninterface A extends B {}\ndeclare const a: A;\na.<ref>b;")
    }

    @Test
    fun `interface member`() {
        one("interface P { <def>name: string }\nconst p: P = load();\np.<ref>name;")
    }

    /** `is` on a new line is a member, not the rest of the type before it. */
    @Test
    fun `interface member called is`() {
        one("class V {}\ninterface A {\n  v: V\n  <def>is: V\n}\ndeclare const a: A;\na.<ref>is;")
    }

    @Test
    fun `javascript this assignment`() {
        check(TestFile(
            "main.js",
            "class A {\n  constructor() { this.<def>count = 0; }\n  inc() { this.<ref>count++; }\n}",
        ))
    }

    @Test
    fun `js extension maps to ts`() {
        check(
            TestFile("a.ts", "export class <def>A {}"),
            TestFile(
                "main.ts",
                "import { A } from './a.js';\n<ref>A;",
            ),
        )
    }

    @Test
    fun `jsconfig alias`() {
        check(
            TestFile(
                "src/svc.js",
                "export function <def>svc() {}",
            ),
            TestFile(
                "jsconfig.json",
                "{ \"compilerOptions\": { \"baseUrl\": \".\", \"paths\": { \"@/*\": [\"src/*\"] } } }",
            ),
            TestFile(
                "main.js",
                "import { svc } from '@/svc';\n<ref>svc();",
            ),
        )
    }

    @Test
    fun `jsx attribute expression`() {
        check(TestFile(
            "App.tsx",
            "const <def>label = 'x';\nconst a = <div title={<ref>label}>{label}</div>;",
        ))
    }

    @Test
    fun `jsx component`() {
        check(
            TestFile(
                "Badge.tsx",
                "export function <def>Badge() { return <span/>; }",
            ),
            TestFile(
                "App.tsx",
                "import { Badge } from './Badge';\nconst a = <<ref>Badge />;",
            ),
        )
    }

    @Test
    fun `jsx intrinsic has no reference`() {
        val file = myFixture.configureByText("A.tsx", "const a = <div/>;")
        val div = PsiTreeUtil
            .findChildrenOfType(file, TsReferenceExpr::class.java)
            .first { it.referencedName == "div" }
        assertNull(div.reference)
    }

    @Test
    fun `local`() {
        one("function f() {\n  const <def>x = 1;\n  return <ref>x;\n}")
    }

    @Test
    fun `method via this`() {
        one("class A {\n  <def>m() {}\n  n() { this.<ref>m(); }\n}")
    }

    @Test
    fun `module exports class`() {
        check(
            TestFile(
                "k.js",
                "class <def>K {}\nmodule.exports = K;",
            ),
            TestFile(
                "main.js",
                "const K = require('./k');\nnew <ref>K();",
            ),
        )
    }

    @Test
    fun `module specifier navigates to file`() {
        resolve.toFile(
            "util.ts",
            TestFile("util.ts", "export const x = 1;"),
            TestFile(
                "main.ts",
                "import { x } from '<ref>./util';",
            ),
        )
    }

    @Test
    fun `named import`() {
        check(
            TestFile(
                "util.ts",
                "export function <def>helper() {}",
            ),
            TestFile(
                "main.ts",
                "import { helper } from './util';\n<ref>helper();",
            ),
        )
    }

    @Test
    fun `namespace import`() {
        check(
            TestFile("util.ts", "export class <def>K {}"),
            TestFile(
                "main.ts",
                "import * as u from './util';\nnew u.<ref>K();",
            ),
        )
    }

    @Test
    fun `namespace member`() {
        one("namespace Geo { export function <def>area() {} }\nGeo.<ref>area();")
    }

    @Test
    fun `new from constructor interface`() {
        withLib("class Item { <def>id = 1 }\nconst m = new Map<string, Item>();\nm.get('a')?.<ref>id;")
    }

    @Test
    fun `object literal`() {
        one("const o = { <def>size: 1, grow() {} };\no.<ref>size;")
    }

    @Test
    fun `optional chaining`() {
        one("class A { <def>x = 1 }\ndeclare const a: A | undefined;\na?.<ref>x;")
    }

    @Test
    fun `package exports`() {
        check(
            TestFile("package.json", "{}"),
            TestFile(
                "node_modules/@s/p/package.json",
                """{ "exports": { ".": { "types": "./types/main.d.ts", "default": "./main.js" }, "./sub": "./sub.js" } }""",
            ),
            TestFile(
                "node_modules/@s/p/types/main.d.ts",
                "export interface <def>Opts {}",
            ),
            TestFile(
                "main.ts",
                "import type { Opts } from '@s/p';\nlet o: <ref>Opts;",
            ),
        )
    }

    @Test
    fun `package exports pattern longer than subpath`() {
        check(
            TestFile("package.json", "{}"),
            TestFile(
                "node_modules/p/package.json",
                """{ "exports": { "./a*a": "./x/*.js" } }""",
            ),
            TestFile(
                "node_modules/p/a.d.ts",
                "export function <def>go(): void;",
            ),
            TestFile(
                "main.ts",
                "import { go } from 'p/a';\n<ref>go();",
            ),
        )
    }

    @Test
    fun `package types entry`() {
        check(
            TestFile(
                "package.json",
                """{ "dependencies": { "lib": "1.0.0" } }""",
            ),
            TestFile(
                "node_modules/lib/package.json",
                """{ "name": "lib", "types": "./dist/index.d.ts" }""",
            ),
            TestFile(
                "node_modules/lib/dist/index.d.ts",
                "export declare function <def>run(): void;",
            ),
            TestFile(
                "main.ts",
                "import { run } from 'lib';\n<ref>run();",
            ),
        )
    }

    @Test
    fun `parameter`() {
        one("function f(<def>a: number) { return <ref>a; }")
    }

    @Test
    fun `parameter property`() {
        one("class A { constructor(private readonly <def>name: string) {} m() { return this.<ref>name; } }")
    }

    @Test
    fun `partial mapped type`() {
        withLib(
            "type Partial<T> = { [K in keyof T]?: T[K] };\ninterface P { <def>x: number }\ndeclare const p: "
            + "Partial<P>;\np.<ref>x;",
        )
    }

    @Test
    fun `re-export`() {
        check(
            TestFile("a.ts", "export class <def>A {}"),
            TestFile("index.ts", "export { A } from './a';"),
            TestFile(
                "main.ts",
                "import { A } from './index';\n<ref>A;",
            ),
        )
    }

    @Test
    fun `recursive tuple alias`() {
        withLib(
            "type Expr = [Expr, Expr, Expr, Expr, Expr, Expr, Expr, Expr] | { <def>v: number };\ndeclare const e: "
            + "Expr;\ne.<ref>v;",
        )
    }

    @Test
    fun `return type chain`() {
        one("class B { <def>done() {} }\nclass A { next(): B { return new B(); } }\nnew A().next().<ref>done();")
    }

    @Test
    fun `self extending class static member`() {
        unresolved("class A extends A {}\nA.<ref>nope;")
    }

    @Test
    fun `static assignment`() {
        check(
            TestFile(
                "model.js",
                "function Model() {}\nModel.<def>findAll = function () {};\nmodule.exports = Model;",
            ),
            TestFile(
                "main.js",
                "const Model = require('./model');\nModel.<ref>findAll();",
            ),
        )
    }

    @Test
    fun `static member`() {
        one("class A { static <def>create() { return new A(); } }\nA.<ref>create();")
    }

    @Test
    fun `string method`() {
        check(
            TestFile(
                "lib.d.ts",
                lib.replace(
                    "interface String { toUpperCase",
                    "interface String { <def>toUpperCase",
                ),
            ),
            TestFile("main.ts", "'a'.<ref>toUpperCase();"),
        )
    }

    @Test
    fun `targets in several files are in path order`() {
        val names = listOf("e", "c", "a", "d", "b").map { "$it.d.ts" }
        val files = names.map { TestFile(it, "declare function go(): void;") }
        val targets = resolve.targets(
            *files.toTypedArray(),
            TestFile("main.ts", "<ref>go();"),
        )
        assertEquals(
            names.sorted(),
            targets.map { it.containingFile.name },
        )
    }

    @Test
    fun `then callback`() {
        withLib("class Item { <def>id = 1 }\ndeclare function load(): Promise<Item>;\nload().then(i => i.<ref>id);")
    }

    @Test
    fun `this return type`() {
        withLib(
            "class Item { <def>id = 1 }\nconst m = new Map<string, Item>();\nm.set('a', new "
            + "Item()).get('a')?.<ref>id;",
        )
    }

    @Test
    fun `tsconfig paths`() {
        check(
            TestFile(
                "tsconfig.json",
                """{ "compilerOptions": { "baseUrl": ".", "paths": { "@/*": ["src/*"] } } }""",
            ),
            TestFile(
                "src/models/user.ts",
                "export class <def>User {}",
            ),
            TestFile(
                "src/main.ts",
                "import { User } from '@/models/user';\n<ref>User;",
            ),
        )
    }

    @Test
    fun `type alias object`() {
        one("type P = { <def>x: number };\ndeclare const p: P;\np.<ref>x;")
    }

    @Test
    fun `type parameter`() {
        one("function f<<def>T>(x: <ref>T) {}")
    }

    @Test
    fun `type vs value namespace`() {
        one("const Point = 1;\ninterface <def>Point { x: number }\nlet p: <ref>Point;")
    }

    @Test
    fun `types package`() {
        check(
            TestFile("package.json", "{}"),
            TestFile(
                "node_modules/@types/dep/index.d.ts",
                "export function <def>go(): void;",
            ),
            TestFile(
                "node_modules/dep/index.js",
                "exports.go = () => {};",
            ),
            TestFile(
                "main.ts",
                "import { go } from 'dep';\n<ref>go();",
            ),
        )
    }

    @Test
    fun `unresolved`() {
        unresolved("<ref>nope;")
    }

    /** Resolution of <ref> never reaches a file under [forbidden]. */
    private fun checkNotIn(
        forbidden: String,
        vararg files: TestFile,
    ) {
        val paths = resolve
            .targets(*files)
            .mapNotNull { it.containingFile?.virtualFile?.path }
        assertTrue(
            paths.toString(),
            paths.none { forbidden in it },
        )
    }

    private fun withLib(code: String) {
        check(
            TestFile("lib.d.ts", lib),
            TestFile("main.ts", code),
        )
    }
}

package me.kevinlot.lite.typescript

import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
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
            "types.d.ts" to "declare module 'fsx' { export function <def>read(): string; }",
            "main.ts" to "import { read } from 'fsx';\n<ref>read();",
        )
    }

    @Test
    fun `annotated parameter`() = one("class A { <def>x = 1 }\nfunction f(a: A) { return a.<ref>x; }")

    @Test
    fun `arrow parameter`() = one("const f = <def>x => <ref>x;")

    @Test
    fun `as expression`() = one("class A { <def>x = 1 }\n(data as A).<ref>x;")

    @Test
    fun `await promise`() {
        withLib("class Item { <def>id = 1 }\ndeclare function load(): Promise<Item>;\nasync function f() { (await load()).<ref>id; }")
    }

    @Test
    fun `bare specifier never above the project`() {
        checkNotIn(
            "outer/node_modules",
            "outer/node_modules/lib/index.d.ts" to "export function run(): void;",
            "outer/app/package.json" to "{}",
            "outer/app/main.ts" to "import { run } from 'lib';\n<ref>run();",
        )
    }

    @Test
    fun `block scope`() = one("let <def>x = 1;\n{ let x = 2; }\nconsole.log(<ref>x);")

    @Test
    fun `callback parameter`() = withLib("class Item { <def>id = 1 }\nconst xs: Item[] = [];\nxs.map(x => x.<ref>id);")

    @Test
    fun `callback through generic return`() {
        withLib("class Item { <def>id = 1 }\nconst xs = [new Item()];\nxs.map(x => x).find(y => y.<ref>id === 1);")
    }

    @Test
    fun `catch parameter`() = one("try {} catch (<def>e) { <ref>e; }")

    @Test
    fun `closure`() = one("const <def>limit = 3;\nconst f = () => () => <ref>limit;")

    @Test
    fun `commonjs exported object member`() {
        check(
            "util.js" to "module.exports = {\n  <def>plain: function (a) { return a; },\n  value: 42,\n};",
            "main.js" to "const u = require('./util');\nu.<ref>plain(1);",
        )
    }

    @Test
    fun `commonjs exported object value`() {
        check(
            "util.js" to "module.exports = {\n  plain: function (a) { return a; },\n  <def>value: 42,\n};",
            "main.js" to "const u = require('./util');\nu.<ref>value;",
        )
    }

    @Test
    fun `commonjs module exports object`() {
        check(
            "util.js" to "function <def>helper() {}\nmodule.exports = { helper };",
            "main.js" to "const { helper } = require('./util');\n<ref>helper();",
        )
    }

    @Test
    fun `commonjs require`() {
        check("util.js" to "exports.<def>helper = function () {};", "main.js" to "const u = require('./util');\nu.<ref>helper();")
    }

    @Test
    fun `cyclic interfaces element`() {
        resolve.none(
            "lib.d.ts" to lib,
            "main.ts" to "interface A extends B {}\ninterface B extends A {}\ndeclare const xs: A;\nfor (const x of xs) x.<ref>nope;",
        )
    }

    @Test
    fun `deeply nested expression`() {
        val depth = 20_000
        val file = myFixture.configureByText("a.ts", "x = " + "(".repeat(depth) + "1" + ")".repeat(depth) + ";\nconst after = 1;")
        assertNotNull(PsiTreeUtil.findChildrenOfType(file, TsNamedDecl::class.java).firstOrNull { it.name == "after" })
    }

    @Test
    fun `default import`() = check("util.ts" to "export default function <def>main() {}", "main.ts" to "import m from './util';\n<ref>m();")

    @Test
    fun `destructured member key`() = one("interface P { <def>name: string }\ndeclare const p: P;\nconst { <ref>name: n } = p;")

    @Test
    fun `destructured parameter type`() = one("class A { <def>m() {} }\nfunction f({ a }: { a: A }) { a.<ref>m(); }")

    @Test
    fun `destructuring`() = one("const { a, b: <def>c } = obj;\n<ref>c;")

    @Test
    fun `enum member`() = one("enum Color { Red, <def>Green }\nColor.<ref>Green;")

    @Test
    fun `es5 prototype method`() {
        check(
            "queue.js" to "function Queue() {}\nQueue.prototype.<def>push = function (x) {};\nmodule.exports = Queue;",
            "main.js" to "const Queue = require('./queue');\nconst q = new Queue();\nq.<ref>push(1);",
        )
    }

    @Test
    fun `es5 this member`() = check("main.js" to "function Counter() {\n  this.<def>count = 0;\n}\nconst c = new Counter();\nc.<ref>count;")

    /** @types/node: `import assert from "node:assert/strict"`, `export =` a function merged with a namespace re-exporting aliases. */
    @Test
    fun `export assignment of merged function and namespace`() {
        check(
            "node.d.ts" to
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
            "main.ts" to "import assert from 'node:assert/strict';\nassert.<ref>equal(1, 1);",
        )
    }

    @Test
    fun `export star`() {
        check(
            "a.ts" to "export class <def>A {}",
            "lib/index.ts" to "export * from '../a';",
            "main.ts" to "import { A } from './lib';\n<ref>A;",
        )
    }

    @Test
    fun `for of element`() = withLib("class Item { <def>id = 1 }\ndeclare const xs: Item[];\nfor (const x of xs) x.<ref>id;")

    @Test
    fun `function hoisting`() = one("<ref>g();\nfunction <def>g() {}")

    @Test
    fun `generic argument`() {
        one("class Item { <def>id = 1 }\ninterface Box<T> { value: T }\ndeclare const b: Box<Item>;\nb.value.<ref>id;")
    }

    @Test
    fun `generic base`() {
        one("class Item { <def>id = 1 }\nclass Box<T> { value!: T }\nclass Items extends Box<Item> {}\nnew Items().value.<ref>id;")
    }

    @Test
    fun `global variable`() {
        check(
            "lib.d.ts" to lib.replace("declare var console: { log(", "declare var console: { <def>log("),
            "main.ts" to "console.<ref>log(1);",
        )
    }

    @Test
    fun `hoisted var`() = one("function f() {\n  if (a) { var <def>v = 1; }\n  return <ref>v;\n}")

    @Test
    fun `import alias`() = check("util.ts" to "export const <def>x = 1;", "main.ts" to "import { x as y } from './util';\n<ref>y;")

    @Test
    fun `import specifier itself`() = check("util.ts" to "export const <def>x = 1;", "main.ts" to "import { <ref>x } from './util';")

    @Test
    fun `imported class member`() {
        check("a.ts" to "export class A { <def>m() {} }", "main.ts" to "import { A } from './a';\nnew A().<ref>m();")
    }

    @Test
    fun `inferred return type`() {
        check("main.js" to "class B { <def>done() {} }\nfunction make() { return new B(); }\nmake().<ref>done();")
    }

    @Test
    fun `inherited method`() = one("class B { <def>m() {} }\nclass A extends B {}\nnew A().<ref>m();")

    /** `is` on a new line is a member, not the rest of the type before it. */
    @Test
    fun `interface member called is`() = one("class V {}\ninterface A {\n  v: V\n  <def>is: V\n}\ndeclare const a: A;\na.<ref>is;")

    @Test
    fun `interface extends`() = one("interface B { <def>b: number }\ninterface A extends B {}\ndeclare const a: A;\na.<ref>b;")

    @Test
    fun `interface member`() = one("interface P { <def>name: string }\nconst p: P = load();\np.<ref>name;")

    @Test
    fun `javascript this assignment`() {
        check("main.js" to "class A {\n  constructor() { this.<def>count = 0; }\n  inc() { this.<ref>count++; }\n}")
    }

    @Test
    fun `js extension maps to ts`() = check("a.ts" to "export class <def>A {}", "main.ts" to "import { A } from './a.js';\n<ref>A;")

    @Test
    fun `jsconfig alias`() {
        check(
            "src/svc.js" to "export function <def>svc() {}",
            "jsconfig.json" to "{ \"compilerOptions\": { \"baseUrl\": \".\", \"paths\": { \"@/*\": [\"src/*\"] } } }",
            "main.js" to "import { svc } from '@/svc';\n<ref>svc();",
        )
    }

    @Test
    fun `jsx attribute expression`() = check("App.tsx" to "const <def>label = 'x';\nconst a = <div title={<ref>label}>{label}</div>;")

    @Test
    fun `jsx component`() {
        check(
            "Badge.tsx" to "export function <def>Badge() { return <span/>; }",
            "App.tsx" to "import { Badge } from './Badge';\nconst a = <<ref>Badge />;",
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
    fun `local`() = one("function f() {\n  const <def>x = 1;\n  return <ref>x;\n}")

    @Test
    fun `method via this`() = one("class A {\n  <def>m() {}\n  n() { this.<ref>m(); }\n}")

    @Test
    fun `module exports class`() {
        check("k.js" to "class <def>K {}\nmodule.exports = K;", "main.js" to "const K = require('./k');\nnew <ref>K();")
    }

    @Test
    fun `module specifier navigates to file`() {
        resolve.toFile("util.ts", "util.ts" to "export const x = 1;", "main.ts" to "import { x } from '<ref>./util';")
    }

    @Test
    fun `named import`() {
        check("util.ts" to "export function <def>helper() {}", "main.ts" to "import { helper } from './util';\n<ref>helper();")
    }

    @Test
    fun `namespace import`() = check("util.ts" to "export class <def>K {}", "main.ts" to "import * as u from './util';\nnew u.<ref>K();")

    @Test
    fun `namespace member`() = one("namespace Geo { export function <def>area() {} }\nGeo.<ref>area();")

    @Test
    fun `new from constructor interface`() = withLib("class Item { <def>id = 1 }\nconst m = new Map<string, Item>();\nm.get('a')?.<ref>id;")

    @Test
    fun `object literal`() = one("const o = { <def>size: 1, grow() {} };\no.<ref>size;")

    @Test
    fun `optional chaining`() = one("class A { <def>x = 1 }\ndeclare const a: A | undefined;\na?.<ref>x;")

    @Test
    fun `package exports`() {
        check(
            "package.json" to "{}",
            "node_modules/@s/p/package.json" to
                """{ "exports": { ".": { "types": "./types/main.d.ts", "default": "./main.js" }, "./sub": "./sub.js" } }""",
            "node_modules/@s/p/types/main.d.ts" to "export interface <def>Opts {}",
            "main.ts" to "import type { Opts } from '@s/p';\nlet o: <ref>Opts;",
        )
    }

    @Test
    fun `package exports pattern longer than subpath`() {
        check(
            "package.json" to "{}",
            "node_modules/p/package.json" to """{ "exports": { "./a*a": "./x/*.js" } }""",
            "node_modules/p/a.d.ts" to "export function <def>go(): void;",
            "main.ts" to "import { go } from 'p/a';\n<ref>go();",
        )
    }

    @Test
    fun `package types entry`() {
        check(
            "package.json" to """{ "dependencies": { "lib": "1.0.0" } }""",
            "node_modules/lib/package.json" to """{ "name": "lib", "types": "./dist/index.d.ts" }""",
            "node_modules/lib/dist/index.d.ts" to "export declare function <def>run(): void;",
            "main.ts" to "import { run } from 'lib';\n<ref>run();",
        )
    }

    @Test
    fun `parameter`() = one("function f(<def>a: number) { return <ref>a; }")

    @Test
    fun `parameter property`() = one("class A { constructor(private readonly <def>name: string) {} m() { return this.<ref>name; } }")

    @Test
    fun `partial mapped type`() {
        withLib("type Partial<T> = { [K in keyof T]?: T[K] };\ninterface P { <def>x: number }\ndeclare const p: Partial<P>;\np.<ref>x;")
    }

    @Test
    fun `re-export`() {
        check(
            "a.ts" to "export class <def>A {}",
            "index.ts" to "export { A } from './a';",
            "main.ts" to "import { A } from './index';\n<ref>A;",
        )
    }

    @Test
    fun `recursive tuple alias`() {
        withLib("type Expr = [Expr, Expr, Expr, Expr, Expr, Expr, Expr, Expr] | { <def>v: number };\ndeclare const e: Expr;\ne.<ref>v;")
    }

    @Test
    fun `return type chain`() = one("class B { <def>done() {} }\nclass A { next(): B { return new B(); } }\nnew A().next().<ref>done();")

    @Test
    fun `self extending class static member`() = unresolved("class A extends A {}\nA.<ref>nope;")

    @Test
    fun `static assignment`() {
        check(
            "model.js" to "function Model() {}\nModel.<def>findAll = function () {};\nmodule.exports = Model;",
            "main.js" to "const Model = require('./model');\nModel.<ref>findAll();",
        )
    }

    @Test
    fun `static member`() = one("class A { static <def>create() { return new A(); } }\nA.<ref>create();")

    @Test
    fun `string method`() {
        check(
            "lib.d.ts" to lib.replace("interface String { toUpperCase", "interface String { <def>toUpperCase"),
            "main.ts" to "'a'.<ref>toUpperCase();",
        )
    }

    @Test
    fun `then callback`() = withLib("class Item { <def>id = 1 }\ndeclare function load(): Promise<Item>;\nload().then(i => i.<ref>id);")

    @Test
    fun `this return type`() {
        withLib("class Item { <def>id = 1 }\nconst m = new Map<string, Item>();\nm.set('a', new Item()).get('a')?.<ref>id;")
    }

    @Test
    fun `tsconfig paths`() {
        check(
            "tsconfig.json" to """{ "compilerOptions": { "baseUrl": ".", "paths": { "@/*": ["src/*"] } } }""",
            "src/models/user.ts" to "export class <def>User {}",
            "src/main.ts" to "import { User } from '@/models/user';\n<ref>User;",
        )
    }

    @Test
    fun `type alias object`() = one("type P = { <def>x: number };\ndeclare const p: P;\np.<ref>x;")

    @Test
    fun `type parameter`() = one("function f<<def>T>(x: <ref>T) {}")

    @Test
    fun `type vs value namespace`() = one("const Point = 1;\ninterface <def>Point { x: number }\nlet p: <ref>Point;")

    @Test
    fun `types package`() {
        check(
            "package.json" to "{}",
            "node_modules/@types/dep/index.d.ts" to "export function <def>go(): void;",
            "node_modules/dep/index.js" to "exports.go = () => {};",
            "main.ts" to "import { go } from 'dep';\n<ref>go();",
        )
    }

    @Test
    fun `unresolved`() = unresolved("<ref>nope;")

    /** Resolution of <ref> never reaches a file under [forbidden]. */
    private fun checkNotIn(
        forbidden: String,
        vararg files: Pair<String, String>,
    ) {
        var refFile: String? = null
        var refOffset = -1
        for ((path, raw) in files) {
            var text = raw.trimIndent()
            val r = text.indexOf("<ref>")
            if (r >= 0) {
                refFile = path
                refOffset = r
                text = text.removeRange(r, r + 5)
            }
            myFixture.addFileToProject(path, text)
        }
        val file = myFixture.configureFromTempProjectFile(refFile!!)
        val ref = file.findReferenceAt(refOffset) as? PsiPolyVariantReference ?: error("no reference at <ref>")
        val paths = ref
            .multiResolve(false)
            .mapNotNull { it.element?.containingFile?.virtualFile?.path }
        assertTrue(paths.toString(), paths.none { forbidden in it })
    }

    private fun withLib(code: String) = check("lib.d.ts" to lib, "main.ts" to code)
}

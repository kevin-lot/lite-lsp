package me.kevinlot.lite.typescript

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.parses
import me.kevinlot.lite.typescript.resolve.TsEnvironments

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class TsTestCase : BasePlatformTestCase() {
    /** A tiny standard library: a script, so its declarations are global (like lib.es5.d.ts). */
    protected val lib = """
        interface Array<T> {
            length: number;
            map<U>(callbackfn: (value: T, index: number, array: T[]) => U): U[];
            find(predicate: (value: T) => boolean): T | undefined;
            forEach(callbackfn: (value: T) => void): void;
        }
        interface String { toUpperCase(): string; }
        interface Number { toFixed(digits?: number): string; }
        interface Boolean {}
        interface RegExp {}
        interface Object { toString(): string; }
        interface Function { call(thisArg: any): any; }
        interface Promise<T> { then<R>(onfulfilled: (value: T) => R): Promise<R>; }
        interface Map<K, V> { get(key: K): V | undefined; set(key: K, value: V): this; }
        interface MapConstructor { new <K, V>(): Map<K, V>; }
        declare var Map: MapConstructor;
        declare var console: { log(...data: any[]): void };
        """
        .trimIndent()

    protected val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture, parses = true)
        }

    override fun tearDown() {
        try {
            TsEnvironments
                .getInstance(project)
                .clearForTests()
        } finally {
            super.tearDown()
        }
    }

    protected fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    protected fun one(code: String) {
        check(TestFile("main.ts", code))
    }

    protected fun parses(
        name: String,
        code: String,
    ) {
        myFixture.parses(name, code)
    }

    protected fun unresolved(code: String) {
        resolve.none(TestFile("main.ts", code))
    }
}

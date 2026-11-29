plugins {
    id("lite.module")
    `java-test-fixtures`
}

// src/testFixtures: what the tests of every module share (LiteCorpus), on the platform the module compiles against
configurations.testFixturesCompileOnly { extendsFrom(configurations.compileOnly.get()) }

// the asserts of MarkedResolve: each module's tests bring JUnit (lite.module)
dependencies { testFixturesCompileOnly("junit:junit:4.13.2") }

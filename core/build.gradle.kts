plugins {
    id("lite.module")
    `java-test-fixtures`
}

// src/testFixtures: what the tests of every module share (LiteCorpus), on the platform the module compiles against
configurations.testFixturesCompileOnly { extendsFrom(configurations.compileOnly.get()) }

package me.kevinlot.lite.groovy

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class GroovyParserTest : GroovyTestCase() {
    @Test
    fun `broken code does not stop the parser`() {
        val file = myFixture.configureByText(
            "broken.groovy",
            "def x = (1 +\nclass A { def m( { ] }\n\"unclosed \${a\nfoo(",
        )
        assertNotNull(firstError(file))
        assertEquals(file.text.length, file.node.textLength)
        assertNotNull(PsiTreeUtil.findChildOfType(
            file,
            GroovyClass::class.java,
        ))
    }

    @Test
    fun `empty file`() {
        assertEmpty(parses("empty.groovy", "").children)
        parses("blank.groovy", "\n  // nothing\n")
    }

    @Test
    fun `parses a build gradle`() {
        parses(
            "build.gradle",
            """
            buildscript {
                ext.kotlinVersion = '2.0.0'
                repositories { mavenCentral() }
                dependencies { classpath "org.jetbrains.kotlin:kotlin-gradle-plugin:${'$'}kotlinVersion" }
            }

            plugins {
                id 'java'
                id 'org.springframework.boot' version '3.2.0' apply false
            }

            apply plugin: 'groovy'
            apply from: 'gradle/lint.gradle'

            group = 'com.acme'
            version = '1.0-SNAPSHOT'
            sourceCompatibility = JavaVersion.VERSION_17

            def libs = [junit: 'org.junit.jupiter:junit-jupiter:5.10.0']

            repositories {
                mavenCentral()
                maven { url 'https://repo.acme.io/releases'; credentials { username = findProperty('user') ?: '' } }
            }

            dependencies {
                implementation project(':core')
                implementation group: 'org.apache.commons', name: 'commons-lang3', version: '3.14.0'
                implementation('com.acme:lib:1.0') { exclude group: 'log4j', module: 'log4j' }
                testImplementation libs.junit
                testRuntimeOnly "org.junit.platform:junit-platform-launcher"
            }

            sourceSets { main { groovy { srcDirs = ['src/main/groovy'] } } }

            test {
                useJUnitPlatform()
                testLogging { events 'passed', 'failed' }
                maxParallelForks = Runtime.runtime.availableProcessors() / 2 ?: 1
            }

            task copyDocs(type: Copy, dependsOn: 'build') {
                from 'docs'
                into "${'$'}buildDir/docs"
                doLast { println "Copied to ${'$'}{destinationDir}" }
            }

            tasks.register('hello') { doLast { logger.lifecycle "Hello ${'$'}project.name" } }
            tasks.withType(JavaCompile).configureEach { options.encoding = 'UTF-8' }
            subprojects { p -> p.afterEvaluate { if (p.plugins.hasPlugin('java')) p.tasks.test.enabled = false } }
        """,
        )
    }

    @Test
    fun `parses a declarative Jenkinsfile`() {
        parses(
            "Jenkinsfile",
            """
            #!/usr/bin/env groovy
            @Library('shared-lib@main') _
            import com.acme.Deployer

            def version = '1.0'

            pipeline {
                agent { docker { image 'gradle:8'; args '-v /cache:/cache' } }
                options { timeout(time: 30, unit: 'MINUTES'); disableConcurrentBuilds() }
                parameters {
                    string(name: 'ENV', defaultValue: 'dev', description: 'Target')
                    booleanParam name: 'DRY_RUN', defaultValue: false
                }
                environment {
                    APP = "shapes-${'$'}{env.BRANCH_NAME}"
                    TOKEN = credentials('api-token')
                }
                stages {
                    stage('Build') {
                        steps {
                            sh './gradlew build'
                            script {
                                version = sh(script: 'git describe', returnStdout: true).trim()
                                def parts = version.split(/\./)
                                currentBuild.displayName = "#${'$'}{env.BUILD_NUMBER} ${'$'}version"
                            }
                        }
                    }
                    stage('Test') {
                        when { anyOf { branch 'main'; expression { params.ENV == 'prod' } } }
                        parallel {
                            stage('Unit') { steps { sh "./gradlew test -Pversion=${'$'}{version}" } }
                            stage('Lint') { steps { sh 'make lint' } }
                        }
                    }
                    stage('Deploy') {
                        steps {
                            deployApp env: params.ENV, version: version
                            notifySlack "Deployed ${'$'}version"
                        }
                    }
                }
                post {
                    always { junit '**/build/test-results/**/*.xml' }
                    failure { mail to: 'team@acme.io', subject: "Failed: ${'$'}{currentBuild.fullDisplayName}", body: env.BUILD_URL }
                }
            }
        """,
        )
    }

    @Test
    fun `parses classes`() {
        parses(
            "Shapes.groovy",
            """
            package shapes.model

            import groovy.transform.CompileStatic
            import static java.lang.Math.*
            import java.util.concurrent.TimeUnit as Unit

            @CompileStatic
            abstract class Shape implements Comparable<Shape>, Serializable {
                static final double EPSILON = 1e-9
                protected String name
                private Map<String, List<Integer>> tags = [:]
                def meta

                Shape(String name) { this.name = name }

                abstract double area()

                @Override
                int compareTo(Shape other) { area() <=> other.area() }

                static <T extends Shape> T largest(List<T> shapes) { shapes.max { it.area() } }

                String toString() { "${'$'}name(${'$'}{area().round(2)})" }

                static class Builder { Shape build() { null } }
            }

            interface Scalable { Shape scaled(double factor) }

            trait Named { String label() { "named" } }

            enum Color {
                RED('r'), GREEN('g') { String code() { 'G' } }, BLUE('b');
                final String code
                Color(String code) { this.code = code }
            }

            @interface Marker { String value() default "" }

            class Circle extends Shape implements Scalable, Named {
                double radius
                Circle(double radius) { super('circle'); this.radius = radius }
                double area() { PI * radius ** 2 }
                Shape scaled(double factor) { new Circle(radius * factor) }
                def "spock style name"() { expect: area() > 0 }
            }
        """,
        )
    }

    @Test
    fun `parses command chains`() {
        val file = parses(
            "chains.groovy",
            """
            println x
            println "a", b
            sh script: 'ls', returnStdout: true
            status = sh returnStatus: true, script: 'true'
            def out = sh(script: 'ls').trim()
            id 'java' version '1.0' apply false
            id('org.x') version '2.0'
            implementation 'a:b:c'
            compile project(':core'), files('lib.jar')
            checkout scm
            run [1, 2]
            list[0].foo bar
            take 2 pills of medicine
        """,
        )
        val calls = PsiTreeUtil
            .findChildrenOfType(file, GroovyCall::class.java)
            .map { it.text }
        // `run [1, 2]` is an index (`run[1, 2]`), as for Groovy itself (`println [1, 2]` reads a property `println`)
        listOf(
            "println x",
            "println \"a\", b",
            "id 'java' version '1.0' apply false",
            "take 2 pills of",
            "sh returnStatus: true, script: 'true'",
        )
            .forEach { assertTrue(it, it in calls) }
    }

    @Test
    fun `parses statements and expressions`() {
        parses(
            "script.groovy",
            """
            def (a, b) = [1, 2]
            def (int c, String d) = [3, 'x']
            int i = 0, j = 1
            final List<String> names = ['x', 'y'] as List<String>
            def map = [a: 1, 'b': 2, (c): 3, *: other, "${'$'}{d}": 4]
            def empty = [:]
            x = cond ? a : b ?: c
            y = (String) obj
            z = obj as int[]
            if (a in names && !(b instanceof Integer) || c !in [1, 2]) println a else println b
            if (a) { b } else if (c) { d } else { a }
            for (int k = 0; k < 10; k++) { continue }
            for (name in names) println name
            for (String s : names) { break }
            while (i < 3) i++
            do { i-- } while (i > 0)
            outer:
            for (q in 1..3) { if (q == 2) break outer }
            switch (a) {
                case 1: println 'one'; break
                case 2..5:
                case [7, 8]:
                    println 'few'
                    break
                case String: return
                default: println 'many'
            }
            def kind = switch (a) { case 1 -> 'one'; default -> 'other' }
            try { risky() } catch (IOException | IllegalStateException e) { throw e } catch (e) { log e } finally { done() }
            try (def r = open()) { r.read() }
            synchronized (lock) { counter++ }
            assert a == 1 : "a is ${'$'}a"
            def square = { n -> n * n }
            def add = { int p, int q = 2 -> p + q }
            def nothing = { -> 42 }
            def lambda = (p, q) -> p + q
            def inc = v -> v + 1
            names.each { println it }.collect { it.size() }
            names.eachWithIndex { n, idx ->
                println "${'$'}idx: ${'$'}n"
            }
            def r1 = a >> 2
            def r2 = a >>> 2 << 1
            r1 >>= 1
            def p = names*.size()
            def m = this.&square
            def ref = String::valueOf
            def len = names?.first()?.length() ?: 0
            def range = (0..<names.size()).step(2)
            def bits = ~a & b | c ^ d
            println(names[0], names[-1], map['a'], map.'b', map."${'$'}d")
            def arr = new int[3]
            def obj2 = new ArrayList<String>(10) { int size() { 0 } }
            def pattern = ~/\d+/
            def half = total / 2 / count
            def text = '''raw ${'$'}x'''
            def multi = ${'"'}""
                Hello ${'$'}{names.join(', ')}
            ""${'"'}
            return
        """,
        )
    }

    @Test
    fun `reads calls without parentheses`() {
        val calls = mapOf(
            "a[0] b" to "a[0] b",
            "a b\n{ c }" to "a b",
            "a\n{ c }" to "a\n{ c }",
            "a (b) -> b" to "a (b) -> b",
            "a b -> b" to "a b -> b",
            "return a 1" to "a 1",
            "a b: 1, 'c': 2" to "a b: 1, 'c': 2",
        )
        calls.forEach { (code, call) ->
            assertEquals(
                code,
                call,
                PsiTreeUtil.findChildOfType(
                    parses("a.groovy", code),
                    GroovyCall::class.java,
                )?.text,
            )
        }
        listOf(
            "a [1]",
            "a\nb",
            "a - b",
            "a as B",
            "a\n[1]",
            "a in b",
        ).forEach {
            assertNull(
                it,
                PsiTreeUtil.findChildOfType(
                    parses("a.groovy", it),
                    GroovyCall::class.java,
                ),
            )
        }
    }

    @Test
    fun `reads casts and parentheses`() {
        fun types(code: String): List<String> {
            return PsiTreeUtil
                .findChildrenOfType(
                    parses("a.groovy", code),
                    GroovyType::class.java,
                )
                .map { it.text }
        }
        val casts = listOf(
            "(A) b",
            "(A) !b",
            "(A) [1]",
            "(A) { b }",
            "(A)(b)",
            "(a.b.A) b",
            "(A[]) b",
            "(A) () -> b",
            "(A) (b) -> b",
        )
        casts.forEach { assertTrue(it, types(it).isNotEmpty()) }
        assertEmpty(PsiTreeUtil.findChildrenOfType(
            parses("a.groovy", "x = (int) ++i"),
            GroovyCall::class.java,
        ))
        listOf(
            "(a) + b",
            "(a) - b",
            "(a)(b)",
            "(a)\nb",
            "(a) in b",
            "(a)[0]",
            "(A).b",
        )
            .forEach { assertEmpty(it, types(it)) }
    }

    @Test
    fun `reads contextual keywords as names`() {
        parses(
            "names.groovy",
            """
            def as = 1, in = 2, record = 3, trait = 4, var = 5, yield = 6
            var x = 1
            val y = 2
            var (a, b) = [1, 2]
            record = var + yield
            var(1)
            yield 1
            record R<T>(int a, T b) implements I { R { a = 1 } }
            sealed interface S permits A, B { }
            non-sealed class A implements S { }
            def k = switch (x) { case 1: yield 2; case 2, 3 -> { yield 3 }; default -> 4 }
        """,
        )
    }

    @Test
    fun `reads declarations and expressions that look the same`() {
        fun variables(code: String): List<String?> {
            return PsiTreeUtil
                .findChildrenOfType(
                    parses("a.groovy", code),
                    GroovyVariable::class.java,
                )
                .map { it.name }
        }
        mapOf(
            "Foo bar" to listOf("bar"),
            "Map<String, List<A>> bar" to listOf("bar"),
            "a.b.Foo[] bar" to listOf("bar"),
            "foo bar = 1" to listOf("bar"),
            "foo bar" to emptyList(),
            "a < b" to emptyList(),
            "{ a, B b = c(1) -> b }" to listOf("a", "b"),
            "x = { a\n b -> c }" to listOf("b"),
            "x = { a.b }" to emptyList(),
            "for (a in b) { }" to listOf("a"),
            "for (int i = 0, j = 1; i < 1; i++) { }" to listOf("i", "j"),
            "for (;;) { }" to emptyList(),
            "try { } catch (A | B e) { }" to listOf("e"),
        )
            .forEach { (code, names) -> assertEquals(code, names, variables(code)) }
    }

    @Test
    fun `reads members on the line after a field`() {
        val file = parses(
            "A.groovy",
            "class A {\n  String name\n  {\n    name = 'x'\n  }\n  int a = 5\n  <T> T foo(T t) { t }\n}",
        )
        val cls = PsiTreeUtil.findChildOfType(file, GroovyClass::class.java)
        assertEquals(
            listOf("name", "a"),
            cls?.fields?.map { it.name },
        )
        assertEquals(
            listOf("foo"),
            cls?.methods?.map { it.name },
        )
        val record = parses(
            "R.groovy",
            "record R(int a) {\n  R\n  {\n    a = 1\n  }\n  @A\n  <T extends B> T foo() { }\n}",
        )
        assertEquals(
            listOf("R", "foo"),
            PsiTreeUtil.findChildOfType(record, GroovyClass::class.java)?.methods?.map { it.name },
        )
    }

    @Test
    fun `reads question marks`() {
        parses(
            "a.groovy",
            "a ? [b] : c\na ?[b] : c\na ? [b].size() : c\na?[0]\na ?: b\na ? b : c ? d : e\na\n  ? b\n  : c\n",
        )
    }

    @Test
    fun `reads statements on more than one line`() {
        parses(
            "lines.groovy",
            """
            if (a)
                b
            else
                c
            if (a) b; else c
            try { a }
            catch (e) { b }
            finally { c }
            a = b
                && c
            a
                .b()
                ?.c { d }
            a = (b
                + c)
            a = b \
                + c
            def m(
                int a,
                int b,
            ) { }
            assert a :
                b
        """,
        )
    }
}

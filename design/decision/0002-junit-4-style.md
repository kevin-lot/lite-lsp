# 0002. Tests in the JUnit 4 style
- Date: 2026-12-16
- Status: accepted

## Context

The tests extend `BasePlatformTestCase`, a `junit.framework.TestCase`: the style of JUnit 3. A test was a method
named `test ...`, with no annotation. The library is JUnit 4.13.2, which also runs this style.

A list of cases was one test with a loop. Its failure named the failing cases in one message, and one case that
threw stopped the cases after it.

## Decision

### Style

- Each test class has `@RunWith(JUnit4::class)` and still extends `BasePlatformTestCase` (or a `<P>TestCase`).
- Each test has `@Test` and a name without `test `.
- A class without the platform extends no class and uses the asserts of `org.junit.Assert`.

### Cases

A list of independent cases is a class of its own with `@RunWith(Parameterized::class)` of JUnit
(`org.junit.runners.Parameterized`): one test for each case, named `{index} {file}`. Example: `FmtLongLineTest`,
`FmtLinearTimeTest`.

## Other options

- JUnit 5: `BasePlatformTestCase` and its fixtures are JUnit 3 and 4 classes. JUnit 5 needs other fixtures and a
  rewrite of each test.
- `com.intellij.testFramework.Parameterized`: it needs its own `Parameters` annotation and is made for the tests of
  IntelliJ.
- A library for parameters by method (JUnitParams): one more dependency for few lists.
- Keep the JUnit 3 style: a test with no annotation and a name that starts with `test ` is not the current form of
  JUnit.

## Consequences

- JUnit 4 runs the tests in another order than JUnit 3. A test that passed only because of the order now fails:
  this showed that the Python environment kept its source roots from the load.
- New tests use this style.

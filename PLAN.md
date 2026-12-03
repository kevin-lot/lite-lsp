# Plan: fixes and optimizations for Lite

Audit date: 2026-12-03, on commit `7263ab3` (tag `v0.48.7`). Each task below was checked by a measure. The
measure is given, so that you can do it again.

Not in scope: `*/src/upstream/`, the imported `.bnf` / `.flex` files, `rust/.../parser/RustParserUtil.kt`,
`build/`, `.intellijPlatform/`, `playground/`.

## Rules for the executor

- Read `CLAUDE.md` first. Its rules apply to each task.
- Do the tasks in the given order. One task = one commit. Commit only if the user asked for commits. Do not push.
  Do not create a tag.
- Each change comes with a test. Run the tests one time, to a log file, then read the reports in
  `<module>/build/test-results/test/*.xml`.
- Each `.kt` / `.kts` file that you touch: run
  `mise exec -- ktlint --ruleset=ktlint-rules/build/libs/ktlint-rules.jar --format <file>`, then the same command
  without `--format` must print nothing. Build the jar first: `mise exec -- ./gradlew --quiet :ktlint-rules:jar`.
- After each change of the plugin: `mise exec -- ./gradlew --quiet buildPlugin`.
- No `else`. Sort alphabetically what has no other order. Long options in shell commands.
- Stop and tell the user when a measure does not give the expected result. Do not guess.

## Task 1 — Keep the test results when only the version changes (CI time)


**Done** in `be173af`.
**Problem.** `build.gradle.kts` gives the version of `git describe` to all the projects (`allprojects`). The
version is different for each commit. It goes into the manifest of each module jar, so each commit runs again
`jar`, `compileTestKotlin` and `test` of all the modules. In CI run `46782286654` only `ci.yml` changed, and
all the 16 `test` tasks ran (0 from the cache, 7 min 39 s).

**Measure (done in a clone).** An empty commit, then `./gradlew :terminal:test`: `:core:jar`,
`:terminal:compileTestKotlin` and `:terminal:test` run again. With the fix: 9 tasks of the root project run,
142 are up to date, the zip is `lite-<version>.zip` and its `plugin.xml` holds the version.

**Change.** In `build.gradle.kts`:

```kotlin
allprojects {
    group = "me.kevinlot"
}
version = describedVersion.get()
```

Update the comment above `describedVersion`: only the root project has the version, because the version of a
module would be an input of its tests.

**Verify.**
1. `mise exec -- ./gradlew --quiet buildPlugin pluginRepository -PpluginUrl=https://example.invalid/v{version}/lite-{version}.zip`:
   the zip name and `build/distributions/updatePlugins.xml` hold the version of `git describe`.
2. `unzip -p build/distributions/lite-*.zip 'lite/lib/lite-*.jar' > /tmp/x.jar && unzip -p /tmp/x.jar META-INF/plugin.xml | grep '<version>'`.
3. In a scratch clone (not in this checkout): build, make an empty commit, build again with `--console=plain`.
   No `:<module>:test` task runs the second time.

**Commit.** `build: the version on the root project only, to keep the test results of the modules`

**Limit to tell the user.** The CI cache (`cache-provider: basic`) is saved only when a `*.gradle*` file
changes. The results of new commits are not saved between these changes. The user decided to keep this cache.

## Task 2 — Rust: an index of the names of a module (speed)

**Done** in `9afb48c`: 20 names of a module of 1700 globs, from 17.6 s to 0.4 s of CPU time.

**Problem.** `NameResolver.moduleScope` (`rust/src/main/kotlin/me/kevinlot/lite/rust/resolve/NameResolver.kt`)
reads all the children of the module for each name, and resolves the prefix of each glob import. Since the fix
`7263ab3`, the lookup of a glob prefix is not memoized. For a module with N globs, one name costs N × N steps.

**Measure.** A file with 1700 lines `mod gen_N { pub struct SN; } pub use gen_N::*;` and 20 functions
`fn fK(_: S<K*50>) {}`: each `S…` reference takes 1000 ms to 4500 ms to resolve. `web-sys` has such a module
(`src/features/mod.rs`, 1725 globs).

**Change.** Follow the model of `PyResolver.index` (`python/.../resolve/PyResolver.kt`, class `Index`):

1. Add a private class `ModIndex(val byName: Map<String, List<PsiElement>>, val globs: List<PsiElement>)`.
   `byName` holds, in source order, by the name they bind:
   - the items (`RsNamedElement`, but not `PAT_BINDING`);
   - the `MOD_DECL_ITEM` and `EXTERN_CRATE_ITEM` (bound name: the alias, else the identifier);
   - the `USE_SPECK` that are not globs (bound name: the alias, else `unaliasedName`; skip `as _`), the ones
     of the groups too;
   - the children of a `FOREIGN_MOD_ITEM`.
   `globs` holds the `USE_SPECK` with `T.MUL`.
2. Cache it per module: `ModuleTree.cached(mod, INDEX_KEY) { … }`.
3. `moduleScope(mod, name, ns)`: take `byName[name]`, resolve each entry as `collectFromItem` / `useLookup` do
   today, then read the globs (not when `mod` is in `GLOB_PREFIXES`). Keep `VISITING`, `GLOB_PREFIXES`, the
   memo `SCOPE_KEY` and the rule "a partial result is not memoized".
4. Keep `blockScope` on the current code path (a block is small).

The order of the results can change (names first, then globs). The tests tell if a caller needs the old order.

**Tests.** In `RsResolveTest`: keep `test a module of many globs`. Add a test that resolves 20 names of a
module with 1700 globs and asserts that the total is less than 5000 ms (today: more than 30 000 ms).

**Verify.** `mise exec -- ./gradlew --quiet :rust:test`, then with the standard library:
`RUST_SRC_LIBRARY=$(rustc --print sysroot)/lib/rustlib/src/rust/library mise exec -- ./gradlew --quiet :rust:test --rerun --no-configuration-cache`.
`RsStdlibTest` has 16 tests; `test format result` took 27 s before this task: it must not be slower.

**Commit.** `perf(rust): an index of the names and globs of a module`

## Task 3 — `ci.yml`: the order and the options of the new global rules


**Done** in `8e3052d`, and `7d71fd8`: `--rerun` is an option of the test task and must come after it.
**Problem.** The global `CLAUDE.md` (section "GitHub Actions") says: `jobs` is the last top-level key. In
`.github/workflows/ci.yml`, `jobs` is before `name`, `on` and `permissions`. Section "Shell": long options
only.

**Change.**
- Move the `jobs:` block to the end of the file. Do not change its content.
- `git log -1 --format='- %s'` → `git log --format='- %s' --max-count=1`.
- In `CLAUDE.md` and `README.md` of this project: `./gradlew -q …` → `./gradlew --quiet …`.

**Verify.** `mise x shellcheck@0.11.0 -- actionlint .github/workflows/ci.yml` prints nothing.

**Commit.** `ci: jobs as the last key, long options`

## Task 4 — Compiler warnings


**Done** in `dc8f19b` and one commit per module (`78a86e6`…`5449fe6`). Left: `JediTermWidget.terminalStarter` in
`terminal/.../TerminalKeys.kt`: its replacement does not send the keys as user input.
**Measure.** CI run `46766883433` printed these warnings (hand-written code only):

| File | Warning |
|---|---|
| `rust/.../types/RsTypes.kt` (10) | `!!` on a non-null receiver |
| `rust/.../resolve/RsIndexes.kt`, `rust/.../cargo/CargoProjects.kt` | `!!` / deprecated `findInPath` |
| `scala/.../ScalaParser.kt` (4), `ScalaResolve.kt`, `ScalaIde.kt` | unused expression, redundant cast |
| `markdown/.../MdPreview.kt` (4), `MdPsi.kt` | deprecated `compute` |
| `typescript/.../resolve/TsEnvironment.kt` (3), `angular/TsAngularLanguage.kt` | deprecated `findInPath`, `runReadAction`, `isLenient`; safe call not necessary |
| `terminal/.../TerminalKeys.kt` (2) | deprecated `terminalStarter`, `addDispatcher` |
| `python/.../resolve/PyEnvironment.kt` (2), `PyInheritance.kt` | read the warning |
| `ktlint-rules/` (17) | deprecated `isWhiteSpace()`, `isWhiteSpaceWithNewline()`, `format(code, callback)` |
| `core/.../LiteModuleRoots.kt`, `LiteLibraryRoots.kt`, `kotlin/.../GradleProjects.kt`, `qml/.../QmlHandlerSearcher.kt`, `formats/.../CsvPreview.kt` | read the warning |

**Change.** Get the current list: `mise exec -- ./gradlew compileKotlin compileTestKotlin --rerun-tasks --console=plain 2>&1 | grep '^w: '`.
Fix each warning with the replacement that its message gives. Do not add `@Suppress`. If the replacement API
is not in the platform of `platformVersion`, leave the warning and list it for the user. Ignore
`RustParserUtil.kt` and `src/upstream/`.

**Verify.** The same command prints only the warnings that you listed for the user. The tests of each touched
module pass.

**Commit.** One per module: `refactor(<module>): no compiler warnings`

## Task 5 — ktlint rule: fold the lambda of the root of a chain


**Done** in `0ee4a29`.
**Problem.** `lite:chain-wrapping` folds the one-statement lambda of a link, not the lambda of the root. Result
in `rust/.../resolve/NameResolver.kt` (`member`, branch `T.TYPE_ALIAS`):

```kotlin
guarded {
    RsTypes.typeTargets(target.child(RS_TYPES)).flatMap { member(it, name, ns) }
}
    .ifEmpty { associated(target, name) }
```

Expected (the root fits on its line when folded):

```kotlin
guarded { RsTypes.typeTargets(target.child(RS_TYPES)).flatMap { member(it, name, ns) } }
    .ifEmpty { associated(target, name) }
```

**Change.** In `ktlint-rules/src/main/kotlin/me/kevinlot/lite/ktlint/ChainWrappingRule.kt`: when the root is a
call that ends with a lambda of one one-line statement, without comment, and the folded root fits in the line
length, fold it (reuse `fold`), then compute `rootLines` again. Update the KDoc of the class.

**Tests.** `ChainWrappingRuleTest`: the case above (lint message + formatted text), a root lambda that does
not fit (kept), a root lambda with two statements (kept). `LiteRuleSetProviderTest`: the same code through all
the rules; `format` already checks that a second run changes nothing.

**Verify.** `mise exec -- ./gradlew --quiet :ktlint-rules:test`. Then lint the formatted modules (`core`,
`kotlin`, `markdown`, `python`, `rust`): format the files that the new rule reports, and run their tests.

**Commit.** `feat(ktlint-rules): fold the lambda of the root of a chain`

## Task 6 — Format the modules that are not formatted


**Done**: one `style(<module>)` commit per module, and `b3407e9` for the build scripts. Found on the way:
- `2063439`: `lite:expression-body` turned a test's block of one call into `= call`. When the call returns a value,
  JUnit 3 skips the test without a message: 4 tests of groovy (`3534e3e`) and 5 of scala stopped running. A test
  keeps its block now. To check that each declared test runs, compare the `fun `test …`` of each class with the
  `<testcase>` of its report.
- `formats`: `<Name>Format.kt` is the project's rule (`CLAUDE.md`); `.editorconfig` turns off `standard:filename`
  for these files.
**Measure** (ktlint violations, 2026-12-03): terminal 98, shell 320, protobuf 467, groovy 696, lua 732,
typescript 827, qml 888, scala 2205, dart 2550, formats 7693. Done: core, kotlin, markdown, python, rust.

**Change.** One module at a time, in this order: groovy, lua, protobuf, qml, shell, terminal, typescript,
dart, scala, formats. For each module:

1. List the files: `find <module>/src -name '*.kt' -not -path '*/upstream/*' -not -path '*/testData/*'`.
   Check `grep --recursive --files-with-matches 'Do not edit' <module>/src`: a generated file outside
   `src/upstream` goes into the `[{…}]` section of `.editorconfig` that disables ktlint, and is not formatted.
2. Run `ktlint --format` on the list two times, then lint.
3. If ktlint prints "in 3 consecutive runs of format": it is a bug of a rule in `ktlint-rules/`. Find the
   smallest code that shows it, fix the rule with a test, in a commit of its own
   (`fix(ktlint-rules): …`), before the module. Three such bugs were found this way.
4. Fix by hand what is left:
   - "Expression body does not fit": declare the return type, then format again (the rule makes the block);
     for a `Unit` function, write the block by hand.
   - Wildcard import: use an alias as the module `rust` does (`import …RsElementTypes as T`), and do not
     prefix the declarations of the file that have the same name.
   - A line longer than 140 columns in a test string: cut the string with `+`, do not change its content.
   - File name: rename the file after its only class (`git mv`), and update the mentions.
5. `mise exec -- ./gradlew --quiet :<module>:test`, then `buildPlugin`.

**Commit.** `style(<module>): format the module with ktlint and the project's rules`

## Task 7 — A time limit that fails when the machine is busy


**Done** in `63472cc`.
**Problem.** `RsHighlightingTest` (`test highlighting and resolve on upstream fixtures`) fails when one file
takes more than `MAX_MS = 10_000`. It took 16 269 ms one time, during a full run of the module with the
standard library. Alone it takes 13.9 s for all the files.

**Change.** Measure the CPU time of the thread, not the wall time:
`ManagementFactory.getThreadMXBean().currentThreadCpuTime`. Keep `MAX_MS`. Update the KDoc.

**Verify.** Run the full module three times with `RUST_SRC_LIBRARY` set (command of task 2): no failure.

**Commit.** `test(rust): the time limit of the fixtures counts CPU time`

## Task 8 — Sizes in the docs


**Done** in `4f82882`.
**Problem.** Three different sizes for the same download: `README.md:910` "~1.5 GB", `CLAUDE.md:48` and
`ci.yml` "~4 GB". Measured: `.intellijPlatform/` is 7.9 GB, the CI cache of the Gradle home is 3.7 GB.

**Change.** Measure again (`du --summarize --human-readable .intellijPlatform`, and the "Cache Size" line of a
CI log), then write the measured sizes in the three files.

**Commit.** `docs: the measured sizes of the IDE download`

## For the user to decide (no task)

- **Two CI runs for one release.** A push of `main` and of a tag on the same commit runs the full build two
  times. Possible change: the tag run does `buildPlugin pluginRepository` only, and the `main` run does the
  tests. Then a tag on a commit whose tests failed still makes a release.
- **CI cache.** See the limit of task 1.

## Looked at, no change needed

- Scala wildcard imports (`ScalaResolve.imported`): an import sees only the imports written before it, so the
  depth is at most the number of imports of the file. Python star imports use an index and a `visiting` set.
- Kotlin star imports and TypeScript `export *` resolve by package or by file, not by a lexical lookup.

# Development

How to build, test and release Lite.

## Commands

```
./gradlew test                       # core and every language, one test JVM at a time
./gradlew buildPlugin                # build/distributions/lite-<version>.zip
./gradlew runIde                     # sandbox IDE
mise run local:check                 # the tests and the build: the same as the CI
mise run local:package               # dist/: the files of the release
mise run generated:hardening:audit   # known vulnerabilities of the locked dependencies
```

## Tools and IDE

- **Java 25** runs Gradle and is the toolchain. [`mise.toml`](../mise.toml) pins it, and [`mise.lock`](../mise.lock) has
  its checksum. Run `mise install` one time. After a change of `mise.toml`, run `mise lock --platform linux-x64`.
- **Gradle**: with mise active in the shell, `./gradlew …` works. Else run `mise exec -- ./gradlew …`. Without mise, set
  `JAVA_HOME` to a JDK 25.
- **IntelliJ IDEA**: the plugin compiles and is tested against `platformVersion` (`gradle.properties`). Gradle downloads
  it on the first build (1.6 GB, then 4.6 GB on the disk), and keeps it in `~/.gradle/caches`.

## CI and release

The CI ([`ci.yml`](../.github/workflows/ci.yml)) runs `local:check`, `local:package` and `generated:hardening:audit` on
each pull request. The coding rules are not in the CI: Hardening checks them later, with its own tools.

Each commit of `main` is a release ([`release.yml`](../.github/workflows/release.yml)). Nobody pushes a tag. The
Conventional Commits since the last tag give the version: `feat` a minor version, `!` or `BREAKING CHANGE` a major one,
the others a patch. The title of the squash commit counts, and the commits that its body lists too.

The CI gives this version to Gradle in `RELEASE_VERSION` (`build.gradle.kts`). In a pull request or on a computer, the
version is `0.0.0`. No file holds it, and no task looks for a git tag: two searches could give two versions.

## Dependencies

Each Gradle project pins its dependencies, the transitive ones too, in its `gradle.lockfile`. After a change of a
version (a dependency, a Gradle plugin, `platformVersion`), run `./gradlew lockDependencies --write-locks`.

A `constraints` block in the build files gives the first fixed version of a dependency that a plugin or a test framework asks for:
remove a line when they ask for a later version. [`osv-scanner.toml`](../osv-scanner.toml) lists the vulnerabilities with no fixed
version, each with its reason and its end date.

## Offline

When the Gradle cache does not have all that the build asks for, set these variables before `./gradlew --offline …`. The
locks are then checked only loosely.

- `ORG_GRADLE_PROJECT_testFrameworkVersion=<cached version>` pins the test framework of the platform.
- `ORG_GRADLE_PROJECT_instrumentCode=false` turns off the bytecode instrumentation (the not-null checks of Java code).

## Corpus runs

Optional real-world inputs (read-only; run `./gradlew --no-configuration-cache :<module>:test --rerun`: `--rerun` is an
option of the test task and comes after it). Each run prints the files without errors, the names resolved and the most
missed names (`CorpusReport`). `LITE_SHOW=1` also lists a sample of the errors and of the misses, and `LITE_SHOW=all`
lists all of them.

Every `LITE_<X>_CORPUS` test, except the ones of Angular and of `formats`, also takes `LITE_<X>_TARGETS=<file>`: every
reference of the corpus written there with its targets, to `diff` the resolution of two versions. `LITE_JFR=<file.jfr>`
profiles the JVM of the tests with Java Flight Recorder.

| Variable | Module | Measures |
|---|---|---|
| `RUST_SRC_LIBRARY=<sysroot>/lib/rustlib/src/rust/library`, `LITE_RUST_TARGETS=<file>` | rust | std resolution and parsing; share of the references of `alloc` resolved (their targets: `LITE_RUST_TARGETS`) |
| `LITE_REAL_MAIN=<crate>/src/main.rs` with `LITE_REAL_METADATA=<cargo metadata json>`, `LITE_RUST_DUMP=<file.rs>` | rust | the targets of a real crate's imports; the tree of a file, written to `<file.rs>.psi` |
| `LITE_KOTLIN_CORPUS=<dir:dir>`, `LITE_KOTLIN_PROJECT=<dir>` | kotlin | parse + highlight every `.kt`; resolution rate with the Gradle-cache jars (the project run takes `LITE_KOTLIN_TARGETS` too) |
| `LITE_PYTHON_CORPUS`, `LITE_PYTHON_PROJECT`, `LITE_PYTHON_STDLIB` | python | parsing; resolution rate |
| `LITE_TS_CORPUS=<dir:dir>`, `LITE_TS_PROJECT=<dir>`, `LITE_TS_LIB=<typescript/lib>` | typescript | parse every `.ts`/`.js`; resolution rate |
| `LITE_NG_CORPUS=<dir:dir>` | typescript | expressions of every `*.component.html` and inline template without syntax error; resolution rate |
| `LITE_QML_CORPUS=<dir:dir>`, `LITE_QML_PROJECT=<dir>` | qml | parsing; resolution rate |
| `LITE_SCALA_CORPUS=<dir:dir>` | scala | lexing and parsing (≤ 2% of files with errors, per directory); share of names resolved; the most missed names |
| `LITE_DART_CORPUS=<dir:dir>`, `LITE_DART_SDK=<flutter root>` | dart | parsing (≤ 2% of files with errors), share of names resolved; names of a Flutter widget through the real SDK |
| `LITE_GROOVY_CORPUS=<dir:dir>` | groovy | lexing and parsing (≤ 2% of files with errors); share of references resolved |
| `LITE_LUA_CORPUS=<dir:dir>` | lua | parsing; names and fields resolved |
| `LITE_SH_CORPUS=<dir:dir>` | shell | parsing (≤ 2% of files with errors); references resolved |
| `LITE_MD_CORPUS=<dir:dir>` | markdown | links resolved; every ` ```mermaid ` block drawn into `markdown/build/mermaid/` |
| `LITE_PROTO_CORPUS=<dir:dir>` | protobuf | parsing; names resolved |
| `LITE_FMT_CORPUS=<dir:dir>` | formats | lexing; links resolved (YAML `$ref` included); cron expressions, scripts and Serverless references found |
| `LITE_FMT_PERF=<file:file>` | formats | per file, the time to highlight it and to resolve its references, with the share of the lexer, the linker and the injections |

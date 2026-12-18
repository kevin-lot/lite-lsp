# Development

How to build, test and release Lite.

## Commands

```
./gradlew test                       # core and every language
./gradlew buildPlugin                # build/distributions/lite-<version>.zip
./gradlew runIde                     # sandbox IDE
mise run local:check                 # every check, the tests and the build: the same as the CI
mise run local:package               # dist/: the files of the release
mise run generated:hardening:audit   # known vulnerabilities of the locked dependencies
```

## Tools and IDE

Gradle runs on Java 25, which is also the toolchain: the committed [`mise.toml`](../mise.toml) pins it (a full
Temurin 25 version; `mise install` once), and [`mise.lock`](../mise.lock) holds the checksum of each tool. After a change
of `mise.toml`: `mise lock --platform linux-x64`. With mise active in the shell, `./gradlew …` works as is; otherwise run
`mise exec -- ./gradlew …`. Without mise: `JAVA_HOME` = any JDK 25.

The plugin compiles and is tested against IntelliJ IDEA `platformVersion` (`gradle.properties`): Gradle downloads it on
the first build (a 1.6 GB archive, 4.6 GB once extracted) and caches it in `~/.gradle/caches`: nothing depends on the
machine, and CI runs the same build.

## Version

Only `generated:hardening:create-tag` chooses the version of a release. `release.yml` gives it to `ci.yml` (the input
`version`), and the job `package` gives it to Gradle in `RELEASE_VERSION` (`build.gradle.kts`). In a pull request or on a
computer, the version is `0.0.0`. No file holds it, and no task looks for a git tag: two searches could give two
versions. `mise run local:test-version` tests it, in `local:check`.

## CI

The CI ([`.github/workflows/ci.yml`](../.github/workflows/ci.yml)): each pull request, and each
commit of `main` through the release workflow, runs these jobs:

- `audit`: `mise run generated:hardening:audit`.
- `check`: `mise run local:check`, that is the tests and the build of the plugin. The CI runs only them. The control
  tower of Hardening checks the coding rules and the workflows later, with its own tools: for example
  [zizmor](https://docs.zizmor.sh), with the exceptions and their reason in [`.github/zizmor.yml`](../.github/zizmor.yml).
- `package`: `mise run local:package`, the files of the release. It uses no cache: these files come only from the
  commit.
- `check-all-jobs` passes only when every job passed: the ruleset of `main` asks only for it.

## Release

Release ([`.github/workflows/release.yml`](../.github/workflows/release.yml)): each commit of `main` is a
release. Nobody pushes a tag by hand. The workflow:

1. creates the tag `v<version>` (`generated:hardening:create-tag`). The version comes from the Conventional Commits since
   the last tag: `feat` gives a minor version, `!` or `BREAKING CHANGE` a major one, the rest a patch. It reads the
   title of the squash commit and the commits that its body lists;
2. runs the full CI on this commit, with the version of this tag;
3. creates the GitHub release of this tag (`generated:hardening:create-release`) with the plugin zip and the
   `updatePlugins.xml` that IDEs read to update it (the `pluginRepository` task of `build.gradle.kts`).

Two close merges give two releases, in their order. When a release fails, run its failed jobs again: the tag stays the
same.

## Dependencies

Each Gradle project pins its resolved dependencies, the transitive ones too, in its `gradle.lockfile`. After a change of
a version (a dependency, a Gradle plugin, `platformVersion`), `./gradlew lockDependencies --write-locks` writes them
again. The CI scans them for known vulnerabilities ([osv-scanner](https://google.github.io/osv-scanner/)):
[`osv-scanner.toml`](../osv-scanner.toml) lists the accepted ones, each with its reason and the date it comes back. With
the [offline pins](#offline), the locks are only checked loosely.

Dependency agent
([`.github/workflows/dependencies-github-agentic-workflow.md`](../.github/workflows/dependencies-github-agentic-workflow.md)):
each Monday, a GitHub Agentic Workflow asks Claude to update the tools of `mise.toml`, Gradle, the Gradle plugins and
libraries, and `platformVersion`, one at a time, then to fix the known vulnerabilities. It opens or updates one pull
request (branch `deps/github-agentic-workflow`). The agent can only read: a separate job writes the pull request, after
a check for threats. To change the agent, change the `.md` file, compile it, and commit the `.md` file and the
`.lock.yml` file (never edit the `.lock.yml` file):

```bash
gh extension install github/gh-aw
```

```bash
gh aw compile dependencies-github-agentic-workflow
```

## Offline

Offline (`--offline`), when the Gradle cache lacks what the IDE build asks for:
`ORG_GRADLE_PROJECT_testFrameworkVersion = "<cached version>"` pins the platform test framework, and
`ORG_GRADLE_PROJECT_instrumentCode = "false"` skips the bytecode instrumentation (not-null assertions of the imported
Java code).

## Corpus runs

Optional real-world inputs (read-only; run `./gradlew --no-configuration-cache :<module>:test --rerun`: `--rerun` is an
option of the test task and comes after it; `LITE_SHOW=1` lists the misses. Two tests read other values: `LITE_SHOW=all`
lists more than 40 misses in `formats`, and `LITE_SHOW=<name,name>` is a list of names in `LITE_KOTLIN_PROJECT`). Every
`LITE_<X>_CORPUS` test, except the ones of Angular and of `formats`, also takes `LITE_<X>_TARGETS=<file>`: every
reference of the corpus written there with its targets, to `diff` the resolution of two versions. `LITE_JFR=<file.jfr>`
profiles the JVM of the tests with Java Flight Recorder.

| Variable | Module | Measures |
|---|---|---|
| `RUST_SRC_LIBRARY=<sysroot>/lib/rustlib/src/rust/library`, `LITE_RUST_TARGETS=<file>` | rust | std resolution and parsing; share of the references of `alloc` resolved (their targets: `LITE_RUST_TARGETS`) |
| `LITE_REAL_MAIN=<crate>/src/main.rs` with `LITE_REAL_METADATA=<cargo metadata json>`, `LITE_RUST_DUMP=<file.rs>` | rust | the targets of a real crate's imports; the tree of a file, written to `<file.rs>.psi` |
| `LITE_KOTLIN_CORPUS=<dir:dir>`, `LITE_KOTLIN_PROJECT=<dir>` | kotlin | parse + highlight every `.kt`; resolution rate with the Gradle-cache jars |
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

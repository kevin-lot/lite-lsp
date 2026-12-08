<!-- >>> hardening -->
Load the skill `/hardening` before you change code, and follow its last step when the change is done.
<!-- <<< hardening -->

# CLAUDE.md

Lite: a minimal IntelliJ plugin (Kotlin, IntelliJ Platform Gradle plugin, one Gradle module per language). The user
no longer writes code: agents do, and the IDE is only for **reading** it. The goal is to disable as many bundled
IntelliJ plugins as possible and replace them with this one light plugin.

The docs are the reference. `doc/DOC.md` lists the docs for the users: `languages.md` (features and limits of each
language), `features.md` and `development.md`. `design/DESIGN.md` lists the design docs: `architecture.md` (code layout,
upstream credits) and `plan.md`. Read them before changing a module.

## Scope (decided, do not reopen)

- Per language: highlighting (with rainbow brackets, from `core`), Ctrl/Cmd+Click (go to definition, with the type inference needed to follow `a.b().c`),
  rename, Find Usages (honouring the dialog's scope); Go to Implementation where the language has inheritance (a
  `LiteHierarchy` of `core`). Nothing else: no completion, import management, inspections,
  formatting, run/debug or tool windows.
- Ctrl/Cmd+Click only where names actually point to each other. Many formats get highlighting alone.
- Two non-language exceptions, asked by the user: `terminal/` gives back the keys the IDE's terminal keeps from its program (Cmd+arrows, Ctrl+A/B/R/W) (optional, needs the
  Terminal plugin); the module roots (sources, tests, excluded outputs) that build imports would give, marked from the
  manifests (`LiteModuleRoots` in `core`, a `<Tool>Manifests` rule per language module), only added, never removed.
- Each language module depends on `core` only. `typescript` also holds the Angular templates (`angular/TsAngular*.kt`, loaded
  with the XML plugin). QML also depends on `typescript`, for its embedded JavaScript; the
  tests of `formats` load `shell`, for the scripts other formats hold (YAML `run:`, Dockerfile, Makefile, justfile).
- When an official plugin is enabled alongside, Lite has won the file-type conflicts in tests, except for the name
  `Dockerfile`, which the bundled Docker plugin takes there: test our Dockerfile format through `Containerfile`. The
  intended setup still disables the official plugins. The bundled JavaScript plugin also links
  the scripts of a `package.json` there: test our references by class (`PackageScriptReference`) or by range.

## Commands

```
./gradlew --quiet test                               # every module
./gradlew --quiet :<module>:test --tests '*Name*'    # one module / test
./gradlew --quiet buildPlugin                        # build/distributions/lite-<version>.zip
./gradlew --quiet lockDependencies --write-locks     # the gradle.lockfile of each project, after a version change
LITE_X_CORPUS=<dir> ./gradlew --no-configuration-cache --quiet :<module>:test --rerun   # real-world corpus run
```

The corpus variables are listed in `doc/development.md`, and `LITE_SHOW=1` prints the misses. Pass `--rerun`, because
environment variables are not task inputs and the run would otherwise be up to date. Reports are in
`<module>/build/test-results/test/*.xml`.

## New machine

No machine path is committed. The committed `mise.toml` pins Java 25 (Temurin; it runs Gradle and is the
toolchain), with checksums in `mise.lock` (`mise lock --platform linux-x64` after a change): `mise install` once. The IntelliJ IDEA the plugin compiles and is tested against is `platformVersion` in
`gradle.properties`, downloaded by Gradle on the first build and cached (`~/.gradle/caches`); CI
(`.github/workflows/ci.yml`) runs the same build (`mise run check`), and `.github/workflows/release.yml` releases each pushed tag `v<version>` (see `doc/development.md`).
Run Gradle as `mise exec -- ./gradlew …` (or plain `./gradlew` when mise is active in the shell). Offline pins (`testFrameworkVersion`, `instrumentCode`) are in `doc/development.md`.

The tests create `.intellijPlatform/`: one sandbox IDE per module, 8 GB in all (gitignored).

## Memory

The memory of this project is in `.memory/`, at the root of the main checkout. Git ignores it.

@.memory/MEMORY.md

- Write each memory about this project in `.memory/`, not in the memory of the session.
- In a worktree, use the `.memory/` of the main checkout: `$(git rev-parse --git-common-dir)/..`.
- Do not write a memory about this project in the memory of another project.

## Conventions

- Every change comes with tests (`<module>/src/test/kotlin`, `BasePlatformTestCase`; `<ref>`/`<def>` markers in
  resolve tests, checked by `MarkedResolve`: `check`, `none`, `toFile`). What the tests of several modules share goes in
  `core/src/testFixtures` (`MarkedResolve`, `LiteTesting`, `LiteCorpus`), not in a copy per module.
- Tests, one class per feature, named after the module's prefix: `<P>LexerTest`, `<P>ParserTest`, `<P>ResolveTest`,
  `<P>HighlightingTest`, `<P>RenameTest`, `<P>FindUsagesTest`, `<P>CorpusTest` (the optional `LITE_*` runs), and
  `<Tool>ManifestsTest`; what they share in an abstract `<P>TestCase`. A topic of its own keeps its class
  (`RsCargoTest`, `KtCatalogTest`, `TsAngularTest`, `MdMermaidTest`). `formats`: one class per format.
- Kotlin style: ktlint's (`ktlint_official`, experimental rules included, 140 columns: `.editorconfig`) and the rule
  set of Hardening (the submodule `tools/hardening`, each rule described in its class; `hardening:standard-*` are
  ktlint's indent and operator rules, but for an elvis over several lines). Hardening pins ktlint, not `mise.toml`.
  Applied file by file, never to the whole tree at once: a change that touches a `.kt` / `.kts` file runs
  `mise run hardening:fix -- <file>` on it (paths from the root), and fixes by hand what ktlint then reports.
  `src/upstream/` is left out; tests keep their backtick names. A layout rule is a rule in Hardening, with its tests,
  not a line here.
- The skill `/hardening` is a copy of the submodule, made by `mise run hardening:update` (git ignores it). Without
  `git submodule update --init` and this task, the skill is missing. Run them before a change.
- Kotlin writing, which no rule checks: a block holds statements of its own:
  - an early return (`if (inline != null) return inline`), never a variable that computes ahead what the expression
    only computed when needed (the right of `?:`, `&&`, `||`);
  - a named temporary variable for a call passed as an argument to another call (`val file = myFixture.configureByText(…)`
    then `return PsiTreeUtil.findChildrenOfType(file, …)`), or for a value used several times (`val n = unescape(name)`);
    a chain is not cut into variables.
  Only in the files a change touches.
- A feature or language change updates, in the same change:
  - `doc/` and `design/` (feature tables, limits, layout), and their lists `doc/DOC.md` and `design/DESIGN.md`;
  - the HTML description in `src/main/resources/META-INF/plugin.xml`, grouped by feature, with the official plugin
    each row replaces.
- A new module needs `settings.gradle.kts`, a `pluginComposedModule` in the root `build.gradle.kts`, an `xi:include`
  of `META-INF/lite-<module>.xml` in `plugin.xml`, and a test descriptor in `src/test/resources/META-INF/plugin.xml`.
- Naming: follow Google's style guides for each language: [Java](https://google.github.io/styleguide/javaguide.html),
  [Python](https://google.github.io/styleguide/pyguide.html), [Shell](https://google.github.io/styleguide/shellguide.html),
  [TypeScript](https://google.github.io/styleguide/tsguide.html), and for Kotlin the
  [Android Kotlin style guide](https://developer.android.com/kotlin/style-guide), which is Google's. On top of them:
  - one thing, one name: what belongs to a module is named after the module (`tools/import_<module>.py`, its
    `SOURCES` key, `lite-<module>.xml`), and the name stays the same everywhere, same order and same words;
  - a family of names has one pattern; when one member breaks it, rename the whole family together, not just the new one;
  - the words keep one meaning: *lexer* (tokens), *grammar* (a Grammar-Kit `.bnf` the parser is generated from),
    *parser* (hand-written parsing code), *PSI* (the classes of the tree's nodes), *upstream* (the project code is
    imported from).
- Parsers, for every language (the formats are outside these rules: regex rules, no parser):
  - Where the tree comes from, in order of preference: (1) an imported Grammar-Kit grammar, the parser generated from
    it (Rust, Dart, Protobuf, Shell, Groovy); (2) an imported hand-written parser (Kotlin, Python, Lua); (3) only when
    neither is possible, a partial parser written for Lite (TypeScript/JavaScript, QML, Scala, Markdown).
  - Import as soon as possible, that is when: the upstream is safe (official: the language's authors or JetBrains;
    any other source is an exception the user approves, listed here: EmmyLua for Lua, JetBrains' plugin being closed
    source); its license is compatible (Apache 2.0, MIT, BSD); the lexer and grammar or parser come without the
    upstream's PSI, stubs or services; and it is Java, Kotlin or a `.bnf`. The import is pinned to a commit in
    `tools/upstream.py`.
  - PSI: no generated or imported PSI classes. The tree's nodes are generic; only declarations (named elements, for
    rename and Find Usages) and references (for Ctrl/Cmd+Click) get a hand-written class, chosen from the node's type.
    For a Grammar-Kit grammar, this is `generate=[psi="no"]`.
- `*/src/upstream/` and the imported `.bnf`/`.flex` files are generated by `tools/import_<module>.py`. Never edit them
  by hand: change the script and re-run it. Each import fetches the upstream commit pinned in `tools/upstream.py`
  (`SOURCES`, cached in `~/.cache/lite-upstream`) and writes it in the headers; to update one, change its commit there.
- `kotlin`, `protobuf`, `python`, `qml`, `rust` and `typescript` keep one sub-package per role (`ide`, `lexer`, `parser`,
  `psi`, `resolve`, `types`…) or feature (`typescript/angular`); the other modules are one flat package.
- `formats`: the engine at the root of the package (`Fmt.kt` the model, `FmtLanguage.kt`, `FmtPsi.kt`, `FmtIde.kt`,
  `Registrations.kt`, `Scripts.kt`, `Pointers.kt`), one file per format (`<Name>Format.kt`) in the sub-package of its
  family: `config` (TOML, YAML, INI, HOCON…), `infra` (HCL, Dockerfile, GitHub Actions, Serverless, cron), `build`
  (Makefile, just, fish), `template` (Jinja, Handlebars, CSS, HTML injection), `diagram`, `spec` (Gherkin, JFlex, Grammar-Kit BNF,
  Rego, Bruno), `data` (CSV, SQL). What a format carries beyond its rules sits beside it (`TomlLinks.kt`, `Pubspec.kt`).
  Tests stay in the root package.
- After a change to the plugin, run `buildPlugin` with the tests, and say that the zip is up to date. The user also
  installs the local zip, not only the CI release.
- Commits: English, Conventional Commits, only when the user asks.
- Releases: a tag `v<version>` on `main` (minor for a new language or format, patch for fixes), pushed only when the
  user asks. The version is described from it (`git describe`, `build.gradle.kts`), written in no file.
- Read-only outside this repo: the user's IDE config, plugins and other projects are inspected, never changed, unless
  the user asks.

## Manual test project

`playground/` holds one small project per language and format: rust, kotlin, python, web (TS/JS),
qml, pipeline (groovy), loadtest (scala), mobile (dart), .github (workflows), service (serverless), scripts (shell), docs (markdown), proto, infra (terraform/terragrunt), config, docker, logs, styles, Makefile, ignore
files. Open `playground/` itself as the project (each part has its own manifest, and Lite keeps lookups inside it)
in the sandbox IDE (`./gradlew runIde`) or the real one, to check highlighting and navigation by hand. After a clone:
`npm install` in `playground/web` (TypeScript lib, `@types/node`). `playground/.env` is a committed fixture, not a
secret. Keep `make check` (bash -o noexec, tsc, cargo check) passing when editing it.

## IntelliJ Platform gotchas met here

- One `Language` instance per class: give each format its own `Language` subclass. Keep registries such as
  `FMT_LANGUAGES` lazy to avoid null fields during class init.
- A secondary `LanguageFileType` has no `language` attribute in XML, and file types need distinct display names.
- `TargetElementUtil` needs a named element's `getTextOffset()` to equal its name leaf's start. Do not override it
  elsewhere, or rename fails with "element not found".
- `PsiPolyVariantReferenceBase.resolve()` returns null when there are several results, so deduplicate targets.
- `LeafElement.replaceWithText` is the simplest way to rename a token.
- `invokeLater(action, expired)` without a modality means `ModalityState.any()`, where a write action logs
  "Write-unsafe context". Publish library roots through `LiteLibraryRoots.changed` (core). Tests do not reproduce it.
- In tests, the bundled CSS/JS plugins still parse HTML `<style>`/`<script>`. Test the injector's language choice
  directly.
- Kotlin: `/*` inside KDoc opens a nested comment. Escape `$` in test strings that contain templates.

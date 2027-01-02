# CLAUDE.md

Lite: a minimal IntelliJ plugin (Kotlin, one Gradle module per language). Agents write the code, and the IDE is only for
**reading** it. The goal is to replace as many bundled IntelliJ plugins as possible with this one light plugin.

The docs are the reference: read [design/INDEX.md](design/INDEX.md), and `doc/DOC.md`, before changing a module.

## Scope (decided, do not reopen)

- Ctrl/Cmd+Click only where names actually point to each other. Many formats get highlighting alone.
- Each language module depends on `core` only. The exceptions are in `design/architecture.md`.
- Per language: highlighting (with rainbow brackets), Ctrl/Cmd+Click (with the type inference needed to follow
  `a.b().c`), rename, Find Usages (honouring the dialog's scope), and Go to Implementation where the language has
  inheritance. Nothing else: no completion, import management, inspections, formatting, run/debug or tool windows.
- Two exceptions that are not a language, asked by the user: the terminal keys (`terminal/`), and the module roots
  marked from the build manifests (`LiteModuleRoots`), only added, never removed.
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

The corpus variables are listed in `design/development.md`, and `LITE_SHOW=1` prints a sample of the misses
(`all`: all of them). Pass `--rerun`, because environment variables are not task inputs and the run would otherwise be
up to date. Reports are in `<module>/build/test-results/test/*.xml`.

Without mise active in the shell, run `mise exec -- ./gradlew …`. The tools, the CI, the release and the offline pins
are in `design/development.md`. No machine path is committed.

The tests create `.intellijPlatform/`: one sandbox IDE per module, 8 GB in all (gitignored).

## Memory

@.memory/MEMORY.md

## Conventions

- After a change, run `mise run local:check`.
- A feature or language change updates, in the same change:
  - `doc/` and `design/` (feature tables, limits, layout), and their lists `doc/DOC.md` and `design/INDEX.md`;
  - the HTML description in `src/main/resources/META-INF/plugin.xml`, grouped by feature, with the official plugin
    each row replaces.
- A new module needs `settings.gradle.kts`, a `pluginComposedModule` in the root `build.gradle.kts`, an `xi:include`
  of `META-INF/lite-<module>.xml` in `plugin.xml`, and a test descriptor in `src/test/resources/META-INF/plugin.xml`.
- Every change comes with tests (`<module>/src/test/kotlin`, `BasePlatformTestCase`; `<ref>`/`<def>` markers in
  resolve tests, checked by `MarkedResolve`: `check`, `none`, `toFile`, `toFolder`; `<caret>`/`<ref>` markers in rename
  tests, checked by `checkRename`). What the tests of several modules share goes in `core/src/testFixtures`
  (`MarkedResolve`, `LiteTesting`, `LinearTime`, `LiteCorpus`, `CorpusReport`), not in a copy per module.
- `formats`: the engine is at the root of the package, and each format is one file (`<Name>Format.kt`) in the
  sub-package of its family. What a format has beyond its rules sits beside it (`TomlLinks.kt`, `Pubspec.kt`). Tests
  stay in the root package.
- Naming: what belongs to a module is named after the module (`lite-<module>.xml`). The words keep one meaning: *lexer*
  (tokens), *parser* (the code that builds the tree), *PSI* (the classes of the tree's nodes).
- Parsers, for every language (the formats are outside these rules: regex rules, no parser):
  - Each language has a lexer and a partial parser written for Lite, on `LiteLexer` and `LiteParser` of `core`. Import
    no grammar and no parser (`design/decision/0005-parsers-written-for-lite.md`).
  - Before the change of a parser, record what the old one gives on real files (`LITE_<X>_CORPUS`, `LITE_<X>_TARGETS`),
    then compare.
  - PSI: the tree's nodes are generic; only declarations (named elements, for
    rename and Find Usages) and references (for Ctrl/Cmd+Click) get a hand-written class, chosen from the node's type.
- Read-only outside this repo: the user's IDE config, plugins and other projects are inspected, never changed, unless
  the user asks.
- Releases: each merge to `main` publishes one, and the CI creates its tag. Never push a tag. The type of the commits
  gives the version: `feat` for a new language, format or feature, `fix` and the others for a patch.
- Tests, one class per feature, named after the module's prefix: `<P>LexerTest`, `<P>ParserTest`, `<P>ResolveTest`,
  `<P>HighlightingTest`, `<P>RenameTest`, `<P>FindUsagesTest`, `<P>CorpusTest` (the optional `LITE_*` runs), and
  `<Tool>ManifestsTest`; what they share in an abstract `<P>TestCase`. A topic of its own keeps its class
  (`RsCargoTest`, `KtCatalogTest`, `TsAngularTest`, `MdMermaidTest`). `formats`: one class per format.

## Manual test project

`playground/` holds one small project per language and format (`playground/README.md` lists them). Open `playground/`
itself as the project (each part has its own manifest, and Lite keeps lookups inside it) in the sandbox IDE
(`./gradlew runIde`) or the real one, to check highlighting and navigation by hand. After a clone:
`npm install` in `playground/web` (TypeScript lib, `@types/node`). `playground/.env` is a committed fixture, not a
secret. Keep `make check` (bash -o noexec, tsc, cargo check) passing when editing it.

## IntelliJ Platform gotchas met here

- A secondary `LanguageFileType` has no `language` attribute in XML, and file types need distinct display names.
- In tests, the bundled CSS/JS plugins still parse HTML `<style>`/`<script>`. Test the injector's language choice
  directly.
- `invokeLater(action, expired)` without a modality means `ModalityState.any()`, where a write action logs
  "Write-unsafe context". Publish library roots through `LiteLibraryRoots.changed` (core). Tests do not reproduce it.
- Kotlin: `/*` inside KDoc opens a nested comment. Escape `$` in test strings that contain templates.
- `LeafElement.replaceWithText` is the simplest way to rename a token.
- One `Language` instance per class: give each format its own `Language` subclass. Keep registries such as
  `FMT_FILE_TYPES` lazy to avoid null fields during class init.
- `PsiPolyVariantReferenceBase.resolve()` returns null when there are several results, so deduplicate targets.
- Run an external tool with `runTool` (core), never with `ExecUtil`: since 2026.3, `ExecUtil` fails when the bundled PTY
  plugin (`com.intellij.modules.pty4j`) is disabled.
- `TargetElementUtil` needs a named element's `getTextOffset()` to equal its name leaf's start. Do not override it
  elsewhere, or rename fails with "element not found".

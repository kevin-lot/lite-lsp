# Architecture

Lite is one IntelliJ plugin, built from one Gradle module for each language, and the module `core` that they share.
Everything runs inside the IDE: there is no language server.

## Rules between the modules

- Each language module depends on `core` only. `qml` also depends on `typescript`, for the JavaScript that it embeds.
- A module finds the language of another module by its language id or its file type, at run time. Only its tests depend
  on that module: `formats` on `shell`, for the scripts that the other formats hold, and `dart` on `formats`, for the
  `.arb` files.
- A new language is a new module and one `xi:include` line in the descriptor of `src/`.
- What needs an optional plugin of the IDE (XML/HTML, JSON, Terminal) has its own descriptor, loaded with that plugin:
  `lite-angular.xml`, `lite-html.xml`, `lite-xml.xml`, `lite-json.xml`, `lite-terminal.xml`.

## Project boundaries

In Groovy, Kotlin, Python, Rust, Scala and TypeScript, a name lookup never leaves the project of its file. The libraries
are always visible. `core` has the rule (`ProjectLayout`, `LiteProjectScope`), and each language declares only its
manifests and its output folders.

The root of the project is the first of these that exists, and never a folder above the content root of the IDE:

1. the nearest folder with a root manifest;
2. the nearest folder with a module manifest;
3. the highest folder, below the content root, with `src/` or `.git` (a folder, or the file of a worktree or of a
   submodule);
4. the content root.

| Language | Root manifests | Module manifests | Output folders, ignored |
|---|---|---|---|
| Groovy | `settings.gradle` | `build.gradle`, `Jenkinsfile` | `.gradle/`, `build/`, `out/` |
| Kotlin | `settings.gradle(.kts)` | `build.gradle(.kts)` | `bin/`, `build/`, `out/`, `.gradle/`, `node_modules/` |
| Python | `pyproject.toml`, `setup.py`, `setup.cfg`, `requirements.txt`, `Pipfile` | | `build/`, `dist/`, `__pycache__/`, `node_modules/`, the caches of the tools |
| Rust | `Cargo.toml` | | `target/` |
| Scala | `build.sbt`, `settings.gradle(.kts)` | `pom.xml`, `build.gradle(.kts)` | `target/`, `build/`, `out/`, `.bloop/`, `.metals/` |
| TypeScript | a lock file (npm, yarn, pnpm, bun), `pnpm-workspace.yaml`, `lerna.json` | `package.json`, `tsconfig.json`, `jsconfig.json` | `node_modules/`, `dist/`, `build/`, `out/`, `coverage/`, the caches of the frameworks |

A file that is open in an output folder still sees the other files of that folder.

The other languages have their own lookup. For example, Lua and Protocol Buffers stop at the content root, and most
formats search all the project.

## Build manifests

Without the official plugins, nothing imports a build into the IDE. Each build tool has a rule, `<Tool>Manifests`, a
subclass of `BuildManifests` (`core`). The rule declares the names of the manifests once. One listener for each rule uses
them for two things:

- **The module roots** (`LiteModuleRoots`): sources, tests and excluded outputs. A root is only added, never removed.
- **The libraries** (`LiteEnvironment`), when the language reads them from the manifests: Gradle, Cargo, Python and npm.
  The IDE shows them as a `LiteLibrary`. A lock file changes only the libraries.

| Module | Rules |
|---|---|
| `dart` | `PubManifests` |
| `formats` | `TerraformManifests` |
| `kotlin` | `GradleManifests`, `MavenManifests` |
| `protobuf` | `BufManifests` |
| `python` | `PyprojectManifests` |
| `rust` | `CargoManifests` |
| `scala` | `SbtManifests` |
| `typescript` | `NpmManifests` |

`LiteEnvironments` is the base of the four loaders of libraries. It runs one load at a time for each project or manifest,
in the background, then it tells the IDE the new library roots. A load starts for an opened file, for a changed manifest
or lock file, and for a deleted folder.

A language gives its libraries one time, in `libraries(find)`. `LiteEnvironments` announces their roots to the IDE, with
a refresh of the disk. `LiteLibraryRootsProvider` gives them when the IDE asks, where a refresh is refused.

## Files that a project writes

`core` reads them, and each read gives an `Outcome`: the value, or a `LiteFailure`. The compiler refuses an `Outcome` that
nobody reads.

- `LiteFiles` reads a file, with a size limit, and follows its links.
- `LiteText` reads a JSON object, an address or a `%` escape.

`TomlReader` reads a TOML text, and skips what it cannot read. `VersionCatalog`, on this reader, is the only code that
knows a Gradle version catalog: `formats` takes the links from it, and `kotlin` the accessors and the jars.
In the same way, `ArbMessages` knows the messages of an `.arb` file, for `formats` and `dart`.

## Terminal keys

`terminal` takes a key from the event queue of the IDE, before the actions of the keymap, while a terminal has the focus.
The classic engine has no listener before its encoder, and the reworked engine runs its allowed actions first. In the
reworked engine, Lite also uses the key listener of the terminal view, an experimental API of 2026.3.

## Code layout

The larger modules (`kotlin`, `protobuf`, `python`, `qml`, `rust`, `typescript`) split their package by role (`ide`,
`lexer`, `parser`, `psi`, `resolve`, `types`…), and `formats` by family of formats. The others are one flat package
(`me.kevinlot.lite.<module>`).

Imported code is in `<module>/src/upstream` and in `<module>/src/main/grammars`. A script writes it: do not edit it. See
[Upstream code](#upstream-code).

### The modules

- `core`: what does not depend on a language.
  - The parts that each language plugs into the IDE (`LiteLanguage.kt`): file, file type, parser definition, highlighter
    factory, color keys, in-place rename.
  - The bases for braces, comments, references, rename, Find Usages and Go to Implementation.
  - `LiteReference`: the reference of a name token. A rename writes the new name in the token with `renameLeaf`. A
    language overrides `written` only when it writes another text: the backticks of Kotlin, the `on…Changed` of QML, a
    module that has the name of its file. When a token names a file by its path, `renamePath` changes only the last
    segment.
  - `LiteWordSearcher`: Find Usages and rename of a declaration that the code uses under another word (`getName` read as
    `name`). A language gives only the words.
  - `EmbeddedCode`: the code of another language in a host (a `run:` of YAML, an expression of Angular). It has the pieces
    that this language reads, with the text that replaces the rest, and it injects them. A language gives only the
    ranges and the replacements.
  - `withIncluded`: a file and the files that it includes, directly or not, the nearest first and each one once.
  - `LiteHierarchy`: the types and the overrides of a language, both ways. It has the walks: `nearest` finds the
    overridden members, `reachable` finds all the subtypes, and `users` finds what refers to an element. Each language
    says what a supertype is, and which member overrides another one.
  - The bases of the lexers and parsers written for Lite (`LiteLexer`, `LiteParser`): see
    [0003](decision/0003-shared-base-of-the-hand-written-parsers.md).
  - The rainbow brackets. Their colors are in `core/src/main/resources/colorSchemes/`.
  - The project boundaries and the build manifests, described above.
  - The resolve cache, safe with cycles, and the cache that knows the libraries.
  - `LiteKeysIndex`: the index of the files by key (a name, a package). Read the files with `psiFiles`: it sorts them by
    path, because the index gives them in no stable order, and the targets would change from one run to the next.
  - `runTool`, which runs an external tool. It works when the PTY plugin of the IDE is disabled.
  - The editor with a preview beside it (`LitePreview.kt`), for Markdown and CSV.
  - `testFixtures`: what the tests share. `MarkedResolve` checks the `<ref>`/`<def>` markers. `LiteTesting.kt` checks
    lexing, the restart at state 0, parsing, coloring and rename. `LinearTime` checks that the time of a work on a
    hostile text grows as the size of the text, and not faster. `LiteCorpus` finds the files of a corpus, and
    `CorpusReport` counts their errors and their names with no target. `ModuleRootsTesting.kt` helps with the module
    roots.
- `dart`: PSI over the imported grammar, lexical and member resolve, types (written, read from values, inferred for
  closures and generic calls), libraries (imports, exports, parts), packages and SDK from
  `.dart_tool/package_config.json`.
- `formats`: the configuration and data formats.
  - The engine is at the root of the package: a rule-based lexer, and a generic linker of declarations and references.
  - Each format is one short declaration, in the sub-package of its family: `config`, `infra`, `build`, `template`,
    `diagram`, `spec`, `data`.
    `Registrations.kt` gives the IDE three classes for each one: its extensions (`FmtExtensions`), its file type and
    its language. IntelliJ ignores `factoryClass` on the extensions of a language: it needs a class by format.
  - `$ref` JSON pointers, in YAML, and in JSON with the JSON plugin.
  - With the XML/HTML plugin: the injection of HTML `<script>` and `<style>`, and the links of the IntelliJ plugin
    descriptors (classes, includes).
  - The table preview of CSV and TSV, in Swing.
  - Cron expressions: a small language (lexer, parser) injected into YAML and HCL values.
  - The scripts that YAML, Dockerfile, Makefile, justfile, mise tasks and `package.json` hold, read as Lite Shell.
- `groovy`: Groovy scripts, classes, Gradle build scripts and Jenkinsfiles. Declarations and references chosen by node
  type, lexical resolve, class index, Jenkins steps.
- `kotlin`: PSI, Gradle classpath, resolve (with a bridge to Java), types.
- `lua`: hand-written lexer and parser. Declarations and references chosen by node type, scopes, resolve of `require` and of
  table fields.
- `markdown`: line lexer, links, anchors and definitions. A code block is injected with the Lite language of its fence.
  The preview goes from intellij-markdown to HTML to Swing, and Java2D draws the Mermaid blocks.
- `protobuf`: PSI over the imported grammar, resolve of packages and scopes as `protoc` does, imports.
- `python`: hand-written lexer and parser (expressions, patterns, statements: each class extends the one before), PSI,
  environment (project root, venv, stdlib), resolve with the types of annotations.
- `qml`: QML and `.qmltypes`. The parser of objects and bindings extends the JavaScript one. Qt import paths, qmldir and
  qmltypes, resolve (types, bindings, attached properties, JavaScript names).
- `rust`: PSI over the imported grammar, Cargo, module tree, resolve, types.
- `scala`: Scala 2 and 3 (sources, scripts, sbt files). The lexer knows strings (interpolation) and nested comments. The
  parser is a tolerant recursive descent (line breaks, Scala 3 indentation regions). Lexical resolve, name index.
- `shell`: sh, bash and zsh. Declarations and references chosen by node type (a word declares by its command: `local x`,
  `read x`), resolve, sourced scripts.
- `terminal`: the keys that the terminal of the IDE keeps from its program.
- `typescript`: TypeScript and JavaScript, one language. Hand-written lexer and parser (JSX), PSI, environment
  (`node_modules`, `tsconfig.json`), module resolution, resolve and types, hooks for the languages that embed JavaScript.
  The Angular templates are a template language over HTML, with expressions injected as TypeScript (with the XML/HTML
  plugin).

### The other folders

- `buildSrc/`: the conventions of the Gradle modules. `lite.module` gives the IDE, the toolchain and the test framework
  of the platform. `lite.grammar` is for a module with a generated lexer or parser
  (`liteGrammar { lexer(…); parser(…) }`, `LiteGrammar.kt`).
- `mise-tasks/`: the checks and the package that a developer and the CI run. See [Development](development.md).
- `playground/`: the manual test project, one small project for each language and format (see
  [its README](../playground/README.md)).
- `src/`: the plugin descriptor only. It includes `META-INF/lite-<module>.xml` of each module.
- `tools/`: the import scripts of the upstream code. `upstream.py` has the pinned commits and the shared helpers
  (`Target`: the module that an import writes into).

## Upstream code

- Checked against, without copied code: the grammars of the official or reference projects, each read under its
  license — Rego ([opa-idea-plugin](https://github.com/open-policy-agent/opa-idea-plugin), MIT), YAML, TOML, Python and
  Markdown (intellij-community, Apache 2.0), Lua ([EmmyLua](https://github.com/EmmyLua/IntelliJ-EmmyLua), Apache 2.0), Makefile (MIT), Handlebars, Gherkin and Terraform (Apache 2.0) in
  [intellij-plugins](https://github.com/JetBrains/intellij-plugins), Scala ([scala/scala](https://github.com/scala/scala) language specification and [intellij-scala](https://github.com/JetBrains/intellij-scala) `_ScalaCoreLexer.flex`, both Apache 2.0), HOCON (intellij-hocon,
  Apache 2.0), JFlex (Grammar-Kit, Apache 2.0), D2 (keyword list of d2, MPL-2.0), Mermaid (MIT), Bruno (MIT), Jinja (BSD-3), just (CC0), Dotenv (MIT), Properties (intellij-community, Apache 2.0), ignore files
  (Apache 2.0), KDL (intellij-kdl, MIT), CSV (intellij-csv-validator, Apache 2.0), QML (intellij-qml, MIT). The French
  and English Gherkin keywords come from Cucumber's `gherkin-languages.json` (MIT).
- Dart lexer/grammar: the [official Dart plugin](https://github.com/flutter/dart-intellij-third-party) (`third_party`,
  Apache 2.0) via [`tools/import_dart.py`](../tools/import_dart.py): their PSI dropped, a documentation comment kept as one
  token, four rules patched for forms the grammar rejects (see `dart/src/upstream/README.md`). License: `dart/THIRD_PARTY_LICENSE-dart-intellij.txt`.
- Groovy lexer/grammar: [intellij-community](https://github.com/JetBrains/intellij-community) (`plugins/groovy/groovy-psi`,
  Apache 2.0) via [`tools/import_groovy.py`](../tools/import_groovy.py): their PSI and stubs dropped, the lazy blocks kept
  as platform nodes, the parser's messages reduced to the keys it uses; `/` after `return`, `else`, `case`… opens a
  slashy string (see `groovy/src/upstream/README.md`). License: `groovy/THIRD_PARTY_LICENSE-intellij-community.txt`.
- Kotlin lexer/parser: the [Kotlin compiler](https://github.com/JetBrains/kotlin) (Apache 2.0) via
  [`tools/import_kotlin.py`](../tools/import_kotlin.py): stubs and KDoc parsing removed, eager parsing; the token ids come from its `core/language.syntax`
  (see `kotlin/src/upstream/README.md`). License: `kotlin/THIRD_PARTY_LICENSE-kotlin.txt`.
- Protocol Buffers lexer/grammar: [protoeditor](https://github.com/JetBrains/intellij-plugins/tree/master/protobuf)
  (Apache 2.0) via [`tools/import_protobuf.py`](../tools/import_protobuf.py): their PSI dropped, aggregate option
  values `{ … }` skipped as a balanced block (see `protobuf/src/upstream/README.md`); Google's well-known types (BSD-3) copied as is. Licenses:
  `protobuf/THIRD_PARTY_LICENSE-protoeditor.txt`, `protobuf/THIRD_PARTY_LICENSE-protobuf.txt`.
- Rust lexer/grammar: [intellij-rust](https://github.com/intellij-rust/intellij-rust) (MIT, archived January 2024) via
  [`tools/import_rust.py`](../tools/import_rust.py): their PSI dropped; the script also adds the syntax used by today's std
  (`const trait`, `const impl`, `[const]` bounds, `impl(crate) trait`, `safe fn`, `final fn`, `use<..>`) (see `rust/src/main/grammars/README.md`).
  License: `rust/THIRD_PARTY_LICENSE-intellij-rust.txt`.
- Shell lexer/grammar: [intellij-community](https://github.com/JetBrains/intellij-community) (`plugins/sh`, Apache
  2.0) via [`tools/import_shell.py`](../tools/import_shell.py): their PSI and lazy blocks dropped, four forms patched (see
  `shell/src/upstream/README.md`). License: `shell/THIRD_PARTY_LICENSE-intellij-community.txt`.
- Everything else (Lua, Python, TypeScript/JavaScript, QML, Scala, fish, Markdown, Rego, Handlebars/Mustache, Jinja2, D2, Mermaid, Bruno, Gherkin, JFlex, Grammar-Kit BNF, the formats) is written for this plugin.

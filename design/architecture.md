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

The root of the project is the first of these that exists, and never a folder that the IDE has not open:

1. the nearest folder with a root manifest;
2. the nearest folder with a module manifest;
3. the highest folder, below the content root, with `src/` or `.git` (a folder, or the file of a worktree or of a
   submodule);
4. the content root.

The manifests can be above the content root of the file, in another content root that holds it: the Gradle import makes
a content root of each `src/main`, inside the one of its module.

| Language | Root manifests | Module manifests | Output folders, ignored |
|---|---|---|---|
| Groovy | `settings.gradle` | `build.gradle`, `Jenkinsfile` | `.gradle/`, `build/`, `out/` |
| Kotlin | `settings.gradle(.kts)` | `build.gradle(.kts)` | `bin/`, `build/`, `out/`, `.gradle/`, `node_modules/` |
| Python | `pyproject.toml`, `setup.py`, `setup.cfg`, `requirements.txt`, `Pipfile` | | `build/`, `dist/`, `__pycache__/`, `node_modules/`, the caches of the tools |
| Rust | `Cargo.toml` | | `target/` |
| Scala | `build.sbt`, `settings.gradle(.kts)` | `pom.xml`, `build.gradle(.kts)` | `target/`, `build/`, `out/`, `.bloop/`, `.metals/` |
| TypeScript | a lock file (npm, yarn, pnpm, bun), `pnpm-workspace.yaml`, `lerna.json` | `package.json`, `tsconfig.json`, `jsconfig.json` | `node_modules/`, `dist/`, `build/`, `out/`, `coverage/`, the caches of the frameworks |

A file that is open in an output folder still sees the other files of that folder.

The other languages have their own lookup. For example, Lua and Protocol Buffers stop at the folder that is open in
the IDE, and most formats search all the project.

## Build manifests

Without the official plugins, nothing imports a build into the IDE. Each build tool has a rule, `<Tool>Manifests`, a
subclass of `BuildManifests` (`core`). The rule declares the names of the manifests once. One listener for each rule
uses them for two things:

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

`LiteEnvironments` is the base of the four loaders of libraries. It runs one load at a time for each project or
manifest, in the background, then it tells the IDE the new library roots. A load starts for an opened file, for a
changed manifest or lock file, and for a deleted folder.

A language gives its libraries one time, in `libraries(find)`. `LiteEnvironments` announces their roots to the IDE, with
a refresh of the disk. `LiteLibraryRootsProvider` gives them when the IDE asks, where a refresh is refused.

## Files that a project writes

`core` reads them, and each read gives an `Outcome`: the value, or a `LiteFailure`. The compiler refuses an `Outcome`
that nobody reads.

- `LiteFiles` reads a file, with a size limit, and follows its links.
- `LiteText` reads a JSON object, an address or a `%` escape.

`TomlReader` reads a TOML text, and skips what it cannot read. `VersionCatalog`, on this reader, is the only code that
knows a Gradle version catalog: `formats` takes the links from it, and `kotlin` the accessors and the jars.
In the same way, `ArbMessages` knows the messages of an `.arb` file, for `formats` and `dart`.

## Terminal keys

`terminal` takes a key from the event queue of the IDE, before the actions of the keymap, while a terminal has the
focus. The classic engine has no listener before its encoder, and the reworked engine runs its allowed actions first. In
the reworked engine, Lite also uses the key listener of the terminal view, an experimental API of 2026.3.

## Code layout

The larger modules (`kotlin`, `protobuf`, `python`, `qml`, `rust`, `typescript`) split their package by role (`ide`,
`lexer`, `parser`, `psi`, `resolve`, `types`…), and `formats` by family of formats. The others are one flat package
(`me.kevinlot.lite.<module>`).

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
  - `EmbeddedCode`: the code of another language in a host (a `run:` of YAML, an expression of Angular). It has the
    pieces that this language reads, with the text that replaces the rest, and it injects them. A language gives only
    the ranges and the replacements.
  - `withIncluded`: a file and the files that it includes, directly or not, the nearest first and each one once.
  - `LiteHierarchy`: the types and the overrides of a language, both ways. Each language says what its types, its members
    and its supertypes are, and which member `overrides` another one: one rule for the two ways. The walks are common:
    `overridden` goes up, `inheritors` and `overriders` go down. `family` gives all the members of the project that must
    keep one name, so a rename changes them together. `LiteOverrideReference` is the reference of an overriding name.
  - `LiteType`: a type with its arguments. `TypeHierarchy` finds its supertypes, the nearest first and each one once, and
    what their type parameters stand for. `match` finds the type parameters of a function from a value. Each kind of
    type of a language answers for itself: its supertypes, its elements.
  - `FoldersAbove`: the folders above a file, the nearest first. `inProject` stops at the folder that is open in the IDE:
    it is the rule for a file of the project. `all` has no limit: it is for a tool that climbs with no limit itself (pub,
    Cargo, Terraform). `upTo` stops at a given root. Never write a number of folders.
  - `LiteChain`: the type of a long chain (`a.b().c()…`), read from its start, so that no recursion guard cuts it. Dart,
    Python, Rust, Scala and TypeScript use it.
  - The bases of the lexers and parsers written for Lite (`LiteLexer`, `LiteParser`): see
    [0003](decision/0003-shared-base-of-the-hand-written-parsers.md). `LiteInterpolationLexer` reads the strings that
    have code (`"$name ${expr}"`), for Groovy, Kotlin and Scala.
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
- `dart`: Dart. The libraries come from `.dart_tool/package_config.json`.
- `formats`: the configuration and data formats, cron, and the scripts that other files hold.
  - The engine is at the root of the package: a rule-based lexer, and a generic linker of declarations and references.
  - Each format is one short declaration, in the sub-package of its family: `build`, `config`, `data`, `diagram`,
    `infra`, `spec`, `template`.
  - `Registrations.kt` gives the IDE three classes for each format: its extensions (`FmtExtensions`), its file type and
    its language. IntelliJ ignores `factoryClass` on the extensions of a language, so it needs one class for each
    format.
- `groovy`: Groovy, Gradle scripts and Jenkinsfiles. The operators are flat, and a line break ends a statement.
- `kotlin`: Kotlin, the Gradle classpath, and a bridge to the Java classes.
- `lua`: Lua, with `require` and the fields of the tables.
- `markdown`: Markdown and its preview: intellij-markdown gives HTML to Swing, and Java2D draws the Mermaid blocks.
- `protobuf`: Protocol Buffers, with the name rules of `protoc`.
- `python`: Python, with the types of the annotations. The lexer gives no token for the indentation.
- `qml`: QML and `.qmltypes`. The parser of the objects extends the one of JavaScript.
- `rust`: Rust, Cargo and the module tree. The parser reads the arguments of a macro as expressions. When a macro out of
  std has a syntax of its own, they are tokens. A type has traits, and a trait gives a value to its parameters and to its
  associated types: `RsImpl` reads one `impl` block. `RsTypes` reads the written types and the expressions, `RsCalls` the
  calls and the closures, and `RsPatterns` the patterns.
- `scala`: Scala 2 and 3, with the indentation regions of Scala 3.
- `shell`: sh, bash and zsh. The parser reads functions, commands, variables, sourced scripts and heredocs. The rest is
  a list of words, and the command of a word tells if it declares a name (`local x`, `read x`).
- `terminal`: the keys that the terminal of the IDE keeps from its program.
- `typescript`: TypeScript and JavaScript, one language. The Angular templates are a template language over HTML, with
  expressions injected as TypeScript.

### The other folders

- `buildSrc/`: the conventions of the Gradle modules. `lite.module` gives the IDE, the toolchain and the test framework
  of the platform.
- `mise-tasks/`: the checks and the package that a developer and the CI run. See [Development](development.md).
- `playground/`: the manual test project, one small project for each language and format (see
  [its README](../playground/README.md)).
- `src/`: the plugin descriptor only. It includes `META-INF/lite-<module>.xml` of each module.

## What stays apart

These parts look the same in more than one language. They stay apart, for the reason given:

- The scopes and the imports of each language: only `parent.parent` is common, the rules are the language.
- How each language reads a type from its code, and its own rules to choose an overload. The work on the types is
  `LiteType`: Dart, Kotlin, Rust and TypeScript use it.
- The numbers, the comments and the interpolated strings of the lexers: the grammars are different.
- The keywords and the operators of each language: a map is enough. The lexers share only the search of the longest
  operator, `LiteLexer.operator`. TypeScript and Scala have another rule for it.
- The search of a module (`TsModules`, `LuaResolve`, `PyResolver`, `ModuleTree`): each language has its own order.
- The number of arguments of a call: each language has its own rule for the default and the variable parameters.
- The color keys: the settings of the user save their names.
- `getName`, `setName` and `getTextOffset` of the declarations: repeated, but only the glue that the platform asks
  for.
- The folders above a file that Gradle and npm read on the disk, with no virtual file (`GradleProjects`,
  `IntellijPlatform`, `TsEnvironments`). The others use `FoldersAbove`.
- The path that a source writes: `renamePath` has the common part. The names that Lua, the JSON pointers and
  Handlebars write have their own rules.
- The files that a file includes: `withIncluded` walks them for Lua, Protocol Buffers, D2, just and Make. Shell follows each
  script to its end before the next one, as the shell runs them. The parents of a Jinja template are one chain.
- The declarations that a file gives for a name: each language has its own cache. They share the files,
  `LiteKeysIndex.psiFiles`.
- The references of Shell, Markdown and `formats`: they resolve without the cache of `LiteReference`, and some are soft.
- The guards against cycles: another form can change the results.

## Upstream code

Only the well-known types of Protocol Buffers are copied, as they are, from Google (BSD-3-Clause):
`protobuf/THIRD_PARTY_LICENSE-protobuf.txt`. All the other code is written for Lite.

The grammars of these projects were read to check Lite. No code comes from them, only the keywords of Gherkin and of D2:

| Project | License | Checked |
|---|---|---|
| Bruno | MIT | Bruno |
| [Cucumber](https://github.com/cucumber/gherkin) | MIT | the English and French keywords of Gherkin |
| D2 | MPL-2.0 | the list of keywords |
| dotenv | MIT | Dotenv |
| [EmmyLua](https://github.com/EmmyLua/IntelliJ-EmmyLua) | Apache-2.0 | Lua |
| Grammar-Kit | Apache-2.0 | JFlex |
| intellij-community | Apache-2.0 | Groovy, Markdown, Properties, Python, TOML, YAML |
| intellij-csv-validator | Apache-2.0 | CSV |
| intellij-hocon | Apache-2.0 | HOCON |
| intellij-kdl | MIT | KDL |
| [intellij-plugins](https://github.com/JetBrains/intellij-plugins) | Apache-2.0 | Gherkin, Handlebars, Terraform |
| intellij-qml | MIT | QML |
| [intellij-rust](https://github.com/intellij-rust/intellij-rust) | MIT | Rust |
| [intellij-scala](https://github.com/JetBrains/intellij-scala) | Apache-2.0 | Scala |
| Jinja | BSD-3-Clause | Jinja |
| just | CC0-1.0 | just |
| Mermaid | MIT | Mermaid |
| [opa-idea-plugin](https://github.com/open-policy-agent/opa-idea-plugin) | MIT | Rego |
| [scala/scala](https://github.com/scala/scala) | Apache-2.0 | the language specification of Scala |

The makefiles (a grammar under MIT) and the ignore files (Apache-2.0) were checked in the same way.

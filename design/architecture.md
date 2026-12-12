# Architecture

## Project boundaries (same rule for every language)

Name lookups never leave the file's project: nearest manifest (`Cargo.toml`; `settings.gradle(.kts)` then
`build.gradle(.kts)`; `pyproject.toml`/`setup.py`/`setup.cfg`/`requirements.txt`; a lock file, else `package.json`/
`tsconfig.json`; for Scala `build.sbt` or `settings.gradle(.kts)`, else the nearest `pom.xml` / `build.gradle(.kts)`), else the highest folder with `src/` or `.git` (a folder, or the file of a worktree or submodule) below the workspace root, else the workspace root.
Build outputs are ignored (`target/`; `bin/`, `build/`, `out/`; `build/`, `dist/`, `__pycache__/`…; `node_modules/`,
`dist/`, `.next/`…); libraries are always visible. Implemented once in `core`
(`ProjectLayout`, `LiteProjectScope`); each language only declares its manifests and output dirs.

## Code layout (modular)

```
core/       language-agnostic: library-aware cache, reference base, keys index, rename/find-usages bases, the parts each language plugs into the IDE (LiteLanguage: file, file type, parser definition, highlighter factory, color keys, in-place rename), brace/commenter helpers, external tools (runTool: works without the PTY plugin of the IDE), cycle-safe resolve cache, rainbow brackets, build manifests (BuildManifests: module roots, LiteModuleRoots; libraries, LiteEnvironment and LiteLibrary; LiteEnvironments, the base of the four loaders: one background load at a time for each project or manifest, then the library roots; a load starts for an opened file, a changed manifest or lock file, or a deleted folder); testFixtures: what the tests share (MarkedResolve: `<ref>`/`<def>` resolve checks; LiteTesting: lexing, restart at state 0, parse and coloring checks; corpus and roots helpers)
rust/       Rust: PSI over the imported grammar (Grammar-Kit, from intellij-rust), Cargo, module tree, resolve, types
kotlin/     Kotlin: PSI, Gradle classpath, resolve (+ Java bridge), types
            kotlin/src/upstream/java: parser imported from the Kotlin compiler (generated, do not edit)
python/     Python: PSI, environment (project root, venv, stdlib), resolve + annotation types
            python/src/upstream/java: lexer/parser imported from intellij-community (generated, do not edit)
typescript/ TypeScript + JavaScript (one language): hand-written lexer/parser (JSX), PSI, node_modules/tsconfig
            environment, module resolution, resolve + types; hooks for languages embedding JavaScript;
            Angular templates: a template language over HTML (with the XML/HTML plugin), expressions injected as TypeScript
qml/        QML (+ `.qmltypes`): object/binding parser extending the JavaScript one, Qt import paths, qmldir/qmltypes,
            resolve (types, bindings, attached properties, JavaScript names); depends on core and typescript
dart/       Dart: PSI over the imported grammar, lexical and member resolve, types (written, read from values, inferred
            for closures and generic calls), libraries (imports, exports, parts), packages and SDK from
            `.dart_tool/package_config.json`
            dart/src/upstream/java + src/main/grammars: lexer/grammar imported from the official Dart plugin (do not edit)
scala/      Scala 2 and 3 (sources, scripts, sbt files): string-aware lexer (interpolation, nested comments), tolerant
            recursive-descent parser (line breaks, Scala 3 indentation regions), lexical resolve, name index
groovy/     Groovy (scripts, classes, Gradle build scripts, Jenkinsfiles): declarations and references chosen by node
            type, lexical resolve, class index, Jenkins steps
            groovy/src/upstream + src/main/grammars: lexer/grammar imported from intellij-community (do not edit)
lua/        Lua: declarations and references chosen by node type, scopes, `require` and table-field resolution
            lua/src/upstream + src/main/grammars: lexer/parser imported from EmmyLua (do not edit)
shell/      Shell (sh, bash, zsh): declarations and references chosen by node type (a word declares by its command:
            `local x`, `read x`), resolve, sourced scripts
            shell/src/upstream/java + src/main/grammars: lexer/grammar imported from intellij-community (do not edit)
markdown/   Markdown: line lexer, links/anchors/definitions, code blocks injected with the Lite language of their fence,
            preview (intellij-markdown → HTML → Swing, beside the editor: LitePreview of core, as the CSV table), Mermaid blocks drawn with Java2D
protobuf/   Protocol Buffers: PSI over the imported grammar, protoc-style package/scope resolution, imports
            protobuf/src/upstream/java + src/main/grammars: lexer/grammar imported from protoeditor (do not edit)
terminal/   keys the IDE's terminal keeps from its program (Cmd+arrows on macOS, Ctrl+A/B/R/W): the event queue and a key listener on the Terminal plugin's views
formats/    configuration and data formats: a rule-based lexer and a generic declaration/reference linker (the engine,
            at the root of the package), one short declaration per format in a sub-package per family: `config`,
            `infra`, `build`, `template`, `diagram`, `spec`, `data`; `$ref` JSON pointers (YAML here, JSON with the JSON plugin);
            HTML `<script>`/`<style>` injection (with the XML/HTML plugin);
            links of IntelliJ plugin descriptors: classes, includes (with the XML/HTML plugin);
            CSV / TSV table preview (Swing, beside the editor);
            cron expressions: a small language (lexer, parser) injected into YAML and HCL values;
            scripts held by YAML, Dockerfile, Makefile, justfile, mise tasks and `package.json` read as Lite Shell
            (found by language id; a test-only dependency on shell/)
src/        the plugin descriptor only: includes META-INF/lite-<module>.xml of each module
buildSrc/   `lite.module` convention (local IDE, JBR 25, platform test framework); `lite.grammar` for a generated lexer or
            parser (`liteGrammar { lexer(…); parser(…) }`, LiteGrammar.kt)
playground/ manual test project: one small project per language and format (see its README)
tools/      import scripts for the upstream grammars (pinned commits and shared helpers in upstream.py: `Target`, the
            module an import writes into); hardening/, the submodule Hardening: its rule set for ktlint and its mise
            tasks (`mise run hardening:check`), not part of the plugin
```

Each language module depends on `core` only (QML also on `typescript`, for the JavaScript it embeds); adding a
language = a new module + one `xi:include` line. The larger modules (`kotlin`, `protobuf`, `python`, `qml`, `rust`,
`typescript`) split their package by role (`ide`, `lexer`, `parser`, `psi`, `resolve`, `types`…), `formats` by family
of formats; the others are one flat package (`me.kevinlot.lite.<module>`).

## Upstream code

- Rust lexer/grammar: [intellij-rust](https://github.com/intellij-rust/intellij-rust) (MIT, archived January 2024) via
  [`tools/import_rust.py`](../tools/import_rust.py): their PSI dropped; the script also adds the syntax used by today's std
  (`const trait`, `const impl`, `[const]` bounds, `impl(crate) trait`, `safe fn`, `final fn`, `use<..>`).
- Kotlin lexer/parser: the [Kotlin compiler](https://github.com/JetBrains/kotlin) (Apache 2.0) via
  [`tools/import_kotlin.py`](../tools/import_kotlin.py): stubs and KDoc parsing removed, eager parsing; the token ids come from its `core/language.syntax`.
- Python lexer/parser: [intellij-community](https://github.com/JetBrains/intellij-community) (Apache 2.0) via
  [`tools/import_python.py`](../tools/import_python.py).
- Shell lexer/grammar: [intellij-community](https://github.com/JetBrains/intellij-community) (`plugins/sh`, Apache
  2.0) via [`tools/import_shell.py`](../tools/import_shell.py): their PSI and lazy blocks dropped, four forms patched (see
  `shell/src/upstream/README.md`). License: `shell/THIRD_PARTY_LICENSE-intellij-community.txt`.
- Groovy lexer/grammar: [intellij-community](https://github.com/JetBrains/intellij-community) (`plugins/groovy/groovy-psi`,
  Apache 2.0) via [`tools/import_groovy.py`](../tools/import_groovy.py): their PSI and stubs dropped, the lazy blocks kept
  as platform nodes, the parser's messages reduced to the keys it uses; `/` after `return`, `else`, `case`… opens a
  slashy string (see `groovy/src/upstream/README.md`). License: `groovy/THIRD_PARTY_LICENSE-intellij-community.txt`.
- Lua lexer/parser: [EmmyLua](https://github.com/EmmyLua/IntelliJ-EmmyLua) (Apache 2.0), an exception approved by the
  user, JetBrains' Lua plugin being closed source, via [`tools/import_lua.py`](../tools/import_lua.py): its hand-written
  statement and expression parsers over the element types of `lua.bnf`; their PSI and stubs dropped, a `---` line one
  token, and the parser goes on after a statement it cannot read (see `lua/src/upstream/README.md`). License:
  `lua/THIRD_PARTY_LICENSE-emmylua.txt`.
- Protocol Buffers lexer/grammar: [protoeditor](https://github.com/JetBrains/intellij-plugins/tree/master/protobuf)
  (Apache 2.0) via [`tools/import_protobuf.py`](../tools/import_protobuf.py): their PSI dropped, aggregate option
  values `{ … }` skipped as a balanced block; Google's well-known types (BSD-3) copied as is. Licenses:
  `protobuf/THIRD_PARTY_LICENSE-protoeditor.txt`, `protobuf/THIRD_PARTY_LICENSE-protobuf.txt`.
- Dart lexer/grammar: the [official Dart plugin](https://github.com/flutter/dart-intellij-third-party) (`third_party`,
  Apache 2.0) via [`tools/import_dart.py`](../tools/import_dart.py): their PSI dropped, a documentation comment kept as one
  token, four rules patched for forms the grammar rejects (see `dart/src/upstream/README.md`). License: `dart/THIRD_PARTY_LICENSE-dart-intellij.txt`.
- Checked against, without copied code: the grammars of the official or reference projects, each read under its
  license — Rego ([opa-idea-plugin](https://github.com/open-policy-agent/opa-idea-plugin), MIT), YAML, TOML and
  Markdown (intellij-community, Apache 2.0), Makefile (MIT), Handlebars, Gherkin and Terraform (Apache 2.0) in
  [intellij-plugins](https://github.com/JetBrains/intellij-plugins), Scala ([scala/scala](https://github.com/scala/scala) language specification and [intellij-scala](https://github.com/JetBrains/intellij-scala) `_ScalaCoreLexer.flex`, both Apache 2.0), HOCON (intellij-hocon,
  Apache 2.0), JFlex (Grammar-Kit, Apache 2.0), D2 (keyword list of d2, MPL-2.0), Mermaid (MIT), Bruno (MIT), Jinja (BSD-3), just (CC0), Dotenv (MIT), Properties (intellij-community, Apache 2.0), ignore files
  (Apache 2.0), KDL (intellij-kdl, MIT), CSV (intellij-csv-validator, Apache 2.0), QML (intellij-qml, MIT). The French
  and English Gherkin keywords come from Cucumber's `gherkin-languages.json` (MIT).
- Everything else (TypeScript/JavaScript, QML, Scala, fish, Markdown, Rego, Handlebars/Mustache, Jinja2, D2, Mermaid, Bruno, Gherkin, JFlex, Grammar-Kit BNF, the formats) is written for this plugin.

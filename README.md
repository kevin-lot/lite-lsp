# Lite

Minimal native language support for IntelliJ IDEA 2026.3+ (build 262+). No LSP: everything runs inside
the IDE, with only `cargo metadata` / `rustc --print sysroot` (Rust, in a trusted project) and the system's
`python3 -I -c sysconfig` (Python) run once per project. Kotlin and TypeScript/JavaScript read their build files
directly.

## Why

Code is written by an agent (Claude Code); the IDE is where it is **read and checked**. So the plugin only does what
reading needs: highlighting, Ctrl/Cmd+Click (with enough type inference to follow `a.b().c`), Find Usages and rename.
Everything that helps *typing* code (completion, auto-import, optimize imports, inspections, formatting) is left out on
purpose: an agent writes imports itself, and the compiler/linter reports the rest. Less code runs while the editor is
open, and there is less to maintain.

## Languages

Lite supports more than 60 languages and formats: Rust, Kotlin, Python,
TypeScript and JavaScript, Dart, Scala, Groovy, Markdown, YAML and more. Each
one has highlighting, and most have Ctrl/Cmd+Click, Find Usages and rename.
The table and the limits of each language: [docs/languages.md](docs/languages.md).

## Install

1. Settings → Plugins → ⚙ → *Manage Plugin Repositories…* → add
   `https://github.com/kevin-lot/lite-lsp/releases/latest/download/updatePlugins.xml`, then install *Lite* from the
   *Marketplace* tab. The IDE then offers each new release as an update; installing one restarts the IDE (Lite is not
   reloaded in place: the element types of an unloaded plugin are never freed, and a few reloads fill their registry). Without it: `./gradlew buildPlugin` →
   *Install Plugin from Disk…* → `build/distributions/lite-<version>.zip`.
2. Disable the plugins in the *Replaces* column of [the table of languages](docs/languages.md): they register
   the same file extensions.
3. Rust std navigation: `rustup component add rust-src`.

## Docs

- [Architecture: project boundaries, code layout, upstream code](docs/architecture.md)
- [Development: build, tests, corpus variables, releases](docs/development.md)
- [Features for every language: rainbow brackets, module roots, terminal keys, cron](docs/features.md)
- [Languages and formats](docs/languages.md)

## License

[Apache License 2.0](LICENSE). Imported code keeps its own license: see [NOTICE](NOTICE) and "Upstream code".

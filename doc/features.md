# Features for every language

## Rainbow brackets

`()`, `[]` and `{}` are colored by nesting depth (five colors, cycling) in every language and format of the plugin.
Brackets inside strings and comments keep their color. Replaces the Rainbow Brackets plugin for these files; the
colors are in `core/src/main/resources/colorSchemes/` (no settings page).

## Project files and libraries

Lite reads the manifests and configs of a project (`package.json`, `pyvenv.cfg`, Gradle scripts and catalogs,
`buf.yaml`, `pubspec.yaml`, `package_config.json`, `.terraform/modules/modules.json`) up to 8 MB each, and runs no file of an untrusted project. A symbolic link of a project never makes a folder outside it a
library root: a venv's `site-packages` stays inside the venv, and a package of `node_modules` that links out of the
project must have the dependency's name in its `package.json` (`npm link`). A rename never changes a library member (a venv, `node_modules`, a jar):
renaming an override of a library method renames the project's own chain only, and a rename that starts on a library
member does not start. No rename changes a file out of the project either: a link to `~/.bashrc` or
`../other/x.md` leads to the file, but Shift+F6 on it is refused.

When `cargo metadata` fails, Lite writes its error to `idea.log` without the user and password of the addresses it
quotes (`https://***@host`).

## Module roots

Without the official plugins, nothing imports a build into the IDE's modules: the folders of code, tests and build
outputs stay plain folders (no packages in the Project view, no "Production" / "Test" scopes in Find Usages, outputs
indexed). Lite marks them from the manifests it finds in the project, as those imports do, and only adds: a root
marked by hand or by an earlier import stays as it is. Updated when a manifest changes or a folder appears (`target/`
after a build).

| Manifest | Module | Sources | Tests | Excluded |
|---|---|---|---|---|
| `build.gradle(.kts)` | kotlin | `src/<set>/{java,kotlin,groovy,scala}`, `resources`, folders named in `srcDir(…)`, the package roots of `build/generated` | sets `test…` / `…Test` | `build/` (but `generated`), `.gradle/` |
| `pom.xml` | kotlin | the same source sets, the package roots of `target/generated-sources` | `target/generated-test-sources` | `target/` (but those) |
| `build.sbt` | scala | `src/<set>/{scala,java}`, `resources` | sets `test…` | `target/`, `project/target/`, `.bsp/`, `.bloop/`, `.metals/` |
| `Cargo.toml` | rust | `src/` | `tests/`, `benches/`, `examples/` | `target/` |
| `pubspec.yaml` | dart | `lib/`, `bin/` | `test/`, `integration_test/` | `.dart_tool/`, `build/` |
| `pyproject.toml`, `setup.cfg`, `setup.py` | python | `src/` | `tests/`, `test/` | the venv (a folder with `pyvenv.cfg`), `.tox/`, caches, `build/`, `dist/` |
| `package.json`, `tsconfig.json` | typescript | `src/`, `rootDir` | `test/`, `tests/`, `__tests__/`, `e2e/` | `dist/`, `build/`, `coverage/`, framework caches, `outDir` (`node_modules`: a library) |
| `buf.yaml` | protobuf | the `path:` of each module (v2), else its folder | | |
| `*.tf`, `terragrunt.hcl` | formats | | | `.terraform/`, `.terragrunt-cache/` |

Only folders that exist and are written as they are: no build is run, a path computed by a script is not seen.
Manifests inside dependencies and outputs (`node_modules`, `target`, `build`…) are not read. Each module declares its
manifests once (`<Tool>Manifests`, a `BuildManifests` in core): one listener updates the roots (`LiteModuleRoots`)
and reloads the language's libraries when it reads them (Gradle, Cargo, Python, npm: a `LiteEnvironment`, shown as a
`LiteLibrary`). A lock file (`Cargo.lock`, `package-lock.json`…) only reloads the libraries. A folder that is deleted
reloads the libraries of the projects in it. A load that gave nothing starts again for the next file that opens.

## Terminal keys

Keys the IDE's terminal keeps from the program running in it, given back:

- macOS: Cmd+Left / Cmd+Right move by word: they send `ESC b` / `ESC f`, as Option+Left / Right do, instead of the
  hard-coded Ctrl+A / Ctrl+E. The shell and full-screen programs (Claude Code, vim, less) then agree, and Ctrl+A /
  Ctrl+E keep their own meaning (start / end of line).
- Every system: Ctrl+A, Ctrl+B, Ctrl+R, Ctrl+W reach the program even when the keymap binds them to an action the
  terminal lets run first (select all, close the tab, rename the session). Claude Code's session picker reads them
  (all projects, worktrees, branch filter, rename), the shell too. In a terminal these IDE actions stay on their menus.

Both terminal engines, only with the Terminal plugin enabled: the key is taken from the IDE's event queue, before the
keymap's actions, while a terminal has the focus; the reworked engine also through its experimental key listener API
of 2026.3.

## Cron expressions

A language of its own (lexer and parser), injected into YAML and HCL values. Each field has its own color (minute, hour,
day of month, month, day of week, year), and a malformed expression is a syntax error, underlined like in any other
parsed language. Nothing to click, no description of the schedule.

- **Five fields** in the value of a `cron` key, or of a `schedule…` key when it reads as cron fields (crontab, GitHub
  Actions, Kubernetes): `*`, lists, ranges, `/step`, month and day names.
- **AWS** `cron(…)` as a whole value (EventBridge, Serverless, `schedule_expression`): six fields with the year, `?` in
  exactly one of the two day fields, `L`, `LW`, `15W`, `6#3`, `6L`. `rate(5 minutes)` too, with either spelling of the
  unit for 1.
- **Syntax errors**: the number of fields, a value out of range, an unknown name, `?` outside AWS, the AWS day rule.
- **Left alone**: a value holding a template (`${…}`, `{{…}}`), `cron()` inside a sentence, JSON files.

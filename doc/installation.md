# Installation

Lite needs IntelliJ IDEA 2026.3 or later.

## Install

1. Open Settings → Plugins → ⚙ → *Manage Plugin Repositories…*, and add
   `https://github.com/kevin-lot/lite-lsp/releases/latest/download/updatePlugins.xml`.
2. Install *Lite* from the *Marketplace* tab.
3. Disable the plugins that Lite replaces: the column *Replaces* of [Languages and formats](languages.md). They register
   the same files.
4. For the standard library of Rust, run `rustup component add rust-src`.

## Update

The IDE offers each new release as an update. The update restarts the IDE.

## Install from the sources

1. Run `./gradlew buildPlugin`.
2. Choose *Install Plugin from Disk…*, and select `build/distributions/lite-<version>.zip`.

## What Lite runs

Lite runs two external tools, in the background:

- `cargo metadata` and `rustc --print sysroot`, for Rust, only in a project that you trust;
- the `python3` of the system, isolated (`-I`), for Python, only when the project has no venv or when its venv
  leads to no standard library.

For the other languages, Lite reads the build files itself.

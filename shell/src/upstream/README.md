# Upstream code (generated, do not edit)

`java/` and `../main/grammars/{sh.bnf,Sh.flex}` come from [JetBrains/intellij-community](https://github.com/JetBrains/intellij-community)
(`plugins/sh/core`, Apache License 2.0, see `../../THIRD_PARTY_LICENSE-intellij-community.txt`), imported by
[`tools/import_shell.py`](../../../tools/import_shell.py):

- `sh.bnf` (grammar rules) and `Sh.flex` (lexer), in Lite's package;
- `ShLexer` (merged words, strings and heredoc lines), `ShTokenTypes`, `ShParserUtil` (parsing modes, keywords read as
  words), `ShTokenType`, `ShCompositeElementType`.

Patched by the script, for forms upstream misreads: a line continuation ends a word (`then\⏎`), any non-ASCII character
belongs to a word (`icon=🚨`), a `$'…'` string in the pattern of `${x//pattern/…}`, and the value of `NAME=` starts right
after `=` (`IFS= read -r line` gave IFS the value `read`).

Not imported: their PSI (mixins, methods, interfaces), the lazy `{…}` / `do…done` blocks (they create PSI classes; the
blocks are parsed with the rest of the file), resolution, formatter and ShellCheck integration. Lite's PSI and
resolution are in `src/main/kotlin`. Re-run the script to update; edit the script, not these files.

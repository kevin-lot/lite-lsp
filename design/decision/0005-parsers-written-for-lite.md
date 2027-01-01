# 0005. Parsers written for Lite
- Date: 2026-12-24
- Status: accepted

## Context

The first rule was to import a grammar or a parser each time it was possible. An import reads all the syntax of its
language, but Lite reads only the declarations, the scopes, the references and the calls. It also brings its own element
types, its own way to build a tree, an import script and a license.

Python had the lexer and the parser of intellij-community: 10 900 lines of Java, for a module with 1 600 lines of its
own. Lite does not use the inspections, the language levels or the error messages that this parser is made for.

TypeScript, QML, Scala, Markdown, the formats and cron already had a lexer or a parser written for Lite. Each one had
its own copy of the same code: the buffer and the position, the lookahead, the line breaks, the soft keywords, the limit
of the recursion.

## Decision

Each language gets a lexer and a partial parser written for Lite, on `LiteLexer` and `LiteParser` of `core`. Lite
imports no grammar and no parser. An import goes away only after a comparison on real files: the same references go to
the same targets.

### The base

- `LiteLexer`: a language writes `next()`. A lexer with more state than its position also writes `stateHere()` and
  `reset()`.
- `LiteParser`: a language writes `file()`. The base gives the cursor, the linear lookahead, the line breaks, the soft
  keywords, the lists, the loops that always end, and the limit of the recursion.

### Python

- One lexer, for the colors and for the parser. It gives no token for the indentation.
- Three layers: `PyExpressionParser`, `PyPatternParser`, `PyParser`. The parser reads the blocks from the column of the
  first token of a line.
- A statement that navigation does not read has a common node, `STATEMENT`.

### Lua

Lua was the first language after Python. Its import was the only one that was not official (EmmyLua).

- The blocks are parsed with the file. The import parsed them later, when something read them.
- A documentation comment stays outside of the statement below it. The resolve finds it from the tokens.
- The statements that navigation does not read have the common node `STATEMENT`.

## Other options

- Keep the imports: no work, but two ways to build a tree in the same plugin, and code that Lite does not use.
- Import less of the Python parser: it needs its element types, its language levels and its services.
- tree-sitter: a native library for each system, and a second tree beside the PSI.
- Replace all the imports at one time: too much to compare and to review in one change.

## Consequences

- On the 2 004 files of a Python 3.15 installation, the new parser gives no error and the same colors as the import. The
  tree is the same, except for three differences: a tuple node in `assert a, b` and `del a, b`, the `;` outside of the
  statement, and the name of `type A = …`, now a declaration. The references go to the same places. More of them go to
  a type alias.
- The parsing time of these files is half of the time of the import.
- On 893 Lua files (269 000 lines: nmap, WirePlumber, MAME, LuaJIT), the new parser gives no error, the same tokens with
  the same colors, and the same target for each of the 251 440 references. The import also gave no error.
- The Lua parser reads what the import did not: `0x1p4`, a comment that starts with `--region`. An open string ends with
  its line, and does not take the next ones.
- Lite must follow the new syntax of each language by itself. `LITE_<X>_CORPUS` on the files of a new version shows what
  is missing.
- A new hand-written lexer or parser extends the base. What two languages need goes into the base.

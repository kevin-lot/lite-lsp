# 0003. Shared base of the hand-written parsers
- Date: 2026-12-23
- Status: accepted

## Context

TypeScript, QML, Scala, Markdown, the formats and cron had a lexer or a parser written for Lite. Each one had its own
copy of the same code: the buffer and the position, the lookahead, the line breaks, the soft keywords, the limit of the
recursion.

Python had the lexer and the parser of intellij-community: 10 900 lines of Java, for a module with 1 600 lines of its
own. Lite reads declarations, scopes, imports and expressions. It does not use the inspections, the language levels or
the error messages that this parser is made for.

## Decision

### The base

`core` has two abstract classes:

- `LiteLexer`: a language writes `next()`. A lexer with more state than its position also writes `stateHere()` and
  `reset()`.
- `LiteParser`: a language writes `file()`. The base gives the cursor, the linear lookahead, the line breaks, the soft
  keywords, the lists, the loops that always end, and the limit of the recursion.

Each lexer and parser written for Lite extends them.

### Python

Python has a lexer and a partial parser written for Lite:

- One lexer, for the colors and for the parser. It gives no token for the indentation.
- Three layers: `PyExpressionParser`, `PyPatternParser`, `PyParser`. The parser reads the blocks from the column of the
  first token of a line.
- A statement that navigation does not read has a common node, `STATEMENT`.

## Other options

- Keep the import: no work, but two thirds of the module are code that Lite does not use, and it has its own way to
  build a tree.
- Import less of it: its parser needs its element types, its language levels and its services.
- tree-sitter: a native library for each system, and a second tree beside the PSI.

## Consequences

- On the 2 004 files of a Python 3.15 installation, the new parser gives no error and the same colors as the import. The
  tree is the same, except for three differences: a tuple node in `assert a, b` and `del a, b`, the `;` outside of the
  statement, and the name of `type A = …`, now a declaration. The references go to the same places. More of them go to
  a type alias.
- The parsing time of these files is half of the time of the import.
- Lite must follow the new syntax of Python by itself. `LITE_PYTHON_CORPUS` on the standard library of a new version
  shows what is missing.
- A new hand-written lexer or parser extends the base. What two languages need goes into the base.

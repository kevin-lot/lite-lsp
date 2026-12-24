# 0004. Parsers written for Lite
- Date: 2026-12-24
- Status: accepted

## Context

The first rule was to import a grammar or a parser each time it was possible. An import reads all the syntax of its
language, but Lite reads only the declarations, the scopes, the references and the calls. It also brings its own element
types, its own way to build a tree, an import script and a license.

[0003](0003-shared-base-of-the-hand-written-parsers.md) gave a shared base to the parsers written for Lite, and replaced
the import of Python. The result was the same for navigation, with less code.

## Decision

- Each language gets a lexer and a partial parser written for Lite, on `LiteLexer` and `LiteParser`.
- Lite adds no new import. The languages that have one keep it until their turn. The [roadmap](../roadmap.md) gives the
  order.
- An import goes away only after a comparison on real files: the same references go to the same targets.

### Lua

Lua is the first one after Python. Its import was the only one that was not official (EmmyLua).

- The blocks are parsed with the file. The import parsed them later, when something read them.
- A documentation comment stays outside of the statement below it. The resolve finds it from the tokens.
- The statements that navigation does not read have a common node, `STATEMENT`.

## Other options

- Keep the imports: no work, but two ways to build a tree in the same plugin, and code that Lite does not use.
- Replace all the imports at one time: too much to compare and to review in one change.

## Consequences

- On 893 Lua files (269 000 lines: nmap, WirePlumber, MAME, LuaJIT), the new parser gives no error, the same tokens with
  the same colors, and the same target for each of the 251 440 references. The import also gave no error.
- The Lua parser reads what the import did not: `0x1p4`, a comment that starts with `--region`. An open string ends with its
  line, and does not take the next ones.
- Lite must follow the new syntax of each language by itself.

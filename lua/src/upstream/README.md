# Upstream code (generated, do not edit)

`java/`, `kotlin/` and `../main/grammars/lua.{bnf,flex}` come from [EmmyLua/IntelliJ-EmmyLua](https://github.com/EmmyLua/IntelliJ-EmmyLua)
(Apache License 2.0, see `../../THIRD_PARTY_LICENSE-emmylua.txt`), an exception the user approved (JetBrains' Lua
plugin is closed source), imported by [`tools/import_lua.py`](../../../tools/import_lua.py):

- `lua.flex` (lexer) and `LuaLexer`, `LuaLanguageLevel`;
- `LuaFileParser`, `LuaStatementParser`, `LuaExpressionParser`, `LuaParserUtilEx`: the hand-written parser the tree
  comes from, and `LuaParserUtil` (lazy blocks, comment binders);
- `lua.bnf`: the element types of that tree (and the rules of a generated parser the hand-written one stands for).

Patched by the script: a `---` line is one token (Lite reads an annotation per line); after a statement it cannot
read, the parser goes on with the next one (upstream gave up on the rest of the file). The element and token types are
Lite's (`LuaPsi.type`, with a lazy `BLOCK`, and `LuaTokens.token`, whose comments build their own leaves).

Not imported: their PSI, stubs, element type factories, the documentation-comment lexer and parser, resolution and
type inference. Lite's PSI and resolution are in `src/main/kotlin`. Re-run the script to update; edit the script, not
these files.

#!/usr/bin/env python3
"""Import into lua/ the Lua lexer and parser (hand-written, over the element types of a Grammar-Kit grammar) of
EmmyLua/IntelliJ-EmmyLua, the exception the user approved (JetBrains' Lua plugin is closed source).

    python3 tools/import_lua.py    # fetches the commit pinned in tools/upstream.py

Kept: lua.flex (lexer) and its LuaLexer, lua.bnf (the element types, and the rules the generated parser holds),
LuaFileParser, LuaStatementParser, LuaExpressionParser, LuaParserUtilEx (the parser the tree comes from),
LuaParserUtil, LuaLanguageLevel. Dropped: their PSI, stubs and element type factories (Lite's instead: `LuaPsi.type`,
a lazy `BLOCK` and plain types, and `LuaTokens.token`), the documentation-comment lexer and parser (a `---` line is
one token, read by Lite's LuaDoc.kt).
"""
import re

from upstream import ROOT, SOURCES, checkout, copy, header, patch, strip_psi, write

MODULE = ROOT / "lua"
PKG = "me.kevinlot.lite.lua"
UP = PKG + ".upstream"
THEIRS = "com.tang.intellij.lua"
HEADER = header("lua")

# Element and token types: Lite's, without stubs; the element factory makes `BLOCK` lazy (the parser collapses it), the
# token factory gives annotation lines their PSI leaf.
TYPES = [
    (f'  elementTypeClass="{UP}.LuaElementType"\n  elementTypeFactory="{UP}.LuaParserDefinitionKt.createType"\n'
     f'  tokenTypeClass="{UP}.LuaTokenType"\n  tokenTypeFactory="{UP}.LuaParserDefinitionKt.createToken"\n',
     f'  generate=[psi="no"]\n  elementTypeClass="{PKG}.LuaElementType"\n  elementTypeFactory="{PKG}.LuaPsi.type"\n'
     f'  tokenTypeClass="{PKG}.LuaTokenType"\n  tokenTypeFactory="{PKG}.LuaTokens.token"\n'),
]
PATCHES = {
    # one `---` line is one token: Lite reads an annotation per line (upstream joined consecutive lines for its parser)
    "lua.flex": [
        ("DOC_COMMENT=----*[^\\r\\n]*(\\r?\\n{LINE_WS}*----*[^\\r\\n]*)*", "DOC_COMMENT=----*[^\\r\\n]*"),
    ],
    "LuaFileParser.kt": [
        (f"import {UP}.LuaParserDefinition.Companion.FILE\n", f"import {PKG}.LuaParserDefinition.Companion.FILE\n"),
        # after a statement it cannot read, the parser goes on with the next one (upstream gave up on the rest of the file)
        ("            while (!b.eof()) {\n                b.advanceLexer()\n            }",
         "            while (!b.eof()) {\n                if (LuaStatementParser.parseStatement(b, 1) == null) b.advanceLexer()\n            }"),
    ],
}


def moved(text: str) -> str:
    """[text] with the upstream packages moved to ours (one flat package)."""
    return re.sub(rf"\b{re.escape(THEIRS)}(\.(?:lang|lexer|parser|psi\.parser|psi))?(?=[.;\n])", UP, text)


def out(name: str) -> str:
    return ("kotlin" if name.endswith(".kt") else "java") + "/" + UP.replace(".", "/") + "/" + name


def source(path):
    name = path.name
    text = patch(moved(path.read_text()), PATCHES.get(name, []), name)
    assert THEIRS not in text, f"{name}: upstream classes left"
    write(MODULE / "src/upstream" / out(name), HEADER + text)


def bnf(path):
    s = path.read_text()
    at = s.index("tokens = [")
    head, body = strip_psi(s[:at], s[at:], ["mixin", "stubClass", "implements"])
    head = patch(moved(head), TYPES, "lua.bnf")
    body = re.sub(r"\{\s*\}", "", moved(body))
    assert THEIRS not in head + body and "stubs" not in body, "upstream classes left in the grammar"
    write(MODULE / "src/main/grammars/lua.bnf", HEADER + head + body)


def flex(path):
    s = patch(moved(path.read_text()), PATCHES["lua.flex"], "lua.flex")
    assert THEIRS not in s
    write(MODULE / "src/main/grammars/lua.flex", HEADER + s)


def main():
    root = checkout("lua")
    src = root / "src/main/java" / THEIRS.replace(".", "/")
    bnf(src / "lua.bnf")
    flex(src / "lua.flex")
    source(root / "gen" / THEIRS.replace(".", "/") / "lexer/LuaLexer.java")
    source(src / "lang/LuaLanguageLevel.kt")
    source(src / "psi/LuaParserUtil.java")
    for name in ("LuaFileParser.kt", "LuaStatementParser.kt", "LuaExpressionParser.kt", "LuaParserUtilEx.kt"):
        source(src / "psi/parser" / name)
    copy(root / "LICENSE.txt", MODULE / SOURCES["lua"].license_file)


if __name__ == "__main__":
    main()

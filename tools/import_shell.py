#!/usr/bin/env python3
"""Import into shell/ the Shell lexer and grammar (Grammar-Kit) of JetBrains/intellij-community, its sh plugin.

    python3 tools/import_shell.py    # fetches the commit pinned in tools/upstream.py

Kept: sh.bnf (rules), Sh.flex (lexer), ShLexer (merged words, strings and heredoc lines), ShTokenTypes,
ShParserUtil (parsing modes, keywords read as words), ShTokenType, ShCompositeElementType. Dropped: their PSI (mixins,
methods, interfaces: Lite's is in src/main/kotlin) and the lazy `{…}` / `do…done` blocks, which create PSI classes
(the blocks are parsed with the rest of the file). Patched: forms upstream misreads (FLEX_PATCHES, BNF_PATCHES,
UTIL_PATCHES).
"""
import re

from upstream import ROOT, SOURCES, checkout, copy, header, patch, rename, strip_psi, write

MODULE = ROOT / "shell"
PKG = "me.kevinlot.lite.shell"
UP = PKG + ".upstream"
THEIRS = "com.intellij.sh"
HEADER = header("shell")

# Forms the upstream grammar misreads: `IFS= read -r line` gave IFS the value `read`; a value starts right after `=`.
BNF_PATCHES = [
    ("[assignment_list | <<parseUntilSpace (literal | composed_var)>>]",
     "[assignment_list | <<adjacentUntilSpace (literal | composed_var)>>]"),
]
UTIL_PATCHES = [
    ("  static boolean keywordsRemapped(",
     """  // Lite: what follows without a blank (the value of `NAME=`), read up to the next blank
  static boolean adjacentUntilSpace(PsiBuilder b, int level, Parser parser) {
    if (ShTokenTypes.whitespaceTokens.contains(b.rawLookup(0)) || ShTokenTypes.whitespaceTokens.contains(b.rawLookup(-1))) return false;
    return parseUntilSpace(b, level, parser);
  }

  static boolean keywordsRemapped("""),
]

# The upstream PSI settings the shared `strip_psi` does not know: interfaces chosen by rule name, and the lazy blocks.
NO_PSI = [
    ('  generate = [token-accessors="yes" java="8"]\n', '  generate=[psi="no" java="8"]\n'),
    ('  implements("function_definition|assignment_command|assignment_expression|literal")="com.intellij.psi.PsiNameIdentifierOwner"\n', ""),
    ('  extraRoot(".*block")=true\n', ""),
]


def moved(text: str) -> str:
    """[text] with the upstream packages moved to ours (one flat package)."""
    return re.sub(rf"\b{re.escape(THEIRS)}(\.(?:lexer|parser|psi))?(?=[.;])", UP, text)


def java(name: str, text: str):
    assert THEIRS not in text, name
    write(MODULE / "src/upstream/java" / UP.replace(".", "/") / name, HEADER + text)


def bnf(src):
    s = src.read_text()
    at = s.index("tokens = [")
    head, body = strip_psi(s[:at], s[at:], ["mixin", "implements", "elementTypeClass"])
    head = patch(head, NO_PSI[:1], "sh.bnf")
    body = patch(body, NO_PSI[1:] + BNF_PATCHES, "sh.bnf")
    # `extends=<rule>` shapes the tree and stays; `extends="<class>"` is a PSI base class
    body = re.sub(r'\s*\bextends\s*=\s*"[^"]*"', "", body)
    body = re.sub(r"\{\s*\}", "", body)
    head, body = moved(head), moved(body)
    assert THEIRS not in head + body and 'psi="no"' in head, "upstream classes left in the grammar"
    write(MODULE / "src/main/grammars/sh.bnf", HEADER + head + body)


# Forms the upstream lexer misreads, in its word rule:
#   * a line continuation (`\` then a newline) ends a word, as bash removes both (`then\⏎ echo` is `then echo`);
#     upstream kept it in the word (`then\⏎` read as a command);
#   * any non-ASCII character is part of a word (`icon=🚨`); upstream took only the letters and Latin-1;
#   * a `$'…'` string in the pattern of `${x//pattern/…}` (`${1//$'\e'\[+([0-9;])m/}`): upstream left the pattern
#     there, and read its `[` as a test.
FLEX_PATCHES = [
    ("WordFirst                = [[:letter:]||[:digit:]||[_/@?.*:%\\^+,~-]] | {EscapedAnyChar} | [\\u00C0-\\u00FF]",
     "WordFirst                = [[:letter:]||[:digit:]||[_/@?.*:%\\^+,~-]] | {EscapedChar} | [^\\x00-\\x7F]"),
    ("<PARAMETER_EXPANSION_EXPR> {\n",
     "<PARAMETER_EXPANSION_EXPR> {\n  {DollarSignRawString}'           { return RAW_STRING; }\n"),
]


def flex(src):
    write(MODULE / "src/main/grammars/Sh.flex", HEADER + patch(moved(src.read_text()), FLEX_PATCHES, "Sh.flex"))


def element_types(psi):
    for name in ("ShTokenType.java", "ShCompositeElementType.java"):
        s = moved((psi / name).read_text())
        s = s.replace(f"import {UP}.ShLanguage;\n", f"import {PKG}.ShLanguage;\n")
        java(name, s)


def parser_util(src):
    s = moved(src.read_text())
    s = patch(s, [
        (f"import {UP}.ShBundle;\n", ""),
        ('ShBundle.message("sh.parser.expected.similar.close.bracket")', '"expected similar close bracket"'),
    ] + UTIL_PATCHES, "ShParserUtil.java")
    java("ShParserUtil.java", s)


def main():
    root = checkout("shell")
    core = root / "plugins/sh/core"
    src = core / f"src/{THEIRS.replace('.', '/')}"
    bnf(core / "grammar/sh.bnf")
    flex(src / "lexer/Sh.flex")
    java("ShLexer.java", moved((src / "lexer/ShLexer.java").read_text()))
    java("ShTokenTypes.java", moved((src / "lexer/ShTokenTypes.java").read_text()))
    element_types(src / "psi")
    parser_util(src / "parser/ShParserUtil.java")
    copy(root / "LICENSE.txt", MODULE / SOURCES["shell"].license_file)


if __name__ == "__main__":
    main()

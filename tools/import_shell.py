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

from upstream import Target, checkout, patch, strip_psi

PKG = "me.kevinlot.lite.shell"
UP = PKG + ".upstream"
THEIRS = "com.intellij.sh"
SHELL = Target("shell", THEIRS)

# Forms the upstream grammar misreads: `IFS= read -r line` gave IFS the value `read`; a value starts right after `=`.
#
# A list of commands tried `pipeline_command_list | pipeline_command`: the first reads a command, finds no `|`, `&&`
# or `;`, and fails, then the second reads the same command again. Each nested `{` doubled the work, so 30 braces froze
# the IDE (SECURITY-REPORT.md, S3); upstream parsed the blocks lazily. The command is now read once, and the operators
# that follow make a `left` rule around it: the same tree.
PIPELINE = "(pipeline_command_list | pipeline_command)"
BNF_PATCHES = [
    ("[assignment_list | <<parseUntilSpace (literal | composed_var)>>]",
     "[assignment_list | <<adjacentUntilSpace (literal | composed_var)>>]"),
    (f"compound_case_list ::= ({PIPELINE} end_of_list?", "compound_case_list ::= (pipeline end_of_list?"),
    # before compound_list, whose anchor is inside this one
    (f"block_compound_list ::= newlines ({PIPELINE} end_of_list", "block_compound_list ::= newlines (pipeline end_of_list"),
    (f"compound_list ::= newlines ({PIPELINE} end_of_list", "compound_list ::= newlines (pipeline end_of_list"),
    (f"list ::= newlines ({PIPELINE} end_of_list?", "list ::= newlines (pipeline end_of_list?"),
    ("pipeline_command_list ::= pipeline_command (\n", "private pipeline ::= pipeline_command pipeline_command_list?\n\nleft pipeline_command_list ::= (\n"),
    (")+ {pin=2} // todo with pin", ")+ {pin=1}"),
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
    assert 'psi="no"' in head, "upstream PSI left in the grammar"
    SHELL.grammar("sh.bnf", head + body)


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
    SHELL.grammar("Sh.flex", patch(moved(src.read_text()), FLEX_PATCHES, "Sh.flex"))


def element_types(psi):
    for name in ("ShTokenType.java", "ShCompositeElementType.java"):
        s = moved((psi / name).read_text())
        s = s.replace(f"import {UP}.ShLanguage;\n", f"import {PKG}.ShLanguage;\n")
        SHELL.code(UP, name, s)


def parser_util(src):
    s = moved(src.read_text())
    s = patch(s, [
        (f"import {UP}.ShBundle;\n", ""),
        ('ShBundle.message("sh.parser.expected.similar.close.bracket")', '"expected similar close bracket"'),
    ] + UTIL_PATCHES, "ShParserUtil.java")
    SHELL.code(UP, "ShParserUtil.java", s)


def main():
    root = checkout("shell")
    core = root / "plugins/sh/core"
    src = core / f"src/{THEIRS.replace('.', '/')}"
    bnf(core / "grammar/sh.bnf")
    flex(src / "lexer/Sh.flex")
    SHELL.code(UP, "ShLexer.java", moved((src / "lexer/ShLexer.java").read_text()))
    SHELL.code(UP, "ShTokenTypes.java", moved((src / "lexer/ShTokenTypes.java").read_text()))
    element_types(src / "psi")
    parser_util(src / "parser/ShParserUtil.java")
    SHELL.license(root / "LICENSE.txt")


if __name__ == "__main__":
    main()

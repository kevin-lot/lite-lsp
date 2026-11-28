#!/usr/bin/env python3
"""Import into dart/ the Dart lexer and grammar (Grammar-Kit) of flutter/dart-intellij-third-party,
the official Dart plugin.

    python3 tools/import_dart.py    # fetches the commit pinned in tools/upstream.py

Kept: Dart.bnf (rules), Dart.flex (lexer), DartLexer (merged comments and string parts), DartTokenTypesSets,
DartGeneratedParserUtilBase (operators made of `>` tokens, lazy blocks), DartElementType. Dropped: their PSI (mixins,
methods, interfaces: Lite's is in src/main/kotlin), the documentation-comment lexer (a doc comment is one token).
"""
import re

from upstream import ROOT, SOURCES, checkout, copy, header, patch, rename, strip_psi, write

MODULE = ROOT / "dart"
PKG = "me.kevinlot.lite.dart"
UP = PKG + ".upstream"
THEIRS = "com.jetbrains.lang.dart"
HEADER = header("dart")


# Forms the upstream grammar rejects: `l..[0].x`, `(A, B) Function()`, `required (A, B) r` read as a function named
# `required`, and `C.a || C.b when c` read as a variable named `when`.
PATCHES = [
    (
        "(voidTypeFunctionType | untypedFunctionType | simpleType) typedFunctionType+",
        "(voidTypeFunctionType | untypedFunctionType | simpleType | recordType) typedFunctionType+",
    ),
    ("functionFormalParameter ::= !functionTypeWrapper (", "functionFormalParameter ::= !functionTypeWrapper !('required' recordType <<nonStrictID>>) ("),
    (
        "(arrayAccess | refOrThisOrSuperOrParenExpression callOrArrayAccessOrQualifiedRefExpression) << varInitWrapper >>\n",
        "(cascadeArrayAccess | refOrThisOrSuperOrParenExpression) callOrArrayAccessOrQualifiedRefExpression << varInitWrapper >>\n"
        'cascadeArrayAccess ::= arrayAccess {elementType="arrayAccessExpression"}\n',
    ),
    ("| type !'as' referenceExpression\n", "| type !('as' | 'when' expression) referenceExpression\n"),
]


def java(name, text):
    assert THEIRS not in text, name
    write(MODULE / "src/upstream/java" / UP.replace(".", "/") / name, HEADER + text)


def moved(text, package=f"{THEIRS}.lexer"):
    """[text] with [package] (and every other upstream one) moved to ours."""
    return rename(text, [(f"package {package};", f"package {UP};"), (f"{THEIRS}.", f"{UP}.")])


def bnf(src):
    s = src.read_text()
    at = s.index("tokens = [")
    # their PSI: mixins, interfaces, generated methods; `extends=<rule>` stays, it shapes the tree
    head, body = strip_psi(s[:at], s[at:], ["mixin", "implements"])
    head = head.replace(f'parserClass="{THEIRS}.DartParser"', f'generate=[psi="no"]\n\n  parserClass="{UP}.DartParser"')
    head = head.replace(f"{THEIRS}.", f"{UP}.")
    body = re.sub(r'\{\s*\}', "", body)
    assert THEIRS not in head + body and 'psi="no"' in head, "upstream classes left in the grammar"
    body = patch(body, PATCHES, "Dart.bnf")
    write(MODULE / "src/main/grammars/Dart.bnf", HEADER + head + body)


def flex(src):
    s = moved(src.read_text().replace(f"import static {THEIRS}.lexer.DartLexer.*;\n", ""))
    assert THEIRS not in s
    write(MODULE / "src/main/grammars/Dart.flex", HEADER + s)


def lexer(src):
    java("DartLexer.java", moved(src.read_text()))


def element_type(src):
    java("DartElementType.java", src.read_text().replace(f"package {THEIRS};", f"package {UP};\n\nimport {PKG}.DartLanguage;"))


def parser_util(src):
    java("DartGeneratedParserUtilBase.java", moved(src.read_text(), THEIRS))


def token_sets(src):
    s = src.read_text().replace(f"package {THEIRS};", f"package {UP};\n\nimport {PKG}.DartLanguage;")
    s = s.replace(f"import {THEIRS}.lexer.DartDocLexer;\n", "")
    s = s.replace(f"import {THEIRS}.psi.impl.DartLazyParseableBlockImpl;", "import com.intellij.psi.impl.source.tree.LazyParseablePsiElement;")
    s = s.replace(f"{THEIRS}.", f"{UP}.")
    s = s.replace("new DartDocCommentElementType()", 'new DartElementType("MULTI_LINE_DOC_COMMENT")')
    s = re.sub(r"\n  class DartDocCommentElementType extends ILazyParseableElementType \{.*?\n  \}\n(?=\n  class DartLazyParseableBlockElementType)", "\n", s, flags=re.S)
    s = s.replace("new DartLazyParseableBlockImpl(this, text)", "new LazyParseablePsiElement(this, text)")
    s = re.sub(r",\s*DartParserDefinition\.DART_FILE", "", s)
    s = s.replace("  // DartDocLexer splits MULTI_LINE_DOC_COMMENT in tokens\n", "")
    assert "DartDocLexer" not in s and "DartParserDefinition" not in s and "DartLazyParseableBlockImpl" not in s
    java("DartTokenTypesSets.java", s)


def main():
    root = checkout("dart") / "third_party"
    src = root / "src/main/java" / THEIRS.replace(".", "/")
    bnf(src / "Dart.bnf")
    flex(src / "lexer/Dart.flex")
    lexer(src / "lexer/DartLexer.java")
    element_type(src / "DartElementType.java")
    parser_util(src / "DartGeneratedParserUtilBase.java")
    token_sets(src / "DartTokenTypesSets.java")
    copy(root / "LICENSE.TXT", MODULE / SOURCES["dart"].license_file)


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Import into protobuf/ the Protocol Buffers lexer and grammar (Grammar-Kit) of JetBrains/intellij-plugins,
the protoeditor plugin.

    python3 tools/import_protobuf.py    # fetches the commit pinned in tools/upstream.py

Kept: proto.bnf (rules), proto.flex (lexer), ProtoTokenTypes, PbParserUtil (keyword identifiers, block-aware
recovery), Google's well-known types (google/protobuf/*.proto). Dropped: their PSI (mixins, stubs, psi interfaces) and the text-format parser of aggregate option
values (`option (x) = { … }`), which is skipped as a balanced block.
"""
import re

from upstream import ROOT, checkout, copy, header, strip_psi, write

MODULE = ROOT / "protobuf"
UP_PKG = "me.kevinlot.lite.proto.upstream"
UP_DIR = MODULE / "src/upstream/java" / UP_PKG.replace(".", "/")
HEADER = header("protobuf")


def bnf(src):
    s = src.read_text()
    head_end = s.index("tokens=[")
    # their PSI: interfaces, mixins, generated methods, stubs
    head, body = strip_psi(s[:head_end], s[head_end:], ["implements", "mixin", "stubClass", "elementTypeFactory"])
    head = re.sub(r'generate=\[[^\]]*\]', 'generate=[names="long" psi="no" tokens="no"]', head)
    head = head.replace('parserClass="com.intellij.protobuf.lang.parser.PbParser"', 'parserClass="me.kevinlot.lite.proto.parser.PbParser"')
    head = head.replace('parserUtilClass="com.intellij.protobuf.lang.parser.PbParserUtil"', f'parserUtilClass="{UP_PKG}.PbParserUtil"')
    head = head.replace('"static com.intellij.protobuf.lang.psi.ProtoTokenTypes.*"', f'"static {UP_PKG}.ProtoTokenTypes.*"')
    head = head.replace('elementTypeHolderClass="com.intellij.protobuf.lang.psi.PbTypes"', 'elementTypeHolderClass="me.kevinlot.lite.proto.parser.PbTypes"')
    head = head.replace('elementTypeClass="com.intellij.protobuf.lang.psi.PbElementType"', 'elementTypeClass="me.kevinlot.lite.proto.parser.PbElementType"')
    body = re.sub(r"\n\s*extends\s*=\s*'com\.[^']*'", '', body)
    # aggregate option values: a balanced block instead of the text-format grammar
    body = re.sub(r'AggregateValue ::= <<Block <<BlockBodyOptional AggregateValueEntry>>>> \{[^}]*\}',
                  "AggregateValue ::= '{' <<skipBalancedBlock>> '}' { pin = 1 }", body)
    body = re.sub(r'private AggregateValueEntry ::= <<parseTextField>> \{[^}]*\}\n', '', body)
    body = re.sub(r"private AggregateValueRecovery ::= !\('}' \| <<parseTextFieldName>>\)\n", '', body)
    assert "parseTextField" not in body, "text-format rules left"
    assert "com.intellij.protobuf" not in body, "upstream classes left"
    write(MODULE / "src/main/grammars/Proto.bnf", HEADER + head + body)


def flex(src):
    s = src.read_text()
    s = s.replace("package com.intellij.protobuf.lang.lexer;", "package me.kevinlot.lite.proto.lexer;")
    s = s.replace("import com.intellij.protobuf.lang.lexer.ProtoLexer.CommentStyle;\n", "")
    s = s.replace("import com.intellij.protobuf.lang.psi.ProtoTokenTypes;", f"import {UP_PKG}.ProtoTokenTypes;")
    # Lite: protobuf files only (C-style comments, keywords returned, no `1f` float casts)
    s = re.sub(r'%\{.*?%\}', '%{\n  private IElementType keyword(IElementType type) { return type; }\n  private static final boolean allowFloatCast = false;\n%}', s, flags=re.S)
    s = s.replace("commentStyle == CommentStyle.C_STYLE", "true").replace("commentStyle == CommentStyle.SH_STYLE", "false")
    assert "com.intellij.protobuf" not in s and "CommentStyle" not in s
    write(MODULE / "src/main/grammars/Proto.flex", HEADER + s)


def token_types(src):
    s = src.read_text()
    s = s.replace("package com.intellij.protobuf.lang.psi;", f"package {UP_PKG};\n\nimport me.kevinlot.lite.proto.lexer.ProtoTokenType;\nimport me.kevinlot.lite.proto.lexer.ProtoKeywordTokenType;\nimport me.kevinlot.lite.proto.lexer.ProtoCommentTokenType;")
    assert "com.intellij.protobuf" not in s
    write(UP_DIR / "ProtoTokenTypes.java", HEADER + s)


def parser_util(src):
    s = src.read_text()
    s = s.replace("package com.intellij.protobuf.lang.parser;", f"package {UP_PKG};")
    s = re.sub(r'import com\.intellij\.protobuf\.lang\.psi\.ProtoKeywordTokenType;', 'import me.kevinlot.lite.proto.lexer.ProtoKeywordTokenType;', s)
    s = re.sub(r'import com\.intellij\.protobuf\.lang\.psi\.ProtoTokenTypes;\n', '', s)
    s = re.sub(r'import com\.intellij\.protobuf\.[^\n]*\n', '', s)
    # text-format entry points are replaced by a balanced-block skip
    s = re.sub(r'\n  /\*\* Parses a prototext Field element[^\n]*\n  public static boolean parseTextField\(.*?\n  \}\n', '\n', s, flags=re.S)
    s = re.sub(r'\n  /\*\* Parses a prototext FieldName element[^\n]*\n  public static boolean parseTextFieldName\(.*?\n  \}\n', '\n', s, flags=re.S)
    s = s.replace("  private PbParserUtil() {}", '''  /** Added by the import: an aggregate option value `{ … }` is consumed up to its closing brace (not parsed). */
  public static boolean skipBalancedBlock(PsiBuilder builder, int level) {
    int depth = 0;
    while (!builder.eof()) {
      IElementType t = builder.getTokenType();
      if (t == ProtoTokenTypes.LBRACE) depth++;
      else if (t == ProtoTokenTypes.RBRACE) { if (depth == 0) return true; depth--; }
      builder.advanceLexer();
    }
    return true;
  }

  private PbParserUtil() {}''')
    assert "parseTextField" not in s and "com.intellij.protobuf" not in s, "parser util"
    write(UP_DIR / "PbParserUtil.java", HEADER + s)


def well_known(src_dir):
    """Google's well-known types (BSD-3, see their headers), served for `import "google/protobuf/…"`."""
    for proto in sorted(src_dir.glob("*.proto")):
        copy(proto, MODULE / "src/main/resources/include/google/protobuf" / proto.name)


def main():
    root = checkout("protobuf") / "protobuf/protoeditor-core"
    core = root / "src/com/intellij/protobuf"
    bnf(core / "bnf/proto.bnf")
    flex(core / "jflex/proto.flex")
    token_types(core / "lang/psi/ProtoTokenTypes.java")
    parser_util(core / "lang/parser/PbParserUtil.java")
    well_known(root / "resources/include/google/protobuf")


if __name__ == "__main__":
    main()

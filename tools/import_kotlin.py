#!/usr/bin/env python3
"""Import into kotlin/ the Kotlin lexer and parser (hand-written) of JetBrains/kotlin, the Kotlin compiler.

    python3 tools/import_kotlin.py    # fetches the commit pinned in tools/upstream.py

What changes vs upstream:
  * packages moved to me.kevinlot.lite.kotlin.{lexer,parser}
  * node types are plain element types (no stubs, no compiler PSI classes)
  * KDoc is a single comment token (no KDoc parser)
"""
import re

from upstream import ROOT, SOURCES, checkout, copy, header, patch, rename, write

MODULE = ROOT / "kotlin"
JAVA = MODULE / "src/upstream/java/me/kevinlot/lite/kotlin/upstream"
PKG = "me.kevinlot.lite.kotlin"
# Imported code lives in its own package: nothing in it is ours to edit.
UP = f"{PKG}.upstream"

LEXER_FILES = ["KtTokens.java", "KtToken.java", "KtSingleValueToken.java", "KtKeywordToken.java", "KtModifierKeywordToken.java"]
# Token ids of KtTokens, plain constants shared with the compiler's multiplatform parser.
SYNTAX_FILES = ["SyntaxId.kt", "BasicSyntaxElementTypeIds.kt", "KotlinSyntaxTokenIds.kt"]
LEXER_IMPL = ["KotlinLexer.java", "KotlinLexerException.java"]
PARSER_FILES = [
    "AbstractKotlinParsing.java", "KotlinParsing.java", "KotlinExpressionParsing.java",
    "SemanticWhitespaceAwarePsiBuilder.java", "SemanticWhitespaceAwarePsiBuilderImpl.java",
    "SemanticWhitespaceAwarePsiBuilderAdapter.java", "SemanticWhitespaceAwarePsiBuilderForByClause.java",
    "TruncatedSemanticWhitespaceAwarePsiBuilder.java", "TokenStreamPattern.java", "TokenStreamPredicate.java",
    "AbstractTokenStreamPattern.java", "AbstractTokenStreamPredicate.java", "FirstBefore.java", "LastBefore.java",
    "Consumer.java", "KotlinWhitespaceAndCommentsBinders.kt",
]
NOTICE = header("kotlin")


RENAMES = [
    ("org.jetbrains.kotlin.lexer", f"{UP}.lexer"),
    ("org.jetbrains.kotlin.syntax", f"{UP}.syntax"),
    ("org.jetbrains.kotlin.parsing", f"{UP}.parser"),
    ("org.jetbrains.kotlin.lang.BinaryOperationPrecedence", f"{UP}.parser.BinaryOperationPrecedence"),
    ("org.jetbrains.kotlin.psi.stubs.elements.KtTokenSets", f"{UP}.parser.KtTokenSets"),
    ("org.jetbrains.kotlin.KtNodeTypes", f"{UP}.parser.KtNodeTypes"),
    ("org.jetbrains.kotlin.idea.KotlinLanguage", f"{PKG}.KtLanguage"),
    ("KotlinLanguage.INSTANCE", "KtLanguage.INSTANCE"),
]
# KDoc is one comment token: KtTokens loses its link to the KDoc lexer.
KT_TOKENS = [
    ("import org.jetbrains.kotlin.kdoc.lexer.KDocTokens;\n", ""),
    ("import org.jetbrains.kotlin.psi.KtPsiUtil;\n", ""),
    ("@NotNull IElementType DOC_COMMENT   = KDocTokens.KDOC;", '@NotNull IElementType DOC_COMMENT   = new KtToken("KDoc");'),
]


def read(path) -> str:
    return rename(path.read_text(), RENAMES)


def node_types(src: str) -> str:
    """KtNodeTypes with plain element types: `NAME = KtStubBasedElementTypes.X` -> `new KtNodeType("NAME")`."""
    out = []
    for line in src.splitlines():
        m = re.match(r'(\s*)(@Deprecated\s+)?@NotNull\s+(I\w*ElementType)\s+(\w+)\s*=\s*(.+);\s*$', line)
        if not m:
            if line.startswith("import org.jetbrains.kotlin.psi") or "KtStubBasedElementTypes" in line:
                continue
            out.append(line)
            continue
        indent, dep, kind, name, value = m.groups()
        dep = dep or ""
        if re.fullmatch(r"[A-Z_]+", value):  # alias of another constant
            out.append(f"{indent}{dep}@NotNull {kind} {name} = {value};")
        elif kind == "IFileElementType":
            # .kt and .kts share one file type; it picks parseFile/parseScript from the file name.
            out.append(f"{indent}{dep}@NotNull IFileElementType {name} = KtFileElementType.INSTANCE;")
        elif "KtLeftBoundNodeType" in value:
            out.append(f'{indent}{dep}@NotNull IElementType {name} = new KtNodeType.KtLeftBoundNodeType("{name}");')
        else:
            out.append(f'{indent}{dep}@NotNull IElementType {name} = new KtNodeType("{name}");')
    t = "\n".join(out) + "\n"
    t = t.replace("package org.jetbrains.kotlin;", f"package {UP}.parser;\n\nimport {PKG}.KtLanguage;\nimport {PKG}.parser.KtFileElementType;")
    return t


NODE_TYPE = f"""{NOTICE}package {UP}.parser;

import com.intellij.psi.tree.IElementType;
import {PKG}.KtLanguage;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;

/** Composite element type of the Kotlin tree (PSI is created by KtPsiFactoryImpl from the type). */
public class KtNodeType extends IElementType {{
    public KtNodeType(@NotNull @NonNls String debugName) {{
        super(debugName, KtLanguage.INSTANCE);
    }}

    /** Left-bound: whitespace before it is not included (used for delegation calls). */
    public static class KtLeftBoundNodeType extends KtNodeType {{
        public KtLeftBoundNodeType(@NotNull @NonNls String debugName) {{
            super(debugName);
        }}

        @Override
        public boolean isLeftBound() {{
            return true;
        }}
    }}
}}
"""

TOKEN_SETS = f"""{NOTICE}package {UP}.parser;

import com.intellij.psi.tree.TokenSet;
import {UP}.lexer.KtTokens;

/** The two token sets of the compiler's KtTokenSets that the parser needs. */
public interface KtTokenSets {{
    TokenSet POSTFIX_OPERATIONS = TokenSet.create(KtTokens.PLUSPLUS, KtTokens.MINUSMINUS, KtTokens.EXCLEXCL, KtTokens.DOT,
        KtTokens.SAFE_ACCESS, KtTokens.ERROR_SAFE_ACCESS);
    TokenSet PREFIX_OPERATIONS = TokenSet.create(KtTokens.MINUS, KtTokens.PLUS, KtTokens.MINUSMINUS, KtTokens.PLUSPLUS, KtTokens.EXCL);
}}
"""

ENTRY = f"""{NOTICE}package {UP}.parser;

import com.intellij.lang.ASTNode;
import com.intellij.lang.PsiBuilder;
import com.intellij.lang.PsiParser;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;

/** Parses a whole `.kt` / `.kts` file eagerly (no lazy blocks or lambdas). */
public class KtParser implements PsiParser {{
    private final boolean script;

    public KtParser(boolean script) {{
        this.script = script;
    }}

    @Override
    public @NotNull ASTNode parse(@NotNull IElementType root, @NotNull PsiBuilder builder) {{
        KotlinParsing parsing = KotlinParsing.createForTopLevelNonLazy(new SemanticWhitespaceAwarePsiBuilderImpl(builder));
        if (script) parsing.parseScript(); else parsing.parseFile();
        return builder.getTreeBuilt();
    }}
}}
"""


def main():
    up = checkout("kotlin")
    psi = up / "compiler/psi"
    lexer = psi / "parser/src/org/jetbrains/kotlin/lexer"
    for f in LEXER_FILES:
        t = read(psi / "psi-api/src/org/jetbrains/kotlin/lexer" / f)
        write(JAVA / "lexer" / f, patch(t, KT_TOKENS, f) if f == "KtTokens.java" else t)
    for f in SYNTAX_FILES:
        write(JAVA / "syntax" / f, read(up / "core/language.syntax/common/src/org/jetbrains/kotlin/syntax" / f))
    for f in LEXER_IMPL:
        write(JAVA / "lexer" / f, read(lexer / f))
    write(MODULE / "src/main/grammars/Kotlin.flex", NOTICE + read(lexer / "Kotlin.flex"))

    for f in PARSER_FILES:
        write(JAVA / "parser" / f, read(psi / "parser/src/org/jetbrains/kotlin/parsing" / f))
    prec = read(psi / "psi-api/src/org/jetbrains/kotlin/lang/BinaryOperationPrecedence.kt")
    write(JAVA / "parser/BinaryOperationPrecedence.kt", prec.replace("package org.jetbrains.kotlin.lang", f"package {UP}.parser"))
    write(JAVA / "parser/KtNodeTypes.java", NOTICE + node_types((psi / "psi-api/src/org/jetbrains/kotlin/KtNodeTypes.java").read_text()))
    write(JAVA / "parser/KtNodeType.java", NODE_TYPE)
    write(JAVA / "parser/KtTokenSets.java", TOKEN_SETS)
    write(JAVA / "parser/KtParser.java", ENTRY)
    copy(up / "license/LICENSE.txt", MODULE / SOURCES["kotlin"].license_file)


if __name__ == "__main__":
    main()

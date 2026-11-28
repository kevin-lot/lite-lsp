#!/usr/bin/env python3
"""Import into groovy/ the Groovy lexer and grammar (Grammar-Kit) of JetBrains/intellij-community, its groovy-psi module.

    python3 tools/import_groovy.py    # fetches the commit pinned in tools/upstream.py

Kept: groovy.bnf (rules, already without generated PSI), groovy.flex (lexer), GroovyLexer and GroovyLexerBase (merged
comments and string parts, regex or division), GroovyTokenTypes, GroovyTokenSets, GroovyElementType, the parser's
helpers (parserUtils.kt, tokenSets.kt, GroovyGeneratedParserUtils.kt, GroovyParser) and userDataHolder.kt. Dropped:
their PSI, stubs (the element types of classes, methods, fields… become plain ones), the PSI classes of the lazy blocks
(a block is a platform node until it is read), the GroovyDoc lexer (a doc comment is one token). The parser's messages come from GroovyBundle.properties,
reduced to the keys it uses (messages/LiteGroovyParserBundle.properties).
"""
import re

from upstream import ROOT, SOURCES, checkout, copy, header, patch, write

MODULE = ROOT / "groovy"
PKG = "me.kevinlot.lite.groovy"
UP = PKG + ".upstream"
THEIRS = "org.jetbrains.plugins.groovy"
HEADER = header("groovy")
BUNDLE = "messages.LiteGroovyParserBundle"

PATCHES = {
    # their stubs and lazy blocks: the element type classes of declarations and blocks
    "groovy.bnf": [],
    # a doc comment is one token (no GroovyDoc lexer)
    "groovy.flex": [
        (f"import static {UP}.groovydoc.parser.GroovyDocElementTypes.*;\n", ""),
        ("{ return storeToken(GROOVY_DOC_COMMENT); }", "{ return storeToken(GroovyTokenTypes.mDOC_COMMENT); }"),
    ],
    "GroovyTokenTypes.java": [
        ("public interface GroovyTokenTypes {\n",
         'public interface GroovyTokenTypes {\n  // Lite: a GroovyDoc comment, one token\n'
         '  IElementType mDOC_COMMENT = new GroovyElementType("GROOVY_DOC_COMMENT");\n'),
    ],
    "GroovyLexerBase.java": [
        (f"import static {UP}.lexer.TokenSets.KEYWORDS;\n", f"import static {UP}.psi.GroovyTokenSets.KEYWORDS;\n"),
        # after a keyword that starts an expression, `/` opens a slashy string (`return /z/`), as for groovyc;
        # upstream divided after every keyword
        ("TokenSet.orSet(KEYWORDS, STRING_LITERALS, TokenSet.create(",
         "TokenSet.orSet(TokenSet.andNot(KEYWORDS, EXPRESSION_STARTS), STRING_LITERALS, TokenSet.create("),
        ("  // see groovy.g: allowRegexpLiteral()\n",
         "  // Lite: keywords after which an expression starts\n"
         "  private static final TokenSet EXPRESSION_STARTS = TokenSet.create(GroovyTokenTypes.kASSERT, GroovyTokenTypes.kCASE,\n"
         "    GroovyTokenTypes.kDO, GroovyTokenTypes.kELSE, GroovyTokenTypes.kIN, GroovyTokenTypes.kRETURN, GroovyTokenTypes.kTHROW);\n\n"
         "  // see groovy.g: allowRegexpLiteral()\n"),
    ],
    # a lazy block is a platform node; its PSI is Lite's, chosen from its element type (GroovyPsi.create)
    "GrCodeBlockElementType.java": [
        (f"import {UP}.psi.impl.statements.blocks.GrBlockImpl;\n", "import com.intellij.psi.impl.source.tree.LazyParseableElement;\n"),
        ("  public abstract @NotNull GrBlockImpl createNode(final CharSequence text);",
         "  public @NotNull ASTNode createNode(final CharSequence text) {\n    return new LazyParseableElement(this, text);\n  }"),
    ],
    "parserUtils.kt": [
        (f"import {UP}.parser.GroovyElementTypes.IMPORT_ALIAS\n", ""),
        (f"import {THEIRS}.GroovyBundle\n", f"import {UP}.GroovyBundle\n"),
    ],
}
# The element type of `import a.B as C`'s alias, declared upstream among their stub types.
IMPORT_ALIAS = '\n/** Lite: the alias of `import a.B as C` (declared upstream with the stub element types). */\n' \
               '@JvmField val IMPORT_ALIAS: IElementType =\n' \
               '    me.kevinlot.lite.groovy.upstream.lexer.GroovyElementType("IMPORT_ALIAS")\n'

BUNDLE_CLASS = f'''package {UP}

import com.intellij.DynamicBundle
import org.jetbrains.annotations.PropertyKey

/** Lite: the parser's messages, the keys of upstream's GroovyBundle it uses. */
object GroovyBundle {{
    const val BUNDLE: String = "{BUNDLE}"
    private val instance = DynamicBundle(GroovyBundle::class.java, BUNDLE)

    @JvmStatic
    fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any?): String = instance.getMessage(key, *params)
}}
'''


def moved(text: str) -> str:
    """[text] with the upstream packages moved to ours: `lang.*` and `util` under upstream, the language to Lite's."""
    text = text.replace(f"{THEIRS}.GroovyLanguage", f"{PKG}.GroovyLanguage")
    text = text.replace(f"{THEIRS}.lang.", f"{UP}.").replace(f"{THEIRS}.lang;", f"{UP};")
    return text.replace(f"{THEIRS}.util", f"{UP}.util")


def out(name: str, package: str) -> str:
    return ("kotlin" if name.endswith(".kt") else "java") + "/" + package.replace(".", "/") + "/" + name


def source(path, package: str, extra: str = ""):
    name = path.name
    text = patch(moved(path.read_text()), PATCHES.get(name, []), name) + extra
    assert THEIRS not in text, f"{name}: upstream classes left"
    write(MODULE / "src/upstream" / out(name, package), HEADER + text)


# The lazy blocks: their element types, without the PSI class each one creates (GrCodeBlockElementType's node instead).
BLOCK_TYPES = ("GrBlockElementType.java", "GrClosureElementType.java", "GrBlockLambdaBodyElementType.java",
               "GrConstructorBlockElementType.java")


def block_type(path):
    text = moved(path.read_text())
    text = re.sub(rf"import {re.escape(UP)}\.psi\.impl\.[\w.]+;\n", "", text)
    text, count = re.subn(r"\n  @Override\n  public @NotNull GrBlockImpl createNode\(CharSequence text\) \{\n    return new \w+\(this, text\);\n  \}\n", "\n", text)
    assert count == 1 and THEIRS not in text, path.name
    write(MODULE / "src/upstream" / out(path.name, UP + ".parser"), HEADER + text)


def bnf(path):
    s = moved(path.read_text())
    # element types with stubs: a plain element type instead (the lazy blocks keep theirs)
    s = re.sub(rf"\s*\belementTypeClass = '{re.escape(UP)}\.(?:psi\.stubs\.elements\.[A-Za-z]+|parser\.GrEnumDefinitionBodyElementType)'", "", s)
    s = re.sub(r"\{\s*\}", "", s)
    assert "stubs" not in s, "stub element types left in the grammar"
    write(MODULE / "src/main/grammars/groovy.bnf", HEADER + s)
    return s


def flex(path):
    s = patch(moved(path.read_text()), PATCHES["groovy.flex"], "groovy.flex")
    assert THEIRS not in s
    write(MODULE / "src/main/grammars/groovy.flex", HEADER + s)


def messages(properties, used: str):
    """The entries of [properties] whose key is quoted in [used]."""
    keys = set(re.findall(r"['\"]([a-z][a-zA-Z0-9]*(?:\.[a-zA-Z0-9]+)+)['\"]", used))
    lines = [line for line in properties.read_text().splitlines() if line.split("=", 1)[0].strip() in keys]
    write(MODULE / f"src/main/resources/{BUNDLE.replace('.', '/')}.properties",
          f"# {HEADER[3:]}" + "\n".join(sorted(lines)) + "\n")


def main():
    root = checkout("groovy")
    psi = root / "plugins/groovy/groovy-psi"
    lang = psi / "src/org/jetbrains/plugins/groovy/lang"
    grammar = bnf(lang / "parser/groovy.bnf")
    flex(lang / "lexer/groovy.flex")
    for name in ("GroovyElementType.java", "GroovyLexer.java", "GroovyLexerBase.java", "GroovyTokenTypes.java"):
        source(lang / "lexer" / name, UP + ".lexer")
    source(lang / "psi/GroovyTokenSets.java", UP + ".psi")
    for name in ("GroovyParser.java", "GroovyGeneratedParserUtils.kt", "tokenSets.kt", "GrCodeBlockElementType.java"):
        source(lang / "parser" / name, UP + ".parser")
    for name in BLOCK_TYPES:
        block_type(lang / "parser" / name)
    source(lang / "parser/parsing/util/ParserUtils.java", UP + ".parser.parsing.util")
    source(lang / "parser/parserUtils.kt", UP + ".parser", IMPORT_ALIAS)
    source(psi / "src/org/jetbrains/plugins/groovy/util/userDataHolder.kt", UP + ".util")
    write(MODULE / "src/upstream" / out("GroovyBundle.kt", UP), HEADER + BUNDLE_CLASS)
    messages(psi / "resources/messages/GroovyBundle.properties", grammar + (lang / "parser/parserUtils.kt").read_text())
    copy(root / "LICENSE.txt", MODULE / SOURCES["groovy"].license_file)


if __name__ == "__main__":
    main()

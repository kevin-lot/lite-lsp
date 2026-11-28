# Upstream code (generated, do not edit)

`java/`, `kotlin/` and `../main/grammars/groovy.{bnf,flex}` come from [JetBrains/intellij-community](https://github.com/JetBrains/intellij-community)
(`plugins/groovy/groovy-psi`, Apache License 2.0, see `../../THIRD_PARTY_LICENSE-intellij-community.txt`), imported by
[`tools/import_groovy.py`](../../../tools/import_groovy.py):

- `groovy.bnf` (grammar rules, already without generated PSI) and `groovy.flex` (lexer), in Lite's packages;
- `GroovyLexer`, `GroovyLexerBase` (merged comments and string parts, regex or division), `GroovyTokenTypes`,
  `GroovyTokenSets`, `GroovyElementType`, `GroovyParser`, `parserUtils.kt`, `tokenSets.kt`,
  `GroovyGeneratedParserUtils.kt`, `ParserUtils`, `userDataHolder.kt`;
- the element types of the lazy blocks (`GrCodeBlockElementType` and its subclasses), whose node is the platform's
  `LazyParseableElement` instead of their PSI class;
- the parser's messages: the keys of `GroovyBundle.properties` it uses (`../main/resources/messages/`), read by a
  `GroovyBundle` the script writes.

Patched by the script: after a keyword that starts an expression (`return`, `else`, `case`, `in`, `assert`, `do`,
`throw`), `/` opens a slashy string; upstream divided. A GroovyDoc comment is one token (`mDOC_COMMENT`).

Not imported: their PSI, stubs (the element types of classes, methods and fields become plain ones), the GroovyDoc
lexer and parser, resolution and type inference. Lite's PSI and resolution are in `src/main/kotlin`. Re-run the script
to update; edit the script, not these files.

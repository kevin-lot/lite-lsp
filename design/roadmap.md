# Roadmap

Only what is not started. Remove an item when its work starts.

## Concepts

A gesture or an object that more than one place codes. Each one gets one type, with its data and its behaviour, and
the copies go away. One pull request for each concept, in this order, with no change of behaviour. The line counts are
estimates. `core` holds the type when no other place is given.

### Tools of the tests

They come first: they make the next refactors safer.

1. **Rename in a project**: the files before, the new name, the files after; rename and compare every file. About 200
   lines less.
   - Type: `ProjectRename`, in the test fixtures.
   - Copies: the `<P>RenameTest` and `<P>InheritanceTest` of each language. Some check only one of the files.
2. **Corpus report**: the files, the errors, the references and the misses; count, print, and check the error rate.
   About 250 lines less.
   - Type: `CorpusReport`, beside `LiteCorpus`. The loop and the choice of the references stay in each module.
   - Copies: the `<P>CorpusTest` of each language, and `ScalaTestCase`, `RsStdlibTest`, `TsAngularTest`, `FmtTest`,
     `ServerlessTest`, `CronTest`, `ScriptsTest`.
3. **Linear time**: a text that grows and the work on it; compare the CPU time of two lengths. About 50 lines less.
   - Type: `LinearTime`, in the test fixtures, from `assertLinearTime` of `MdSecurityTest`.
   - Copies: `FmtTestCase`, `ShSecurityTest`, `RsHighlightingTest`, `RsResolveTest`, `PyParserTest`. A limit in
     milliseconds fails on a busy machine; a ratio does not.

### Code of the plugin

4. **Format declared in one place** (`formats`): the id, the name, the rules, the comment markers and the braces give
   the IDE all its extensions. About 600 lines less.
   - Type: one factory that gets the id of the format from `plugin.xml`. To prove on one format first.
   - Copies: `Registrations.kt` has 150 classes with no code, for 32 formats, and writes each id and name again.
   - Each format keeps its own `Language` class: the platform asks for it.
5. **Type hierarchy**: the supertypes of a type, its members, and the test "overrides"; find the inheritors, the
   nearest overridden member and the overriders. About 150 lines less.
   - Type: `LiteHierarchy`, which exists, gets the three walks and the reference of an override.
   - Copies: `DartInheritance`, `KtInheritance`, `PyInheritance`, `ScalaInheritance`, `TsInheritance`. `RsInheritance`
     shares only the walk to the inheritors.
6. **Written name**: the token, the range of the name in it, and its delimiters (quotes, backticks, `r#`); read the
   name, and write another one. About 200 lines less.
   - Type: `WrittenName`. `LiteReference` accepts it, so a reference can cover a part of a token.
   - Copies of the replacement: `renameLeaf` (`core` and `LuaPsi.kt`), `FmtPsi.kt`, `ShPsi.kt`, `Proto.kt`,
     `MdPsi.kt`, `LuaDoc.kt`, and a false file for each new name in Dart, Groovy, Kotlin, Python, Rust, Scala and
     TypeScript.
   - Copies of `LiteReference`: `LuaReference`, `QmlTypeReference`, and the references of Shell, Protocol Buffers,
     Markdown and `formats`.
7. **Folders above a file**: a file and where the climb stops; the first folder that holds a given file. About 50
   lines less.
   - Type: `FoldersAbove`. Each caller keeps its limit of today: the content root, the project, or a number of levels.
   - Copies: 17, in `LiteProjectScope`, `LuaResolve`, `Proto.kt`, `QmlEnvironment`, `GradleProjects`, `KtCatalog`,
     `TsEnvironment`, `TsModules`, `DartPackages`, `DartLocalizations`, `TomlLinks`, `LogFormat`, `YamlFormat`,
     `HclModules`, `Serverless`, `BrunoFormat`.
8. **Declarations of the project by name**: an index and the declarations of a file; find a name in a scope. About 60
   lines less.
   - Type: `LiteKeysIndex`, which exists, answers with the declarations and not only with the files.
   - Copies: `GroovyResolve`, `ScalaResolve`, `KtIndexes`, `RsIndexes`, `TsResolver`.
9. **Written path**: a path in a source, and what the source omits (an extension, `_`); change its last segment when
   the file gets another name. About 50 lines less.
   - Type: `WrittenPath`. How a path finds its file stays in each language.
   - Copies: `Fmt.kt`, `D2Format`, `TemplateFormats`, `JsonRefs`, `PluginDescriptors`, `MdPsi.kt`, `GroovyPsi.kt`,
     `DartPsi.kt`, `LuaPsi.kt`.
10. **Reachable files**: a file, the files that it includes, and a maximum; give each one once. About 45 lines less.
    - Type: `ReachableFiles`.
    - Copies: `LuaResolve`, `Proto.kt`, `ShPsi.kt`, `D2Format`, `MakeFormat`, `JinjaFormat`.
11. **Word of a use**: a declaration that the code uses under another word (`getName` and `name`, a header and its
    anchor); search for this word. About 60 lines less.
    - Type: `DerivedNameSearcher`.
    - Copies: `DartLocalizationSearcher`, `GroovyStepUsageSearcher`, `KtCatalogSearcher`, `KtJavaPropertySearcher`,
      `MdAnchorSearcher`, `QmlHandlerSearcher`, `AngularSelectorSearcher`.
12. **Embedded code**: a range of a host text and the parts to replace; give the pieces and inject them. About 45
    lines less.
    - Type: `EmbeddedCode`.
    - Copies: `Scripts.kt` with `PackageScripts.kt`, and `TsAngularSyntax.kt` with `TsAngular.kt`.
13. **Words of a language**: the keywords and the operators with their tokens; find the longest operator. About 45
    lines less, and less code in each next parser.
    - Type: `TokenTable`. TypeScript and Scala use only its keywords.
    - Copies: `LuaTokens`, `PyTokens`, `TsTokens`, `ScalaLanguage.kt`.
14. **Libraries of an environment**: the roots that the loaded projects give; attach them to the IDE. About 60 lines
    less.
    - Type: a base of the providers, beside `LiteEnvironments`.
    - Copies: `PyLibraryRootsProvider`, `TsLibraryRootsProvider`, `RsLibraryRootsProvider`, `KtLibraryRootsProvider`.
15. **Gradle version catalog**: the text of `libs.versions.toml`; give its versions and its libraries. As many lines,
    but one reader.
    - Type: `VersionCatalog`, on the `TomlReader` of `formats`, which moves to `core`.
    - Copies: `TomlLinks.kt`, and two readers with regular expressions in `KtCatalog` and `GradleProjects`.
16. **Keys of an ARB file**: the text; give its top-level keys with their ranges. About 35 lines less.
    - Type: `ArbKeys`.
    - Copies: `ArbFormat.kt` and `DartLocalizations.kt`, with the same regular expression and the same walk.

### What stays apart

- The type engines, the scopes and the imports of each language: only `parent.parent` is common, the rules are the
  language.
- The numbers, the comments and the interpolated strings of the lexers: the grammars are different.
- The search of a module (`TsModules`, `LuaResolve`, `PyResolver`, `ModuleTree`): each language has its own order.
- The number of arguments of a call: each language has its own rule for the default and the variable parameters.
- The color keys: the settings of the user save their names.
- `getName`, `setName` and `getTextOffset` of the declarations: repeated, but only the glue that the platform asks
  for.
- The guards against cycles: another form can change the results.

## Parsers

Write the lexer and the parser of the languages that still have an import
([0004](decision/0004-parsers-written-for-lite.md)):

1. Groovy: 2.7 times more imported code than code of Lite.
2. Kotlin: the largest import.
3. Dart, Protocol Buffers, Rust, Shell: a grammar is short. Decide for each one.

## Upstream imports

- Freeze the upstream imports of `tools/upstream.py`.

# Roadmap

Only what is not started. Remove an item when its work starts.

## Concepts

A gesture or an object that more than one place codes. Each one gets one type, with its data and its behaviour, and
the copies go away. One pull request for each concept, in this order, with no change of behaviour. The line counts are
estimates. `core` holds the type when no other place is given.

### Code of the plugin

1. **Word of a use**: a declaration that the code uses under another word (`getName` and `name`, a header and its
   anchor); search for this word. About 60 lines less.
   - Type: `DerivedNameSearcher`.
   - Copies: `DartLocalizationSearcher`, `GroovyStepUsageSearcher`, `KtCatalogSearcher`, `KtJavaPropertySearcher`,
     `MdAnchorSearcher`, `QmlHandlerSearcher`, `AngularSelectorSearcher`.
2. **Embedded code**: a range of a host text and the parts to replace; give the pieces and inject them. About 45
   lines less.
   - Type: `EmbeddedCode`.
   - Copies: `Scripts.kt` with `PackageScripts.kt`, and `TsAngularSyntax.kt` with `TsAngular.kt`.
3. **Words of a language**: the keywords and the operators with their tokens; find the longest operator. About 45
   lines less, and less code in each next parser.
   - Type: `TokenTable`. TypeScript and Scala use only its keywords.
   - Copies: `LuaTokens`, `PyTokens`, `TsTokens`, `ScalaLanguage.kt`.
4. **Libraries of an environment**: the roots that the loaded projects give; attach them to the IDE. About 60 lines
   less.
   - Type: a base of the providers, beside `LiteEnvironments`.
   - Copies: `PyLibraryRootsProvider`, `TsLibraryRootsProvider`, `RsLibraryRootsProvider`, `KtLibraryRootsProvider`.
5. **Gradle version catalog**: the text of `libs.versions.toml`; give its versions and its libraries. As many lines,
   but one reader.
   - Type: `VersionCatalog`, on the `TomlReader` of `formats`, which moves to `core`.
   - Copies: `TomlLinks.kt`, and two readers with regular expressions in `KtCatalog` and `GradleProjects`.
6. **Keys of an ARB file**: the text; give its top-level keys with their ranges. About 35 lines less.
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
- The folders above a file: `generateSequence(file.parent) { it.parent }` is one line. The limit, what the climb looks
  for and what it gives are different in each place.
- The path that a source writes: `renamePath` has the common part. The names that Lua, the JSON pointers and
  Handlebars write have their own rules.
- The files that a file includes: `withIncluded` walks them for Lua, Protocol Buffers, D2 and Make. Shell follows each
  script to its end before the next one, as the shell runs them. The parents of a Jinja template are one chain.
- The declarations that a file gives for a name: each language has its own cache. They share the files,
  `LiteKeysIndex.psiFiles`.
- The references of Shell, Markdown and `formats`: they resolve without the cache of `LiteReference`, and some are soft.
- The guards against cycles: another form can change the results.
- The reference of an override: each language has its own rule for the new name in a rename.

## Parsers

Write the lexer and the parser of the languages that still have an import
([0004](decision/0004-parsers-written-for-lite.md)):

1. Groovy: 2.7 times more imported code than code of Lite.
2. Kotlin: the largest import.
3. Dart, Protocol Buffers, Rust, Shell: a grammar is short. Decide for each one.

## Upstream imports

- Freeze the upstream imports of `tools/upstream.py`.

# Roadmap

Only what is not started. Remove an item when its work starts.

## Parsers

Write the lexer and the parser of the languages that still have an import
([0004](decision/0004-parsers-written-for-lite.md)):

1. Groovy: 2.7 times more imported code than code of Lite.
2. Kotlin: the largest import.
3. Dart, Protocol Buffers, Rust, Shell: a grammar is short. Decide for each one.

## Upstream imports

- Freeze the upstream imports of `tools/upstream.py`.

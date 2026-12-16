# File icons
- Date: 2026-12-16
- Status: accepted

## Context

The Project view gives a place to the icon of a file only when its file type has one. Before
0.49.0, the formats, Protobuf and Cron had no icon, so their names were not aligned with the names
of the other files.

## Feature

Each file type of Lite has an icon:

| File type | Icon |
|---|---|
| A language with its own SVG (Rust, Kotlin, Dart…) | its SVG |
| A format of a kind that IntelliJ knows (YAML, TOML, JSON, CSS, SQL…) | the IntelliJ icon of this kind, `AllIcons.FileTypes.<Kind>` |
| Protobuf | `AllIcons.FileTypes.Idl` |
| Cron | `AllIcons.FileTypes.Config` |
| Any other file type | `AllIcons.FileTypes.Text` |

`FmtIdeTest` checks that each registered file type of Lite has an icon.

## Examples

Good: a new format `Foo` registers `FmtFileType(Foo, AllIcons.FileTypes.Config)`, or
`FmtFileType(Foo)` for the text icon.

Bad: a file type whose `getIcon()` returns `null`. Its name shifts to the left in the Project view.

# 0001. Icons from the platform
- Date: 2026-12-16
- Status: accepted

## Context

About 40 file types of Lite had no icon (see [file icons](../feature/file-icons.md)). Twelve languages
have their own SVG in their module.

## Decision

A file type with no SVG of its own takes an icon of IntelliJ: `AllIcons.FileTypes.<Kind>` when
IntelliJ has an icon for its kind of file, else `AllIcons.FileTypes.Text`. Lite adds no SVG for the
formats.

## Other options

- An SVG for each format: about 40 files to draw or to import, each with its license, for a small
  gain.
- No icon: the names of these files are not aligned in the Project view.

## Consequences

- The icons follow the light and the dark themes, with no work.
- Two formats can have the same icon: CSS, Sass and SCSS, or Handlebars and Mustache.
- A new file type gives an icon, or takes the text icon by default. `getIcon()` never returns
  `null`.

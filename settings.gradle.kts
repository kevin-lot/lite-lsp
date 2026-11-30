rootProject.name = "lite"

// core: language-agnostic infrastructure; one module per language, each depends on core only.
include(
    "core",
    "rust",
    "kotlin",
    "python",
    "typescript",
    "qml",
    "shell",
    "markdown",
    "formats",
    "protobuf",
    "lua",
    "groovy",
    "scala",
    "dart",
    "terminal",
)
// the project's own ktlint rules (a jar for `ktlint --ruleset`), outside the plugin
include("ktlint-rules")

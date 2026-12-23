package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class PubspecTest : FmtTestCase() {
    private val pubspec = """
        name: app
        environment:
          sdk: ^3.5.0
        workspace:
          - packages/shapes
          - "packages/colors"
          - packages/*
        dependencies:
          flutter:
            sdk: flutter
          shapes:
            path: packages/shapes
          colors: { path: packages/colors }
          http: ^1.2.0
        dev_dependencies:
          tools:
            path: './tools' # local
        flutter:
          assets:
            - assets/logo.png
            - assets/icons/
            - path: assets/dev.json
              flavors: [dev]
          fonts:
            - family: Mono
              fonts:
                - asset: fonts/mono.ttf
                  weight: 400
    """

    @Test
    fun `asset file`() = target("assets/logo.png", "- <ref>assets/logo.png")

    @Test
    fun `asset folder`() = target("assets/icons/add.svg", "- <ref>assets/icons/")

    @Test
    fun `asset with flavors`() = target("assets/dev.json", "- path: <ref>assets/dev.json")

    @Test
    fun `font asset`() = target("fonts/mono.ttf", "- asset: <ref>fonts/mono.ttf")

    @Test
    fun `path dependency`() = target("packages/shapes/pubspec.yaml", "path: <ref>packages/shapes")

    @Test
    fun `quoted path with a comment`() = target("tools/pubspec.yaml", "path: '<ref>./tools'")

    @Test
    fun `quoted workspace member`() = target("packages/colors/pubspec.yaml", "- \"<ref>packages/colors\"")

    @Test
    fun `what is no path`() {
        val paths = Fmt
            .links(myFixture.configureByText("pubspec.yaml", pubspec.trimIndent()))
            .paths
            .map { it.path }
        assertEquals(
            listOf(
                "packages/shapes",
                "packages/colors",
                "packages/shapes",
                "./tools",
                "assets/logo.png",
                "assets/icons",
                "assets/dev.json",
                "fonts/mono.ttf",
            ),
            paths,
        )
        assertEmpty(Fmt.links(myFixture.configureByText("other.yaml", pubspec.trimIndent())).paths)
    }

    @Test
    fun `workspace member`() = target("packages/shapes/pubspec.yaml", "- <ref>packages/shapes")

    private fun target(
        file: String,
        marked: String,
    ) = check(TestFile(file, "x"), TestFile("pubspec.yaml", pubspec.replaceFirst(marked.replace("<ref>", ""), marked)))
}

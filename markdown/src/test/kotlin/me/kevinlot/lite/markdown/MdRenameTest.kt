package me.kevinlot.lite.markdown

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class MdRenameTest : MdTestCase() {
    @Test
    fun `rename file encodes the characters that end a destination`() {
        val code = "[a](docs/setup.md#L1) [b](<docs/setup.md>) `docs/setup.md`\n"
        val readme = myFixture.addFileToProject("README.md", code)
        val setup = myFixture.addFileToProject("docs/setup.md", "# Intro\n")
        myFixture.renameElement(setup, "my setup (1).md")
        assertEquals(
            "[a](docs/my%20setup%20%281%29.md#L1) [b](<docs/my setup (1).md>) `docs/my setup (1).md`\n",
            readme.text,
        )
    }

    @Test
    fun `rename file encodes the start of an anchor`() {
        val readme = myFixture.addFileToProject(
            "README.md",
            "[a](setup.md) [b](<setup.md>)\n",
        )
        val setup = myFixture.addFileToProject("setup.md", "# Intro\n")
        myFixture.renameElement(setup, "C#.md")
        assertEquals(
            "[a](C%23.md) [b](<C%23.md>)\n",
            readme.text,
        )
    }

    @Test
    fun `rename file keeps line anchors and missing extensions`() {
        val readme = myFixture.addFileToProject(
            "README.md",
            "[a](docs/setup.md#L1) [b](docs/setup)\n",
        )
        val setup = myFixture.addFileToProject("docs/setup.md", "# Intro\n")
        myFixture.renameElement(setup, "install.md")
        assertEquals(
            "[a](docs/install.md#L1) [b](docs/install)\n",
            readme.text,
        )
    }

    @Test
    fun `rename file keeps the slash of a link from the root`() {
        val guide = myFixture.addFileToProject("docs/guide.md", "[setup](/setup.md)\n")
        val setup = myFixture.addFileToProject("setup.md", "# Intro\n")
        myFixture.renameElement(setup, "install.md")
        assertEquals("[setup](/install.md)\n", guide.text)
    }

    @Test
    fun `rename file updates code spans`() {
        val readme = myFixture.addFileToProject(
            "README.md",
            "See `docs/setup.md` and `setup.md`.\n",
        )
        val setup = myFixture.addFileToProject("docs/setup.md", "# Intro\n")
        myFixture.renameElement(setup, "install.md")
        assertEquals(
            "See `docs/install.md` and `install.md`.\n",
            readme.text,
        )
    }

    @Test
    fun `rename file updates html links`() {
        val readme = myFixture.addFileToProject(
            "README.md",
            "<a href=\"docs/setup.md#intro\"><img src=\"docs/setup.md\"></a>\n",
        )
        val setup = myFixture.addFileToProject("docs/setup.md", "# Intro\n")
        myFixture.renameElement(setup, "install.md")
        assertEquals(
            "<a href=\"docs/install.md#intro\"><img src=\"docs/install.md\"></a>\n",
            readme.text,
        )
    }

    @Test
    fun `rename file updates links`() {
        val readme = myFixture.addFileToProject(
            "README.md",
            "[setup](docs/setup.md#intro) and ![x](docs/setup.md)\n",
        )
        val setup = myFixture.addFileToProject("docs/setup.md", "# Intro\n")
        myFixture.renameElement(setup, "install.md")
        assertEquals(
            "[setup](docs/install.md#intro) and ![x](docs/install.md)\n",
            readme.text,
        )
    }

    @Test
    fun `rename header updates anchors`() {
        val readme = myFixture.addFileToProject(
            "README.md",
            "[go](docs/setup.md#getting-started)\n",
        )
        myFixture.configureByText("setup.md", "")
        val setup = myFixture.addFileToProject(
            "docs/setup.md",
            "# Intro\n## Getting Started\nSee [here](#getting-started).\n",
        )
        myFixture.configureFromExistingVirtualFile(setup.virtualFile)
        myFixture
            .editor
            .caretModel
            .moveToOffset(setup.text.indexOf("Getting"))
        myFixture.renameElementAtCaret("First Steps")
        assertEquals(
            "# Intro\n## First Steps\nSee [here](#first-steps).\n",
            setup.text,
        )
        assertEquals(
            "[go](docs/setup.md#first-steps)\n",
            readme.text,
        )
    }

    @Test
    fun `rename setext header updates anchors and underline`() {
        val readme = myFixture.addFileToProject(
            "README.md",
            "Getting Started\n===\n\nSee [here](#getting-started).\n",
        )
        myFixture.configureFromExistingVirtualFile(readme.virtualFile)
        myFixture
            .editor
            .caretModel
            .moveToOffset(readme.text.indexOf("Getting"))
        myFixture.renameElementAtCaret("First Steps")
        assertEquals(
            "First Steps\n===========\n\nSee [here](#first-steps).\n",
            readme.text,
        )
    }
}

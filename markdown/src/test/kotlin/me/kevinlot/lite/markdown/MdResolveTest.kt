package me.kevinlot.lite.markdown

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.firstOf
import me.kevinlot.lite.core.withExcluded
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Ctrl/Cmd+Click: what each reference resolves to. */
@RunWith(JUnit4::class)
class MdResolveTest : MdTestCase() {
    @Test
    fun `a backslash ending a destination stays inside the text`() {
        assertEquals(
            FoundToken("LINK_DEST", "b\\"),
            tokens("[a](b\\").last(),
        )
        assertEquals(
            FoundToken("LINK_DEST", "b\\"),
            tokens("[a]: b\\").last(),
        )
    }

    @Test
    fun `a file named like the link wins over its markdown twin`() {
        toFile(
            "docs/setup",
            TestFile("docs/setup", "x"),
            TestFile("docs/setup.md", "# Setup"),
            TestFile("README.md", "[x](<ref>docs/setup)"),
        )
    }

    @Test
    fun `a longer fence holds a shorter one`() {
        val file = myFixture.configureByText(
            "a.md",
            "````md\n```sh\nls\n```\n````\n# After\n",
        )
        val block = PsiTreeUtil
            .findChildrenOfType(file, MdCodeBlock::class.java)
            .single()
        assertEquals("md", block.info)
        assertEquals(
            "```sh\nls\n```\n",
            block.codeRanges.joinToString("") { it.substring(block.text) },
        )
        assertEquals(
            listOf("After"),
            PsiTreeUtil.findChildrenOfType(file, MdHeader::class.java).map { it.name },
        )
    }

    @Test
    fun `a very long rule`() {
        val rule = "-".repeat(50_000)
        assertEquals(
            listOf(FoundToken("HR", rule)),
            tokens(rule),
        )
        assertEquals(
            listOf(FoundToken("HR", "* * *")),
            tokens("* * *"),
        )
        assertEquals(
            "LIST_MARKER",
            tokens("- - x").first().type,
        )
    }

    @Test
    fun `click on a line anchor opens the file at that line`() {
        myFixture.addFileToProject("src/Foo.txt", "a\nb\nc\nd\n")
        myFixture.configureByText("a.md", "[x](src/Foo.txt#L<caret>3-L4)")
        myFixture.performEditorAction("GotoDeclaration")
        val editor = FileEditorManager
            .getInstance(project)
            .selectedTextEditor
        assertEquals("Foo.txt", editor?.virtualFile?.name)
        assertEquals(4, editor?.caretModel?.offset)
    }

    @Test
    fun `code block is injected`() {
        val file = myFixture.configureByText("a.md", "Text\n```md\n# Inner\n```\n")
        val block = file.firstOf<MdCodeBlock>()
        val injected = InjectedLanguageManager
            .getInstance(project)
            .getInjectedPsiFiles(block)
        assertEquals(
            "LiteMarkdown",
            injected?.firstOrNull()?.first?.language?.id,
        )
    }

    @Test
    fun `code span naming a symbol has no reference`() {
        noReference(
            TestFile("src/MdLexer.kt", "x"),
            TestFile(
                "README.md",
                "See `<ref>MdLexer` and `a.b()`.",
            ),
        )
    }

    @Test
    fun `code span naming a unique project file`() {
        toFile(
            "src/deep/MdLexer.kt",
            TestFile("src/deep/MdLexer.kt", "x"),
            TestFile("docs/a.md", "See `<ref>MdLexer.kt`."),
        )
    }

    @Test
    fun `code span naming an ambiguous or missing file resolves to nothing`() {
        myFixture.addFileToProject("a/Foo.kt", "x")
        myFixture.addFileToProject("b/Foo.kt", "x")
        val file = myFixture.configureByText(
            "a.md",
            "`Foo.kt` and `Missing.kt` and `no/such.md`",
        )
        val spans = PsiTreeUtil.findChildrenOfType(file, MdCodeSpan::class.java)
        assertEquals(3, spans.size)
        spans.forEach { assertNull(it.text, it.reference?.resolve()) }
    }

    @Test
    fun `code span with a path from the project root`() {
        toFile(
            "tools/upstream.py",
            TestFile("tools/upstream.py", "x"),
            TestFile(
                "docs/deep/a.md",
                "Run ``<ref>tools/upstream.py``.",
            ),
        )
    }

    @Test
    fun `code span with a path relative to the document`() {
        toFile(
            "docs/setup.md",
            TestFile("docs/setup.md", "# Setup"),
            TestFile("README.md", "See `<ref>docs/setup.md`."),
        )
    }

    @Test
    fun `code span with code has no reference`() {
        noReference(TestFile(
            "README.md",
            "See `<ref>val a = b / c`.",
        ))
    }

    @Test
    fun `definition destination`() {
        toFile(
            "docs/index.md",
            TestFile("docs/index.md", "x"),
            TestFile(
                "README.md",
                "[docs]: <ref>docs/index.md",
            ),
        )
    }

    @Test
    fun `encoded path`() {
        toFile(
            "docs/my notes.md",
            TestFile("docs/my notes.md", "x"),
            TestFile(
                "README.md",
                "[n](docs/<ref>my%20notes.md)",
            ),
        )
    }

    @Test
    fun `external html link has no reference`() {
        noReference(TestFile(
            "README.md",
            "<a href=\"<ref>https://example.com/a.md\">x</a>",
        ))
    }

    @Test
    fun `external link has no reference`() {
        noReference(TestFile(
            "README.md",
            "[x](<ref>https://example.com/a.md)",
        ))
    }

    @Test
    fun `fenced code block inside a block quote`() {
        val file = myFixture.configureByText(
            "a.md",
            "> Note\n> ```md\n> # Inner\n>\n> [x](y.md)\n> ```\n> # After\n\n# Last\n",
        )
        val block = PsiTreeUtil
            .findChildrenOfType(file, MdCodeBlock::class.java)
            .single()
        assertEquals("md", block.info)
        assertEquals(
            "# Inner\n\n[x](y.md)\n",
            block.codeRanges.joinToString("") { it.substring(block.text) },
        )
        assertEquals(
            "# Inner\n\n[x](y.md)\n",
            InjectedLanguageManager.getInstance(project).getInjectedPsiFiles(block)?.firstOrNull()?.first?.text,
        )
        assertEquals(
            listOf("After", "Last"),
            PsiTreeUtil.findChildrenOfType(file, MdHeader::class.java).map { it.name },
        )
        assertEmpty(PsiTreeUtil.findChildrenOfType(
            file,
            MdLinkDestination::class.java,
        ))
    }

    @Test
    fun `html image inside a link`() {
        toFile(
            "docs/a.png",
            TestFile("docs/a.png", "x"),
            TestFile(
                "README.md",
                "[<img src=\"<ref>docs/a.png\">](https://example.com)",
            ),
        )
    }

    @Test
    fun `html image source`() {
        toFile(
            "docs/a.png",
            TestFile("docs/a.png", "x"),
            TestFile(
                "README.md",
                "<img src=\"<ref>docs/a.png\" width=\"10\">",
            ),
        )
    }

    @Test
    fun `html link`() {
        toFile(
            "docs/x.md",
            TestFile("docs/x.md", "# X"),
            TestFile(
                "README.md",
                "See <a href='<ref>docs/x.md'>x</a>.",
            ),
        )
    }

    @Test
    fun `html link to a header`() {
        check(
            TestFile("docs/x.md", "# <def>Part"),
            TestFile(
                "README.md",
                "See <a href=\"docs/x.md#<ref>part\">x</a>.",
            ),
        )
    }

    @Test
    fun `image`() {
        toFile(
            "img/logo.svg",
            TestFile("img/logo.svg", "<svg/>"),
            TestFile(
                "README.md",
                "![logo](<ref>img/logo.svg)",
            ),
        )
    }

    @Test
    fun `image inside a link`() {
        toFile(
            "docs/logo.png",
            TestFile("docs/logo.png", "x"),
            TestFile(
                "README.md",
                "[![logo](<ref>docs/logo.png)](https://example.com) text",
            ),
        )
    }

    @Test
    fun `image inside a link keeps the outer destination`() {
        val file = myFixture.configureByText(
            "a.md",
            "[![logo](docs/logo.png) text](other.md)",
        )
        assertEquals(
            listOf("docs/logo.png", "other.md"),
            PsiTreeUtil.findChildrenOfType(file, MdLinkDestination::class.java).map { it.dest },
        )
    }

    @Test
    fun `link from the root in an excluded folder`() {
        myFixture.withExcluded(
            "build",
        ) {
            toFile(
                "docs/setup.md",
                TestFile("docs/setup.md", "# Setup"),
                TestFile(
                    "build/notes.md",
                    "[x](/docs/<ref>setup.md)",
                ),
            )
        }
    }

    @Test
    fun `link text does not wrap over a blank line or into a block`() {
        fun destinations(text: String): List<String> {
            val file = myFixture.configureByText("a.md", text)
            return PsiTreeUtil
                .findChildrenOfType(file, MdLinkDestination::class.java)
                .map { it.dest }
        }
        assertEmpty(destinations(
            "see [the setup\n\nguide](docs/setup.md)",
        ))
        assertEmpty(destinations(
            "see [the setup\n- guide](docs/setup.md)",
        ))
        assertEmpty(destinations(
            "# see [the setup\nguide](docs/setup.md)",
        ))
        assertEquals(
            listOf("b.md"),
            destinations("see [a\nvery\nlong text](b.md)"),
        )
    }

    @Test
    fun `link text wrapped over two lines`() {
        toFile(
            "docs/setup.md",
            TestFile("docs/setup.md", "# Setup"),
            TestFile(
                "README.md",
                "see [the setup\nguide](<ref>docs/setup.md)",
            ),
        )
    }

    @Test
    fun `link to a line`() {
        check(
            TestFile("src/Foo.txt", "a\nb\n<def>c\nd\n"),
            TestFile("README.md", "[x](src/Foo.txt#<ref>L3)"),
        )
    }

    @Test
    fun `link to a line keeps its file reference`() {
        toFile(
            "src/Foo.txt",
            TestFile("src/Foo.txt", "a\nb\n"),
            TestFile("README.md", "[x](<ref>src/Foo.txt#L2)"),
        )
    }

    @Test
    fun `link to a line range`() {
        check(
            TestFile("src/Foo.txt", "a\nb\n<def>c\nd\n"),
            TestFile(
                "README.md",
                "[x](src/Foo.txt#<ref>L3-L4)",
            ),
        )
    }

    @Test
    fun `link to a repeated header`() {
        check(TestFile(
            "README.md",
            "# Setup\ntext\n# <def>Setup\nSee [again](#<ref>setup-1).",
        ))
    }

    @Test
    fun `link to a setext header`() {
        check(TestFile(
            "README.md",
            "<def>Getting Started\n-----\ntext\n\nSee [x](#<ref>getting-started).",
        ))
    }

    @Test
    fun `link to a setext header of other file`() {
        check(
            TestFile(
                "docs/setup.md",
                "Intro\n=====\n\n<def>Build & Run\n---\n",
            ),
            TestFile(
                "README.md",
                "[go](docs/setup.md#<ref>build--run)",
            ),
        )
    }

    @Test
    fun `link to file`() {
        toFile(
            "docs/setup.md",
            TestFile("docs/setup.md", "# Setup"),
            TestFile(
                "README.md",
                "See [setup](<ref>docs/setup.md).",
            ),
        )
    }

    @Test
    fun `link to header of other file`() {
        check(
            TestFile(
                "docs/setup.md",
                "# Intro\n## <def>Getting Started",
            ),
            TestFile(
                "README.md",
                "[go](docs/setup.md#<ref>getting-started)",
            ),
        )
    }

    @Test
    fun `link to header of same file`() {
        check(TestFile(
            "README.md",
            "# Intro\n## <def>Build & Run\nSee [build](#<ref>build--run).",
        ))
    }

    @Test
    fun `link to parent folder file`() {
        toFile(
            "src/main.rs",
            TestFile("src/main.rs", "fn main() {}"),
            TestFile(
                "docs/guide.md",
                "[main](../<ref>src/main.rs)",
            ),
        )
    }

    @Test
    fun `link without the markdown extension`() {
        toFile(
            "docs/setup.md",
            TestFile("docs/setup.md", "# Setup"),
            TestFile("README.md", "[x](<ref>docs/setup)"),
        )
    }

    @Test
    fun `link without the markdown extension to a header`() {
        check(
            TestFile("docs/setup.md", "# <def>Setup"),
            TestFile(
                "README.md",
                "[x](docs/setup#<ref>setup)",
            ),
        )
    }

    @Test
    fun `quoted fence ends with its quote`() {
        val file = myFixture.configureByText("a.md", "> ```sh\n> ls\n\n# After\n")
        assertEquals(
            listOf("After"),
            PsiTreeUtil.findChildrenOfType(file, MdHeader::class.java).map { it.name },
        )
    }

    @Test
    fun `reference link`() {
        check(TestFile(
            "README.md",
            "See [the docs][<ref>docs].\n\n[<def>docs]: docs/index.md",
        ))
    }

    @Test
    fun `setext headers`() {
        val file = myFixture.configureByText(
            "a.md",
            """
                Title
                =====
                text

                ---
                Sub title
                ---
                - item
                ---
                # Atx
                ---
                > quote
                ---
                ```
                code
                ```
                ---
                | a |
                ===
                """
                .trimIndent(),
        )
        val headers = PsiTreeUtil.findChildrenOfType(file, MdHeader::class.java)
        assertEquals(
            listOf("Title", "Sub title", "Atx"),
            headers.map { it.name },
        )
        assertEquals(
            listOf(1, 2, 1),
            headers.map { it.level },
        )
        assertEquals(
            listOf("---", "---", "---", "---", "---"),
            tokens(file.text).filter { it.type == "HR" }.map { it.text },
        )
    }

    @Test
    fun `shortcut reference`() {
        check(TestFile(
            "README.md",
            "See [<ref>Docs].\n\n[<def>docs]: docs/index.md",
        ))
    }

    @Test
    fun `structure`() {
        val file = myFixture.configureByText(
            "a.md",
            """
                ---
                title: x
                ---
                # Title
                Some *emphasis*, **strong**, ~~gone~~, `code`, snake_case_name and 2*3*4.
                - [ ] task with [link](other.md#part) and ![img](logo.png)
                > quote with <https://example.com> and https://example.com/path.
                ```kotlin
                fun main() { println("# not a header") }
                ```
                | a | b |
                |---|---|
                [ref]: https://example.com "Title"
                ## Second
                """
                .trimIndent(),
        )
        assertEquals(
            listOf("Title", "Second"),
            PsiTreeUtil.findChildrenOfType(file, MdHeader::class.java).map { it.name },
        )
        assertEquals(
            1,
            PsiTreeUtil.findChildrenOfType(file, MdCodeBlock::class.java).size,
        )
        assertEquals(
            listOf(
                "other.md#part",
                "logo.png",
                "https://example.com",
            ),
            PsiTreeUtil.findChildrenOfType(file, MdLinkDestination::class.java).map { it.dest },
        )
        assertEquals(
            listOf("ref"),
            PsiTreeUtil.findChildrenOfType(file, MdLinkDefinition::class.java).map { it.name },
        )
    }

    @Test
    fun `unknown code block language is plain`() {
        val file = myFixture.configureByText("a.md", "```nope\nx\n```\n")
        assertNull(InjectedLanguageManager.getInstance(project).getInjectedPsiFiles(file.firstOf<MdCodeBlock>()))
    }

    @Test
    fun `wrapped link text in a quote`() {
        toFile(
            "docs/setup.md",
            TestFile("docs/setup.md", "# Setup"),
            TestFile(
                "README.md",
                "> see [the setup\n> guide](<ref>docs/setup.md)",
            ),
        )
    }

    private fun check(vararg files: TestFile) {
        resolve.check(*files)
    }

    private fun noReference(vararg files: TestFile) {
        resolve.noReference(*files)
    }

    /** <ref> resolves to the file at [path]. */
    private fun toFile(
        path: String,
        vararg files: TestFile,
    ) {
        resolve.toFile(path, *files)
    }
}

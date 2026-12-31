package me.kevinlot.lite.formats

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class D2Test : FmtTestCase() {
    private val library = (
        "classes: {\n  person: {\n    shape: person\n    style: {fill: \"#E10014\"; bold: true}\n  }\n"
        + "  system: {shape: rectangle}\n  sync: {style.stroke-dash: 0}\n  inferred: {style.opacity: 0.6}\n}\n"
    )
    private val page = """
        ...@common/c4
        direction: down
        vars: {
          brand: "#8A0000"
          d2-config: {layout-engine: elk}
        }
        header: "" {
          near: top-center
          title: "Container view" {style: {font-color: ${'$'}{brand}; bold: true}}
        }
        player: "Player\n[Person]" {class: person}
        platform: "Offer platform" {
          api: "API\n[Container]" {class: system; width: 300}
          db: Database {shape: cylinder}
          api -> db: reads {class: [sync; inferred]}
          api -> _.player: notifies
        }
        player -> platform.api: "places a bet"
        platform.db.style.fill: ${'$'}{brand}
        (player -> platform.api)[0].style.stroke: red
        "Kong gateway" -> platform.api
        """
        .trimIndent() + "\n"

    @Test
    fun `class of an imported file`() {
        check(
            TestFile(
                "diagrams/common/c4.d2",
                library.replaceFirst("  person: {", "  <def>person: {"),
            ),
            TestFile(
                "diagrams/page.d2",
                page.replaceFirst(
                    "{class: person}",
                    "{class: <ref>person}",
                ),
            ),
        )
    }

    @Test
    fun `class of the file`() {
        check(TestFile(
            "a.d2",
            "classes: {\n  <def>hot: {style.fill: red}\n}\nx: X {class: <ref>hot}\n",
        ))
    }

    @Test
    fun `class written with dots`() {
        check(TestFile(
            "a.d2",
            "classes.<def>hot.style.fill: red\nx.class: <ref>hot\n",
        ))
    }

    @Test
    fun `coloring`() {
        tokens("page.d2", page).let {
            assertToken(it, Cat.META, "...@common/c4")
            assertToken(it, Cat.KEYWORD, "direction")
            assertToken(it, Cat.KEYWORD, "vars")
            assertToken(it, Cat.KEY, "player")
            assertToken(it, Cat.OPERATOR, "->")
            assertToken(it, Cat.STRING, "\"places a bet\"")
            assertToken(it, Cat.STRING, "reads")
            assertToken(it, Cat.KEYWORD, "class")
            assertToken(it, Cat.NUMBER, "300")
            assertToken(it, Cat.CONSTANT, "true")
            assertToken(it, Cat.KEY, "sync")
            assertToken(it, Cat.STRING, "person")
        }
    }

    @Test
    fun `container of a nested shape`() {
        check(*d2(
            "|platform: \"Offer",
            "player -> ^platform.api: \"places",
        ))
    }

    @Test
    fun `glob and comment declare nothing`() {
        val file = myFixture.configureByText(
            "a.d2",
            "# note: a -> b\n*.style.fill: red\n\"\"\" block: c \"\"\"\nx -> y\n",
        )
        assertEquals(
            listOf("shape:x", "shape:y"),
            Fmt.links(file).decls.map { it.key.value },
        )
    }

    @Test
    fun `import`() {
        check(
            TestFile("diagrams/common/c4.d2", library),
            TestFile(
                "diagrams/page.d2",
                page.replaceFirst("...@common/c4", "...@<ref>common/c4"),
            ),
        )
    }

    @Test
    fun `import through another import`() {
        check(
            TestFile(
                "common/base.d2",
                "classes: {\n  <def>dim: {style.opacity: 0.4}\n}\n",
            ),
            TestFile("common/c4.d2", "...@base\n"),
            TestFile(
                "page.d2",
                "...@common/c4\nx: X {class: <ref>dim}\n",
            ),
        )
    }

    @Test
    fun `imports in a cycle`() {
        check(
            TestFile(
                "base.d2",
                "...@c4\nclasses: {\n  <def>dim: {style.opacity: 0.4}\n}\n",
            ),
            TestFile("c4.d2", "...@base\n"),
            TestFile(
                "page.d2",
                "...@c4\nx: X {class: <ref>dim}\n",
            ),
        )
    }

    @Test
    fun `keywords and labels are not shapes`() {
        val file = myFixture.addFileToProject("diagrams/page.d2", page)
        myFixture.addFileToProject("diagrams/common/c4.d2", library)
        val shapes = Fmt
            .links(file)
            .decls
            .map { it.key.value }
            .filter { it.startsWith("shape:") }
            .map { it.removePrefix("shape:") }
        assertEquals(
            listOf(
                "header",
                "header.title",
                "player",
                "platform",
                "platform.api",
                "platform.db",
                "Kong gateway",
            ),
            shapes,
        )
        assertEquals(
            listOf("var:brand"),
            Fmt.links(file).decls.map { it.key.value }.filter { it.startsWith("var:") },
        )
        val unresolved = PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .flatMap { it.references.toList() }
            .filter { it.resolve() == null }
        assertEmpty(unresolved.map { it.canonicalText })
    }

    @Test
    fun `nested shape`() {
        check(*d2(
            "  |api: \"API",
            "player -> platform.^api: \"places",
        ))
    }

    @Test
    fun `rename class across the import`() {
        myFixture.checkRename(
            "hot",
            "warm",
            TestFile(
                "page.d2",
                "...@lib\nx: X {class: <ref>hot}\ny: Y {class: [<ref>hot; cold]}\n",
            ),
            TestFile(
                "lib.d2",
                "classes: {\n  <caret>hot: {style.fill: red}\n  cold: {style.fill: blue}\n}\n",
            ),
        )
    }

    @Test
    fun `rename imported file`() {
        val library = myFixture.addFileToProject("common/lib.d2", "x: X\n")
        val page = myFixture.addFileToProject(
            "page.d2",
            "...@common/lib\ny: @common/lib.d2\n",
        )
        myFixture.renameElement(library, "kit.d2")
        assertEquals(
            "...@common/kit\ny: @common/kit.d2\n",
            page.text,
        )
    }

    @Test
    fun `rename shape`() {
        myFixture.checkRename(
            "db",
            "store",
            TestFile(
                "a.d2",
                "<ref>db: Database\napi: {\n  cache\n}\napi.cache -> <caret>db\n<ref>db.style.fill: red\n",
            ),
        )
    }

    @Test
    fun `second class of a list`() {
        check(
            TestFile(
                "diagrams/common/c4.d2",
                library.replaceFirst("  inferred: {", "  <def>inferred: {"),
            ),
            TestFile(
                "diagrams/page.d2",
                page.replaceFirst(
                    "[sync; inferred]",
                    "[sync; <ref>inferred]",
                ),
            ),
        )
    }

    @Test
    fun `shape`() {
        check(*d2(
            "|player: \"Player",
            "^player -> platform.api: \"places",
        ))
    }

    @Test
    fun `shape inside its container`() {
        check(*d2(
            "  |api: \"API",
            "  ^api -> db: reads",
        ))
    }

    @Test
    fun `shape of an existing connection`() {
        check(*d2(
            "|player: \"Player",
            "(^player -> platform.api)[0]",
        ))
    }

    @Test
    fun `shape of the parent container`() {
        check(*d2(
            "|player: \"Player",
            "api -> _.^player: notifies",
        ))
    }

    @Test
    fun `shape under a reserved keyword`() {
        check(*d2(
            "  |db: Database",
            "platform.^db.style.fill",
        ))
    }

    @Test
    fun `variable`() {
        check(*d2(
            "  |brand: \"#8A0000\"",
            "platform.db.style.fill: ${'$'}{^brand}",
        ))
    }

    @Test
    fun `variable inside a block`() {
        check(*d2(
            "  |brand: \"#8A0000\"",
            "font-color: ${'$'}{^brand}; bold",
        ))
    }

    private fun d2(
        def: String,
        ref: String,
    ): Array<TestFile> {
        return arrayOf(
            TestFile("diagrams/common/c4.d2", library),
            TestFile("diagrams/page.d2", mark(page, def, ref)),
        )
    }
}

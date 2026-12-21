package me.kevinlot.lite.proto

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class PbRenameTest : PbTestCase() {
    @Test
    fun `import reference covers the path and is not renamed`() {
        val reference = referenceAt("import \"<ref>missing/types.proto\";")
        assertEquals("missing/types.proto", reference.rangeInElement.substring(reference.element.text))
        assertEmpty(reference.multiResolve(false).toList())
        assertSame(reference.element, reference.handleElementRename("other.proto"))
        assertEquals("import \"missing/types.proto\";", myFixture.file.text)
    }

    @Test
    fun `rename extension follows option names`() {
        val use = myFixture.addFileToProject(
            "m.proto",
            "package acme;\nimport \"opts.proto\";\nmessage M { string pwd = 1 [(acme.secret) = true]; }\n",
        )
        myFixture.configureByText(
            "opts.proto",
            "package acme;\nimport \"google/protobuf/descriptor.proto\";\nextend google.protobuf.FieldOptions { optional bool "
            + "sec<caret>ret = 50000; }\n",
        )
        myFixture.renameElementAtCaret("hidden")
        assertEquals("package acme;\nimport \"opts.proto\";\nmessage M { string pwd = 1 [(acme.hidden) = true]; }\n", use.text)
    }

    @Test
    fun `rename message across files`() {
        val api = myFixture.addFileToProject("api.proto", "package p;\nimport \"types.proto\";\nmessage M { p.Id id = 1; Id other = 2; }\n")
        myFixture.configureByText("types.proto", "package p;\nmessage I<caret>d {}\n")
        myFixture.renameElementAtCaret("Identifier")
        myFixture.checkResult("package p;\nmessage Identifier {}\n")
        assertEquals("package p;\nimport \"types.proto\";\nmessage M { p.Identifier id = 1; Identifier other = 2; }\n", api.text)
    }

    @Test
    fun `rename nested message from a qualified use`() {
        myFixture.configureByText(
            "a.proto",
            "message Outer {\n  message Inner {}\n  Inner own = 1;\n}\nmessage M { Outer.In<caret>ner inner = 1; }\n",
        )
        myFixture.renameElementAtCaret("Part")
        myFixture.checkResult("message Outer {\n  message Part {}\n  Part own = 1;\n}\nmessage M { Outer.Part inner = 1; }\n")
    }
}

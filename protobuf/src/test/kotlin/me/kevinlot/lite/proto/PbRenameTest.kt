package me.kevinlot.lite.proto

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class PbRenameTest : PbTestCase() {
    @Test
    fun `import reference covers the path and is not renamed`() {
        val reference = referenceAt("import \"<ref>missing/types.proto\";")
        assertEquals(
            "missing/types.proto",
            reference.rangeInElement.substring(reference.element.text),
        )
        assertEmpty(reference.multiResolve(false).toList())
        assertSame(
            reference.element,
            reference.handleElementRename("other.proto"),
        )
        assertEquals(
            "import \"missing/types.proto\";",
            myFixture.file.text,
        )
    }

    @Test
    fun `rename extension follows option names`() {
        myFixture.checkRename(
            "secret",
            "hidden",
            TestFile(
                "m.proto",
                "package acme;\nimport \"opts.proto\";\nmessage M { string pwd = 1 [(acme.<ref>secret) = true]; }\n",
            ),
            TestFile(
                "opts.proto",
                "package acme;\nimport \"google/protobuf/descriptor.proto\";\n"
                + "extend google.protobuf.FieldOptions { optional bool <caret>secret = 50000; }\n",
            ),
        )
    }

    @Test
    fun `rename message across files`() {
        myFixture.checkRename(
            "Id",
            "Identifier",
            TestFile(
                "api.proto",
                "package p;\nimport \"types.proto\";\nmessage M { p.<ref>Id id = 1; <ref>Id other = 2; }\n",
            ),
            TestFile(
                "types.proto",
                "package p;\nmessage <caret>Id {}\n",
            ),
        )
    }

    @Test
    fun `rename nested message from a qualified use`() {
        myFixture.checkRename(
            "Inner",
            "Part",
            TestFile(
                "a.proto",
                "message Outer {\n  message <ref>Inner {}\n  <ref>Inner own = 1;\n}\nmessage M { Outer.<caret>Inner "
                + "inner = 1; }\n",
            ),
        )
    }
}

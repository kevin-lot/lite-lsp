package me.kevinlot.lite.proto

import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.firstOf
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Find Usages and its scopes. */
@RunWith(JUnit4::class)
class PbFindUsagesTest : PbTestCase() {
    @Test
    fun `find usages honours scope`() {
        val types = myFixture.addFileToProject("types.proto", "message Id {}\n")
        myFixture.addFileToProject(
            "a.proto",
            "import \"types.proto\";\nmessage A { Id id = 1; }\n",
        )
        myFixture.addFileToProject(
            "b.proto",
            "import \"types.proto\";\nmessage B { Id id = 1; repeated Id ids = 2; }\n",
        )
        val id = types.firstOf<PbDefinition>()
        assertEquals(
            3,
            ReferencesSearch.search(
                id,
                GlobalSearchScope.projectScope(project),
            ).findAll().size,
        )
        assertEquals(
            1,
            ReferencesSearch
                .search(
                    id,
                    GlobalSearchScope.filesScope(
                        project,
                        listOf(myFixture.findFileInTempDir("a.proto")),
                    ),
                )
                .findAll()
                .size,
        )
    }

    @Test
    fun `find usages of a nested message`() {
        val file = myFixture.configureByText(
            "a.proto",
            "message Outer {\n  message Inner {}\n  Inner own = 1;\n}\nmessage M {\n  Outer.Inner inner = 1;\n  "
            + "map<string, "
            + "Outer.Inner> named = 2;\n}\n",
        )
        val inner = PsiTreeUtil
            .findChildrenOfType(file, PbDefinition::class.java)
            .single { it.name == "Inner" }
        assertEquals(
            3,
            ReferencesSearch.search(
                inner,
                GlobalSearchScope.projectScope(project),
            ).findAll().size,
        )
    }

    @Test
    fun `find usages of an extension include its option names`() {
        val opts = myFixture.addFileToProject(
            "opts.proto",
            "package acme;\nimport \"google/protobuf/descriptor.proto\";\nextend google.protobuf.FieldOptions { "
            + "optional bool secret = "
            + "50000; }\n",
        )
        myFixture.addFileToProject(
            "m.proto",
            "package acme;\nimport \"opts.proto\";\nmessage M {\n  string pwd = 1 [(acme.secret) = true];\n  string "
            + "pin = 2 [(secret) = "
            + "true];\n}\n",
        )
        val secret = PsiTreeUtil
            .findChildrenOfType(opts, PbDefinition::class.java)
            .single()
        assertEquals(
            2,
            ReferencesSearch.search(
                secret,
                GlobalSearchScope.projectScope(project),
            ).findAll().size,
        )
    }

    @Test
    fun `usage view names each kind`() {
        val provider = PbFindUsagesProvider()
        assertEquals(
            listOf(
                "message",
                "group",
                "field",
                "oneof",
                "field",
                "field",
                "enum",
                "enum value",
                "service",
                "rpc",
            ),
            definitions(sample).map { provider.getType(it) },
        )
        assertEquals(
            "Shape",
            provider.getDescriptiveName(definitions(sample).first()),
        )
        assertFalse(provider.canFindUsagesFor(myFixture.file))
    }
}

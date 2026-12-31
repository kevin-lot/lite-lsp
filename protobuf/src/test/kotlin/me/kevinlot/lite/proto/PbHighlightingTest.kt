package me.kevinlot.lite.proto

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.IdeActions
import me.kevinlot.lite.core.annotated
import me.kevinlot.lite.core.lexed
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors, the file icon and editor helpers (comments, rainbow brackets). */
@RunWith(JUnit4::class)
class PbHighlightingTest : PbTestCase() {
    @Test
    fun `a proto file has the idl icon`() {
        assertSame(AllIcons.FileTypes.Idl, PbFileType.icon)
    }

    @Test
    fun `booleans are colored`() {
        assertEquals(
            "true:KEYWORD false:KEYWORD",
            lexed("true false"),
        )
    }

    @Test
    fun `comment line`() {
        myFixture.configureByText("a.proto", "message <caret>M {}\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("//message M {}\n")
    }

    @Test
    fun `declarations and type names are colored by kind`() {
        assertEquals(
            "Corner:TYPE_DECL int32:KEYWORD x:FIELD form:FIELD string:KEYWORD name:FIELD string:KEYWORD "
            + "int32:KEYWORD tags:FIELD "
            + "Kind:TYPE_DECL KIND_A:ENUM_VALUE Shapes:TYPE_DECL Get:METHOD Shape:TYPE_REF Shape:TYPE_REF",
            annotated(sample).removePrefix("Shape:TYPE_DECL "),
        )
    }

    @Test
    fun `option names are colored`() {
        assertEquals(
            "java_package:OPTION M:TYPE_DECL (acme.audited):OPTION string:KEYWORD name:FIELD deprecated:OPTION",
            annotated(
                "option java_package = \"acme\";\nmessage M {\n  option (acme.audited) = true;\n  string name = 1 "
                + "[deprecated = true];\n"
                + "}",
            ),
        )
    }

    @Test
    fun `tokens are colored`() {
        assertEquals(
            "syntax:KEYWORD \"proto3\":STRING // shapes:LINE_COMMENT /* all of them */:BLOCK_COMMENT "
            + "message:KEYWORD 1:NUMBER 2.5:NUMBER",
            lexed("syntax = \"proto3\"; // shapes\n/* all of them */\nmessage M { Id id = 1 [weight = 2.5]; }"),
        )
    }

    private fun annotated(code: String): String {
        return myFixture.annotated("a.proto", code, "PB_")
    }

    private fun lexed(code: String): String {
        return lexed(PbSyntaxHighlighter(), code, "PB_")
    }
}

package me.kevinlot.lite.proto

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class PbParserTest : PbTestCase() {
    /** A line with no `;` or with an error must not hide the declarations after it. */
    @Test
    fun `an error stays on its line`() {
        val code = """
            syntax = "proto3"
            message A { int32 x = 1 int32 }
            message B {
              int32 broken = { a: 1 }
              string y = 2
              = 3;
              A a = 4;
            }
            enum E { ZERO; ONE = 1; }
            service S { rpc Get(A) returns; rpc Put(A) returns (B); }
            message C {
        """
        assertEquals(
            "A x B broken y a E ZERO ONE S Get Put C",
            definitions(code.trimIndent()).joinToString(" ") { it.name.orEmpty() },
        )
    }

    @Test
    fun `deep blocks and values do not overflow the stack`() {
        assertNotEmpty(definitions(
            "message M { ".repeat(5_000),
        ))
        assertEmpty(definitions(
            "option a = " + "{ b: ".repeat(50_000),
        ))
    }

    @Test
    fun `names may be keywords but not paths`() {
        val validator = PbNamesValidator()
        listOf("message", "Shape_2", "_private").forEach { assertTrue(it, validator.isIdentifier(it, project)) }
        listOf("", "2d", "shapes.Shape", "a-b").forEach { assertFalse(it, validator.isIdentifier(it, project)) }
        assertFalse(validator.isKeyword("message", project))
    }

    @Test
    fun `numbers and names reserved together`() {
        myFixture.parses(
            "a.proto",
            "message M { reserved 1, 5 to 9, \"a\",\n  \"b\"; extensions 100 to max [verification = UNVERIFIED]; }",
        )
    }

    @Test
    fun `parses an edition file`() {
        val file = myFixture.configureByText(
            "a.proto",
            """
                edition = "2023";
                package shapes;
                option features.field_presence = IMPLICIT;
                message Shape {
                  string name = 1 [features.field_presence = EXPLICIT];
                  repeated int32 sides = 2 [features.repeated_field_encoding = EXPANDED];
                }
                """
                .trimIndent(),
        )
        assertNull(PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java)?.let { "${it.errorDescription} at ${it.textOffset}" })
    }

    @Test
    fun `parses proto2 proto3 and editions`() {
        val file = myFixture.configureByText(
            "a.proto",
            """
                syntax = "proto2";
                package demo.v1;
                import public "other.proto";
                option java_package = "com.demo";
                message Outer {
                  option (custom.opt) = { a: 1 b: "x" nested { c: true } };
                  required int64 id = 1 [default = 5, json_name = "ID"];
                  optional group Result = 2 { optional string url = 3; }
                  map<string, Inner> inners = 4;
                  oneof choice { string name = 5; int32 code = 6; }
                  message Inner { repeated .demo.v1.Outer parents = 1; }
                  enum Kind { option allow_alias = true; KIND_A = 0; KIND_B = 1 [deprecated = true]; }
                  reserved 10 to 20, 30;
                  reserved "old";
                  extensions 100 to max;
                }
                extend Outer { optional string tag = 100; }
                service Api {
                  option deprecated = true;
                  rpc Get(Outer) returns (stream Outer.Inner) { option idempotency_level = NO_SIDE_EFFECTS; }
                }
                message message { optional string enum = 1; }
                """
                .trimIndent(),
        )
        assertNull(PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java)?.let { "${it.errorDescription} at ${it.textOffset}" })
    }

    @Test
    fun `parses proto3`() {
        val file = myFixture.configureByText(
            "a.proto",
            """
                syntax = "proto3";
                package shapes.v1;
                import "google/protobuf/timestamp.proto";
                message Shape {
                  optional string name = 1;
                  repeated double sides = 2 [packed = true];
                  google.protobuf.Timestamp drawn_at = 3;
                  reserved 4, 9 to 11;
                  reserved "old_name";
                }
                service Shapes {
                  rpc Watch(stream Shape) returns (stream Shape);
                }
                """
                .trimIndent(),
        )
        assertNull(PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java)?.let { "${it.errorDescription} at ${it.textOffset}" })
    }
}

package me.kevinlot.lite.proto

import com.intellij.psi.util.PsiTreeUtil

/** Ctrl/Cmd+Click: what each reference resolves to. */
class PbResolveTest : PbTestCase() {
    private fun one(code: String) = check("a.proto" to code)

    fun `test field type`() = one("message <def>Id {}\nmessage User { Id <ref>Id = 1; }".replace("Id <ref>Id", "<ref>Id id"))

    fun `test nested type from inside`() = one("message Outer {\n  message <def>Inner {}\n  <ref>Inner inner = 1;\n}")

    fun `test nested type qualified`() = one("message Outer { message <def>Inner {} }\nmessage User { Outer.<ref>Inner inner = 1; }")

    fun `test qualifier segment is the outer message`() {
        one("message <def>Outer { message Inner {} }\nmessage User { <ref>Outer.Inner inner = 1; }")
    }

    fun `test innermost scope wins`() = one("message Id {}\nmessage Outer {\n  message <def>Id {}\n  <ref>Id id = 1;\n}")

    fun `test absolute name`() = one("package p;\nmessage <def>Id {}\nmessage Outer {\n  message Id {}\n  .p.<ref>Id id = 1;\n}")

    fun `test imported package qualified`() = check(
        "common/types.proto" to "package acme.common;\nmessage <def>Id {}",
        "api/svc.proto" to "package acme.api;\nimport \"common/types.proto\";\nmessage User { acme.common.<ref>Id id = 1; }",
    )

    fun `test same name in two packages`() = check(
        "a.proto" to "package a;\nmessage Id {}",
        "b.proto" to "package b;\nmessage <def>Id {}",
        "main.proto" to "package main;\nimport \"a.proto\";\nimport \"b.proto\";\nmessage M { b.<ref>Id id = 1; }",
    )

    fun `test sibling package by partial name`() = check(
        "common.proto" to "package acme.common;\nmessage <def>Id {}",
        "api.proto" to "package acme.api;\nimport \"common.proto\";\nmessage M { common.<ref>Id id = 1; }",
    )

    fun `test package segment`() = check(
        "common.proto" to "package acme.<def>common;\nmessage Id {}",
        "api.proto" to "package acme.api;\nimport \"common.proto\";\nmessage M { acme.<ref>common.Id id = 1; }",
    )

    fun `test map value type`() = one("message <def>Point {}\nmessage M { map<string, <ref>Point> points = 1; }")

    fun `test rpc types`() = one("message <def>Req {}\nmessage Res {}\nservice S { rpc Get(<ref>Req) returns (stream Res); }")

    fun `test extend target`() = one("message <def>Base { extensions 100 to max; }\nextend <ref>Base { optional int32 x = 100; }")

    fun `test custom option`() = check(
        "opts.proto" to
            "package acme;\nimport \"google/protobuf/descriptor.proto\";\nextend google.protobuf.FieldOptions { optional bool <def>secret = 50000; }",
        "m.proto" to "package acme;\nimport \"opts.proto\";\nmessage M { optional string pwd = 1 [(acme.<ref>secret) = true]; }",
    )

    fun `test enum type`() = one("enum <def>Status { A = 0; }\nmessage M { <ref>Status s = 1; }")

    fun `test scalar is not resolved`() {
        myFixture.configureByText("a.proto", "message M { int32 n = 1; }")
        val path = PsiTreeUtil.findChildOfType(myFixture.file, PbSymbolPath::class.java)!!
        assertEmpty(PbResolver.resolve(path))
    }

    fun `test import`() = resolve.toFile(
        "common/types.proto",
        "common/types.proto" to "message Id {}",
        "api/svc.proto" to "import \"<ref>common/types.proto\";",
    )

    fun `test well-known type is bundled`() {
        myFixture.configureByText("a.proto", "import \"google/protobuf/timestamp.proto\";\nmessage M { google.protobuf.Timestamp at = 1; }")
        val path = PsiTreeUtil.findChildrenOfType(myFixture.file, PbSymbolPath::class.java).single { it.parent !is PbSymbolPath }
        assertEquals("Timestamp", (PbResolver.resolve(path).single() as PbDefinition).name)
    }

    fun `test absolute name without a package`() = one("message <def>Id {}\nmessage Outer {\n  message Id {}\n  .<ref>Id id = 1;\n}")

    fun `test cyclic imports end`() = check(
        "a.proto" to "import \"b.proto\";\nmessage <def>A {}",
        "b.proto" to "import \"a.proto\";\nmessage B { <ref>A a = 1; }",
    )

    fun `test enclosing scope two levels up`() = one("message A {\n  message <def>B {\n    message C { <ref>B b = 1; }\n  }\n}")

    fun `test extension declared in a message`() = check(
        "opts.proto" to "package acme;\nimport \"google/protobuf/descriptor.proto\";\n" +
            "message Opts { extend google.protobuf.FieldOptions { optional bool <def>secret = 50000; } }",
        "m.proto" to "package acme;\nimport \"opts.proto\";\nmessage M { optional string pwd = 1 [(acme.Opts.<ref>secret) = true]; }",
    )

    fun `test field named like a package does not hide it`() = check(
        "common.proto" to "package acme.common;\nmessage <def>Id {}",
        "api.proto" to "package acme.api;\nimport \"common.proto\";\nmessage M {\n  string common = 1;\n  common.<ref>Id id = 2;\n}",
    )

    fun `test field named like a type does not hide it`() {
        one("message <def>Status {}\nmessage M {\n  string Status = 1;\n  <ref>Status other = 2;\n}")
    }

    fun `test first scope knowing the first component decides`() {
        val reference = referenceAt("message Outer { message Inner {} }\nmessage M {\n  message Outer {}\n  Outer.<ref>Inner inner = 1;\n}")
        assertEmpty(reference.multiResolve(false).toList())
    }

    fun `test group is a type`() = one(
        "syntax = \"proto2\";\nmessage M {\n  optional group <def>Result = 1 { optional string url = 2; }\n  repeated <ref>Result more = 3;\n}",
    )

    fun `test import public is followed`() = check(
        "types.proto" to "message <def>Id {}",
        "all.proto" to "import public \"types.proto\";",
        "api.proto" to "import \"all.proto\";\nmessage M { <ref>Id id = 1; }",
    )

    fun `test keyword named message`() = one("message <def>message {}\nservice S { rpc Get(<ref>message) returns (message); }")

    fun `test message option`() = one(
        "import \"google/protobuf/descriptor.proto\";\nextend google.protobuf.MessageOptions { optional bool <def>audited = 50001; }\n" +
            "message M { option (<ref>audited) = true; }",
    )

    fun `test oneof field type`() = one("message <def>Id {}\nmessage M { oneof key { <ref>Id id = 1; string name = 2; } }")

    fun `test rpc streamed response type`() {
        one("message Req {}\nmessage <def>Res {}\nservice S { rpc Get(stream Req) returns (stream <ref>Res); }")
    }

    fun `test type of a nested extension`() = one(
        "message Base { extensions 100 to max; }\nmessage <def>Id {}\nmessage M { extend Base { optional <ref>Id id = 100; } }",
    )

    fun `test well-known import`() {
        val target = referenceAt("import \"<ref>google/protobuf/duration.proto\";").multiResolve(false).single().element as PbFile
        assertEquals("duration.proto", target.name)
        assertEquals(
            listOf("Duration"),
            PbResolver.ownSymbols(target).filter { it.kind == Kind.TYPE }.map { it.fullName.substringAfterLast('.') },
        )
    }

    fun `test full names follow protoc`() = assertEquals(
        listOf(
            "shapes.Shape",
            "shapes.Shape.Corner",
            "shapes.Shape.Corner.x",
            "shapes.Shape.form",
            "shapes.Shape.name",
            "shapes.Shape.tags",
            "shapes.Shape.Kind",
            "shapes.Shape.KIND_A",
            "shapes.Shapes",
            "shapes.Shapes.Get",
        ),
        definitions(sample).map { it.fullName },
    )
}

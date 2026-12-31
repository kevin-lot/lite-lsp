package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class MakeTest : FmtTestCase() {
    @Test
    fun `conditional and assignment are not rules`() {
        assertEquals(
            listOf("var:X", "var:Y"),
            declared("ifeq ($(A),b:c)\nX ::= 1\nelse ifeq ($(A),d:e)\nY :::= 2\nendif\n"),
        )
    }

    @Test
    fun `continuation is not a prerequisite`() {
        assertEquals(
            listOf(
                "target:build",
                "target:clean",
                "target:test",
            ),
            referenced(".PHONY: build \\\n  test \\\n  clean\n"),
        )
    }

    @Test
    fun `continued prerequisites`() {
        check(TestFile(
            "Makefile",
            ".PHONY: build \\\n  test \\\n  <ref>clean\nbuild:\n\techo\ntest:\n\techo\n<def>clean:\n\techo\n",
        ))
    }

    @Test
    fun `define body is not a rule`() {
        assertEquals(
            listOf("var:help"),
            declared("define help\nUsage: make build\nendef\n"),
        )
    }

    @Test
    fun `export several names`() {
        check(TestFile(
            "Makefile",
            "<def>A := 1\nB := 2\nexport <ref>A B\n",
        ))
    }

    @Test
    fun `exported assignment is no reference`() {
        assertEquals(
            emptyList<String>(),
            referenced("export A = 1\nexport B ?= 2\n"),
        )
    }

    @Test
    fun `exported target-specific variable`() {
        check(TestFile(
            "Makefile",
            "test: export <def>GOFLAGS = -race\ntest:\n\tgo test $(<ref>GOFLAGS)\n",
        ))
    }

    @Test
    fun `function call is not a prerequisite`() {
        assertEquals(
            listOf("target:main.o", "var:SRCS"),
            referenced("app: $(patsubst %.c,%.o,$(SRCS)) $(wildcard src/*.c) main.o\n"),
        )
    }

    @Test
    fun `function call is not a rule`() {
        assertEquals(
            emptyList<String>(),
            declared("$(info Building: all)\n$(info $(X): y)\n"),
        )
    }

    @Test
    fun `grouped targets`() {
        assertEquals(
            listOf("target:a", "target:b"),
            declared("a b &: c\n\techo\n"),
        )
    }

    @Test
    fun `included file sees the makefiles above it`() {
        check(
            TestFile(
                "Makefile",
                "<def>CC := clang\ninclude mid.mk\n",
            ),
            TestFile("mid.mk", "include low.mk\n"),
            TestFile(
                "low.mk",
                "include Makefile\nall:\n\t$(<ref>CC) main.c\n",
            ),
        )
    }

    @Test
    fun `indented assignment`() {
        check(TestFile(
            "Makefile",
            "ifeq ($(OS),Darwin)\n  <def>CC := clang\nendif\nall:\n\t$(<ref>CC) main.c\n",
        ))
    }

    @Test
    fun `indented define`() {
        check(TestFile(
            "Makefile",
            "ifdef X\n  define <def>greet\n\techo hi\n  endef\nendif\nall:\n\t$(call <ref>greet)\n",
        ))
    }

    @Test
    fun `indented include`() {
        check(
            TestFile("mac.mk", "x = 1"),
            TestFile(
                "Makefile",
                "ifeq (a,b)\n  include <ref>mac.mk\nendif\n",
            ),
        )
    }

    @Test
    fun `indented include shares its variables`() {
        check(
            TestFile("mac.mk", "<def>CC := clang"),
            TestFile(
                "Makefile",
                "ifeq (a,b)\n  include mac.mk\nendif\nall:\n\t$(<ref>CC) main.c\n",
            ),
        )
    }

    @Test
    fun `indented rule`() {
        check(TestFile(
            "Makefile",
            "ifdef X\n  <def>build:\n\techo\nendif\nall: <ref>build\n",
        ))
    }

    @Test
    fun `recipe lines declare nothing`() {
        assertEquals(
            listOf("target:all"),
            declared("all:\n\tCC=gcc make\n\tdocker run \\\n    FOO=bar image\n\tcurl http://x \\\n  y: z\n"),
        )
    }

    @Test
    fun `target with a variable`() {
        check(TestFile(
            "Makefile",
            "$(BUILD_DIR)<def>/app: main.o\n\tcc -o $@ $^\nrun: $(BUILD_DIR)<ref>/app\n\t$<\n",
        ))
    }

    @Test
    fun `target-specific variable`() {
        check(TestFile(
            "Makefile",
            "test: <def>DEBUG := 1\ntest:\n\techo $(<ref>DEBUG)\n",
        ))
    }

    @Test
    fun `unexport several names`() {
        check(TestFile(
            "Makefile",
            "A := 1\n<def>B := 2\nunexport A <ref>B # not for children\n",
        ))
    }

    @Test
    fun `variable inside a target`() {
        check(TestFile(
            "Makefile",
            "<def>BUILD_DIR := out\n$(<ref>BUILD_DIR)/app: main.o\n\tcc\n",
        ))
    }

    private fun declared(text: String): List<String> {
        return links(text)
            .decls
            .map { it.key.value }
            .sorted()
    }

    private fun links(text: String): Links {
        return Fmt.links(myFixture.configureByText("Makefile", text))
    }

    private fun referenced(text: String): List<String> {
        return links(text)
            .refs
            .flatMap { it.keys }
            .map { it.value }
            .sorted()
    }
}

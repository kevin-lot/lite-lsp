package me.kevinlot.lite.shell

import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Ctrl/Cmd+Click: what each reference resolves to. */
@RunWith(JUnit4::class)
class ShResolveTest : ShTestCase() {
    @Test
    fun `a test option is not a command`() {
        myFixture.configureByText(
            "a.sh",
            "[[ ! -S /run/x ]] && [ ! -t 0 ]\n",
        )
        assertNull(myFixture.file.findReferenceAt(myFixture.file.text.indexOf("-S") + 1))
    }

    @Test
    fun `a word of a test declares nothing`() {
        unresolved("test yes = \"x\"\necho \$<ref>yes")
    }

    @Test
    fun `an assignment argument of echo declares nothing`() {
        unresolved("echo ID=\"\$ID\"\necho \$<ref>ID")
    }

    @Test
    fun `arithmetic assignment`() {
        one("a=1\n(( <def>total = a + 2 ))\necho \$<ref>total")
    }

    @Test
    fun `arithmetic assignment to a local`() {
        one("i=0\nf() {\n  local <def>i\n  (( <ref>i = 1 ))\n}")
    }

    @Test
    fun `arithmetic comparison declares nothing`() {
        unresolved("(( n == 1 || n <= 2 || n != 3 ))\necho \$<ref>n")
    }

    @Test
    fun `arithmetic compound assignment`() {
        one("(( <def>sum <<= 2 ))\n(( sum += 1 ))\necho \$<ref>sum")
    }

    @Test
    fun `arithmetic for declares its counter`() {
        one("for ((<def>i=0; i<3; i++)); do echo \"\$<ref>i\"; done")
    }

    @Test
    fun `arithmetic index`() {
        one("<def>i=0\narr[<ref>i+1]=2\necho \"\${arr[i-1]}\"")
    }

    @Test
    fun `arithmetic variable`() {
        one("<def>n=1\necho $(( <ref>n + 1 ))")
    }

    @Test
    fun `braced variable`() {
        one("<def>DIR=/tmp\necho \"\${<ref>DIR:-/var}/x\"")
    }

    @Test
    fun `command after an assignment`() {
        one("<def>run() { :; }\nLANG=C <ref>run")
    }

    @Test
    fun `default assignment`() {
        one(": \"\${<def>LEVEL:=info}\" \"\${OTHER:-x}\"\necho \$<ref>LEVEL")
    }

    @Test
    fun `default assignment after an assignment`() {
        one("<def>LEVEL=debug\n: \"\${<ref>LEVEL=info}\"")
    }

    @Test
    fun `default value declares nothing`() {
        unresolved(": \"\${LEVEL:-info}\"\necho \$<ref>LEVEL")
    }

    @Test
    fun `dot source relative to script`() {
        check(
            TestFile("lib/common.sh", "<def>LOG_LEVEL=info"),
            TestFile(
                "main.sh",
                ". \"$(dirname \"$0\")/lib/common.sh\"\necho \$<ref>LOG_LEVEL",
            ),
        )
    }

    @Test
    fun `environment variable is unresolved`() {
        unresolved("echo \$<ref>HOME")
    }

    @Test
    fun `export`() {
        one("export <def>PATH_EXTRA=/opt\necho \$<ref>PATH_EXTRA")
    }

    @Test
    fun `external command`() {
        unresolved("<ref>grep foo bar")
    }

    @Test
    fun `for variable`() {
        one("for <def>file in *; do echo \"\$<ref>file\"; done")
    }

    @Test
    fun `function call`() {
        one("<def>greet() { echo hi; }\n<ref>greet")
    }

    @Test
    fun `function defined later`() {
        one("main() { <ref>helper; }\n<def>helper() { :; }\nmain")
    }

    @Test
    fun `function in a nested substitution`() {
        one("<def>name() { :; }\nx=$(<ref>name $(readlink /proc/$$/exe))")
    }

    @Test
    fun `function keyword`() {
        one("function <def>build { make; }\nif true; then <ref>build; fi")
    }

    @Test
    fun `function with dash`() {
        one("<def>my-tool() { :; }\nx=$(<ref>my-tool)")
    }

    @Test
    fun `heredoc in parentheses`() {
        one("<def>who=me\n(cat <<EOF &&\nhello \$<ref>who\nEOF\n  echo) | sort")
    }

    @Test
    fun `heredoc of a line with two`() {
        one("<def>who=me\ndiff <<A - <<B\na\nA\nhello \$<ref>who\nB")
    }

    @Test
    fun `heredoc variable`() {
        one("<def>who=me\ncat <<EOF\nhello \$<ref>who\nEOF")
    }

    @Test
    fun `let`() {
        one("let <def>i=1+1\necho \$<ref>i")
    }

    @Test
    fun `local is not global`() {
        one("<def>x=global\nf() { local x=inner; }\necho \$<ref>x")
    }

    @Test
    fun `local variable`() {
        one("x=global\nf() {\n  local <def>x=inner\n  echo \"\$<ref>x\"\n}")
    }

    @Test
    fun `mapfile`() {
        one("mapfile -t <def>lines < f\necho \"\${<ref>lines[0]}\"")
    }

    @Test
    fun `old arithmetic`() {
        one("<def>x=1\narr=(1 2)\necho \$[ <ref>x + arr[1] ] \"\$[x * (2 + 1)]\" done")
    }

    @Test
    fun `printf -v`() {
        one("printf -v <def>stamp '%s' now\necho \$<ref>stamp")
    }

    @Test
    fun `printf arguments declare nothing`() {
        unresolved("printf '%s' now\necho \$<ref>now")
    }

    @Test
    fun `quoted heredoc expands nothing`() {
        myFixture.configureByText(
            "a.sh",
            "who=me\ncat <<\\EOF\nhello \$who\nEOF\ncat <<'X'\n\$who\nX\n",
        )
        assertNull(myFixture.file.findReferenceAt(myFixture.file.text.indexOf("\$who") + 1))
        assertNull(myFixture.file.findReferenceAt(myFixture.file.text.lastIndexOf("\$who") + 1))
    }

    @Test
    fun `read after an assignment`() {
        one("IFS=, read -r <def>first rest < f\necho \"\$<ref>first\"")
    }

    @Test
    fun `read after an empty assignment`() {
        one("f() {\n  local <def>line\n  while IFS= read -r <ref>line; do :; done < f\n}")
    }

    @Test
    fun `read variable`() {
        one("while read -r <def>line; do echo \"\$<ref>line\"; done < f")
    }

    @Test
    fun `readarray skips option values`() {
        one("readarray -n 2 -t <def>rows < f\necho \"\${<ref>rows[@]}\"")
    }

    @Test
    fun `reassignment points to the first assignment`() {
        one("<def>COUNT=0\nfor f in *; do <ref>COUNT=1; done")
    }

    @Test
    fun `scripts sourcing each other`() {
        check(
            TestFile(
                "lib.sh",
                "source ./main.sh\n<def>helper() { :; }",
            ),
            TestFile(
                "main.sh",
                "source ./lib.sh\nsource ./lib.sh\n<ref>helper\nmissing",
            ),
        )
    }

    @Test
    fun `source after an expansion without quotes`() {
        check(
            TestFile("lib.sh", "<def>LEVEL=info"),
            TestFile(
                "main.sh",
                "source \$DIR/lib.sh\necho \$<ref>LEVEL",
            ),
        )
    }

    @Test
    fun `source path navigates`() {
        resolve.toFile(
            "lib.sh",
            TestFile("lib.sh", "x=1"),
            TestFile("main.sh", "source <ref>lib.sh"),
        )
    }

    @Test
    fun `sourced function`() {
        check(
            TestFile("lib.sh", "<def>helper() { :; }"),
            TestFile(
                "main.sh",
                "source ./lib.sh\n<ref>helper",
            ),
        )
    }

    @Test
    fun `variable`() {
        one("<def>NAME=world\necho \"hello \$<ref>NAME\"")
    }

    @Test
    fun `variable of a script that a sourced script sources`() {
        check(
            TestFile("base.sh", "<def>LEVEL=info"),
            TestFile("lib.sh", "source ./base.sh"),
            TestFile(
                "main.sh",
                "source ./lib.sh\necho \$<ref>LEVEL",
            ),
        )
    }

    private fun unresolved(code: String) {
        resolve.none(TestFile("main.sh", code))
    }
}

package me.kevinlot.lite.shell

/** Ctrl/Cmd+Click: what each reference resolves to. */
class ShResolveTest : ShTestCase() {
    private fun unresolved(code: String) = resolve.none("main.sh" to code)

    fun `test function call`() = one("<def>greet() { echo hi; }\n<ref>greet")

    fun `test function keyword`() = one("function <def>build { make; }\nif true; then <ref>build; fi")

    fun `test function with dash`() = one("<def>my-tool() { :; }\nx=$(<ref>my-tool)")

    fun `test function in a nested substitution`() = one("<def>name() { :; }\nx=$(<ref>name $(readlink /proc/$$/exe))")

    fun `test function defined later`() = one("main() { <ref>helper; }\n<def>helper() { :; }\nmain")

    fun `test external command`() = unresolved("<ref>grep foo bar")

    fun `test variable`() = one("<def>NAME=world\necho \"hello \$<ref>NAME\"")

    fun `test braced variable`() = one("<def>DIR=/tmp\necho \"\${<ref>DIR:-/var}/x\"")

    fun `test arithmetic variable`() = one("<def>n=1\necho $(( <ref>n + 1 ))")

    fun `test local variable`() = one("x=global\nf() {\n  local <def>x=inner\n  echo \"\$<ref>x\"\n}")

    fun `test local is not global`() = one("<def>x=global\nf() { local x=inner; }\necho \$<ref>x")

    fun `test for variable`() = one("for <def>file in *; do echo \"\$<ref>file\"; done")

    fun `test read variable`() = one("while read -r <def>line; do echo \"\$<ref>line\"; done < f")

    fun `test read after an assignment`() = one("IFS=, read -r <def>first rest < f\necho \"\$<ref>first\"")

    fun `test read after an empty assignment`() = one("f() {\n  local <def>line\n  while IFS= read -r <ref>line; do :; done < f\n}")

    fun `test quoted heredoc expands nothing`() {
        myFixture.configureByText("a.sh", "who=me\ncat <<\\EOF\nhello \$who\nEOF\ncat <<'X'\n\$who\nX\n")
        assertNull(myFixture.file.findReferenceAt(myFixture.file.text.indexOf("\$who") + 1))
        assertNull(myFixture.file.findReferenceAt(myFixture.file.text.lastIndexOf("\$who") + 1))
    }

    fun `test a test option is not a command`() {
        myFixture.configureByText("a.sh", "[[ ! -S /run/x ]] && [ ! -t 0 ]\n")
        assertNull(myFixture.file.findReferenceAt(myFixture.file.text.indexOf("-S") + 1))
    }

    fun `test an assignment argument of echo declares nothing`() = unresolved("echo ID=\"\$ID\"\necho \$<ref>ID")

    fun `test command after an assignment`() = one("<def>run() { :; }\nLANG=C <ref>run")

    fun `test export`() = one("export <def>PATH_EXTRA=/opt\necho \$<ref>PATH_EXTRA")

    fun `test heredoc variable`() = one("<def>who=me\ncat <<EOF\nhello \$<ref>who\nEOF")

    fun `test reassignment points to the first assignment`() = one("<def>COUNT=0\nfor f in *; do <ref>COUNT=1; done")

    fun `test environment variable is unresolved`() = unresolved("echo \$<ref>HOME")

    fun `test arithmetic for declares its counter`() = one("for ((<def>i=0; i<3; i++)); do echo \"\$<ref>i\"; done")

    fun `test arithmetic assignment`() = one("a=1\n(( <def>total = a + 2 ))\necho \$<ref>total")

    fun `test arithmetic compound assignment`() = one("(( <def>sum <<= 2 ))\n(( sum += 1 ))\necho \$<ref>sum")

    fun `test arithmetic comparison declares nothing`() = unresolved("(( n == 1 || n <= 2 || n != 3 ))\necho \$<ref>n")

    fun `test arithmetic assignment to a local`() = one("i=0\nf() {\n  local <def>i\n  (( <ref>i = 1 ))\n}")

    fun `test let`() = one("let <def>i=1+1\necho \$<ref>i")

    fun `test mapfile`() = one("mapfile -t <def>lines < f\necho \"\${<ref>lines[0]}\"")

    fun `test readarray skips option values`() = one("readarray -n 2 -t <def>rows < f\necho \"\${<ref>rows[@]}\"")

    fun `test printf -v`() = one("printf -v <def>stamp '%s' now\necho \$<ref>stamp")

    fun `test printf arguments declare nothing`() = unresolved("printf '%s' now\necho \$<ref>now")

    fun `test default assignment`() = one(": \"\${<def>LEVEL:=info}\" \"\${OTHER:-x}\"\necho \$<ref>LEVEL")

    fun `test default assignment after an assignment`() = one("<def>LEVEL=debug\n: \"\${<ref>LEVEL=info}\"")

    fun `test default value declares nothing`() = unresolved(": \"\${LEVEL:-info}\"\necho \$<ref>LEVEL")

    fun `test old arithmetic`() = one("<def>x=1\narr=(1 2)\necho \$[ <ref>x + arr[1] ] \"\$[x * (2 + 1)]\" done")

    fun `test sourced function`() = check("lib.sh" to "<def>helper() { :; }", "main.sh" to "source ./lib.sh\n<ref>helper")

    fun `test dot source relative to script`() = check(
        "lib/common.sh" to "<def>LOG_LEVEL=info",
        "main.sh" to ". \"$(dirname \"$0\")/lib/common.sh\"\necho \$<ref>LOG_LEVEL",
    )

    fun `test scripts sourcing each other`() = check(
        "lib.sh" to "source ./main.sh\n<def>helper() { :; }",
        "main.sh" to "source ./lib.sh\nsource ./lib.sh\n<ref>helper\nmissing",
    )

    fun `test source path navigates`() = resolve.toFile("lib.sh", "lib.sh" to "x=1", "main.sh" to "source <ref>lib.sh")
}

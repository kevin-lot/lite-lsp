package me.kevinlot.lite.shell

import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class ShParserTest : ShTestCase() {
    @Test
    fun `a dollar string in an expansion pattern`() {
        parses("local s=\${1//\$'\\e'\\[+([0-9;])m/}\ns=\${s//\$'\\xef'/}\n")
    }

    /** The editor re-lexes from the nearest token whose state is 0: the tokens must come out the same. */
    @Test
    fun `a line continuation ends a keyword`() {
        parses("if [ -z \"\$x\" ]; then\\\n\techo empty;\\\nfi\nfor f in a b; do\\\n  echo \$f;\\\ndone\n")
    }

    @Test
    fun `a pattern is one word`() {
        parses(
            "[[ \$x = [nN0]* && \$y =~ ^([a-z]+)[(]$ ]]\nfor f in [0-9]* {a,b}; do rm a[1]; done\nshopt -s x; ls "
            + "!(*.o) +([0-9])\n",
        )
    }

    @Test
    fun `a word may hold any non-ASCII character`() {
        parses("icon=🚨\n(( n < 90 )) && icon=🔥\necho \"\$icon\" é\n")
    }

    /** Each line is an error, and hides nothing of the next command. */
    @Test
    fun `an error stays in its command`() {
        listOf(
            "if a; b; fi",
            "for ; do a; done",
            "f() ;",
            "a | ;",
            "a >",
            "[ a",
            "case x a) b;; esac",
            "a)",
            "fi",
            "}",
        ).forEach { code ->
            val file = myFixture.configureByText("a.sh", "$code\nlast() { :; }\n")
            assertTrue(code, PsiTreeUtil.hasErrorElements(file))
            assertEquals(
                code,
                "last",
                PsiTreeUtil.findChildrenOfType(file, ShFunction::class.java).lastOrNull()?.name,
            )
        }
    }

    @Test
    fun `deep brackets do not overflow the stack`() {
        listOf(
            "$(",
            "\"$(",
            "{ ",
            "( ",
            "((",
            "[[ ",
            "\${a:-",
            "if ",
            "a() ",
            "case a in b) ",
            "x=(",
            "$[",
            "<(",
            "time ",
        ).forEach { open ->
            val file = myFixture.configureByText("a.sh", open.repeat(5_000))
            assertEquals(
                open,
                5_000 * open.length,
                file.textLength,
            )
        }
    }

    @Test
    fun `glob qualifiers of zsh`() {
        parses("for f in *.zsh(N) ~/x(.Om[1]); do a; done\nx=(*.zsh(N) ((a) b) c)\nls a(N)\nf( ) { :; }\n")
    }

    @Test
    fun `keywords on their own lines`() {
        parses("case x\n  in\n  a) b;;\nesac\nfor f\nin a b\ndo c\ndone\nfor f do g; done\n")
    }

    @Test
    fun `parses shell`() {
        parses(
            """
        #!/usr/bin/env bash
        set -euo pipefail
        readonly DIR="$(cd "$(dirname "${'$'}{BASH_SOURCE[0]}")" && pwd)"
        arr=(one "two three" ${'$'}'four\n')
        declare -A map=([a]=1 [b]=2)
        usage() { echo "usage: ${'$'}0 [-v]" >&2; exit 1; }
        function log { printf '%s\n' "$*"; }
        while getopts "vh" opt; do
          case "${'$'}opt" in
            v) VERBOSE=1 ;;
            h|*) usage ;;
          esac
        done
        if [[ -n "${'$'}{VERBOSE:-}" && ${'$'}# -gt 0 ]]; then log "verbose"; elif [ -f x ]; then :; else true; fi
        for f in *.txt; do wc -l < "${'$'}f" | tee -a out.log 2>&1; done
        for ((i = 0; i < 3; i++)); do (( n += i )); done
        x=${'$'}(( n * 2 + ${'$'}{#arr[@]} ))
        cat <<-EOF > "${'$'}DIR/conf"
        	name=${'$'}x
        	date=${'$'}(date)
        	EOF
        cat <<'RAW'
        ${'$'}not ${'$'}(expanded)
        RAW
        diff <(sort a) <(sort b) || echo `whoami`
        { echo a; echo b; } | sort
        lines=("${'$'}{(f)output}")
        echo done fi then
        coproc NAME { cat; }
        time { sleep 1; } 2>/dev/null
        time -p { sleep 1; }
        time -p sleep 1
        (cat <<'EOF' && echo) | sort
        it's "raw
        EOF
        A=1 B=2 [ -n x ] && ! grep ^ID= ~/x || exit
        select f in a b; do break; done
        while read -r x; do :; done < <(ls) > out
        until false; do let i+=1 "j = 2"; done &
    """,
        )
    }
}

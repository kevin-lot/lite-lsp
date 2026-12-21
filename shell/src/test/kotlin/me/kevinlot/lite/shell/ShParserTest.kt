package me.kevinlot.lite.shell

import me.kevinlot.lite.core.parses
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class ShParserTest : ShTestCase() {
    @Test
    fun `a dollar string in an expansion pattern`() = parses("local s=\${1//\$'\\e'\\[+([0-9;])m/}\ns=\${s//\$'\\xef'/}\n")

    /** The editor re-lexes from the nearest token whose state is 0: the tokens must come out the same. */
    @Test
    fun `a line continuation ends a keyword`() {
        parses("if [ -z \"\$x\" ]; then\\\n\techo empty;\\\nfi\nfor f in a b; do\\\n  echo \$f;\\\ndone\n")
    }

    @Test
    fun `a word may hold any non-ASCII character`() = parses("icon=🚨\n(( n < 90 )) && icon=🔥\necho \"\$icon\" é\n")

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
    """,
        )
    }
}

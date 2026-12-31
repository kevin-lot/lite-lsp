package me.kevinlot.lite.formats

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class ScriptsTest : FmtTestCase() {
    private val d = "$"

    private val workflow = """
        on: push
        jobs:
          build:
            runs-on: ubuntu-latest
            steps:
              - id: tag
                run: |
                  version=$(git describe)
                  if [ "$d{{ inputs.dry-run }}" == 'true' ]; then
                    echo "dry $d{version}"
                  fi
                  cat <<EOF >> "${d}GITHUB_OUTPUT"
                  value=${d}version
                  EOF
              - run: echo "one line"
              - shell: python
                run: |
                  print("not shell: $(")
        """
        .trimIndent()

    @Test
    fun `a block under another key is not shell`() {
        assertNull(injected(
            "description: |\n  echo hello\n",
            "echo",
        ))
    }

    @Test
    fun `a conditional indented with a tab is make's`() {
        assertNull(script(
            "Makefile",
            "\tifneq ($d(A), )\n\tARGS := x\n\tendif\nall:\n\techo x\n",
            "ifneq",
        ))
    }

    @Test
    fun `a continued recipe line keeps the blanks after its tab`() {
        val text = "check:\n\t@if [ \"$d{dir}\" = \"\" ]; then\\\n\t\techo empty;\\\n\tfi\n"
        assertEquals(
            "if [ \"$d{dir}\" = \"\" ]; then\\\n\techo empty;\\\nfi",
            script("Makefile", text, "echo empty"),
        )
        clean("Makefile", text)
    }

    @Test
    fun `a file of tasks names each task by its table`() {
        assertEquals(
            "cargo build",
            script(
                "tasks.toml",
                "[build]\nrun = \"cargo build\"\n",
                "cargo",
            ),
        )
    }

    @Test
    fun `a run block is shell, without its indentation nor its expressions`() {
        val script = injected(workflow, "git describe") ?: error("no shell in the run block")
        assertEquals("LiteShell", script.language.id)
        assertEquals(
            "version=$(git describe)\nif [ \"__name__\" == 'true' ]; then\n  echo \"dry $d{version}\"\nfi\ncat "
            + "<<EOF >> "
            + "\"${d}GITHUB_OUTPUT\"\nvalue=${d}version\nEOF",
            script.text,
        )
        assertEmpty(PsiTreeUtil.findChildrenOfType(
            script,
            PsiErrorElement::class.java,
        ))
    }

    @Test
    fun `a script made only of an expression is no shell`() {
        val text = "on: push\njobs:\n  a:\n    steps:\n      - run: $d{{ inputs.command }}\n"
        val file = myFixture.configureByText("ci.yml", text)
        val injected = PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .flatMap { InjectedLanguageManager.getInstance(project).getInjectedPsiFiles(it).orEmpty() }
        assertEmpty(injected)
    }

    @Test
    fun `a script with expressions side by side, and alone on a line`() {
        val text = (
            "jobs:\n  a:\n    steps:\n      - run: |\n          $d{{ a }}$d{{ b }} x\n          $d{{ c }}\n         "
            + " echo end\n"
        )
        assertEquals(
            "__name____name__ x\n__name__\necho end",
            injected(text, "echo end")?.text,
        )
    }

    @Test
    fun `a step with another shell is left as text`() {
        assertNull(injected(workflow, "print("))
    }

    @Test
    fun `a tab after a continued assignment is no recipe`() {
        assertNull(script(
            "Makefile",
            "SRC = a.c \\\n\tb.c\nall:\n\techo x\n",
            "b.c",
        ))
    }

    @Test
    fun `a variable of the script leads to its assignment`() {
        myFixture.configureByText(
            "ci.yml",
            workflow.replace(
                "echo \"dry $d{version}\"",
                "echo \"dry $d{ver<caret>sion}\"",
            ),
        )
        val target = myFixture.elementAtCaret
        assertEquals("LiteShell", target.language.id)
        assertTrue(
            target.text,
            target.text.startsWith("version"),
        )
    }

    /**
     * LITE_FMT_CORPUS=<dir:dir>: the shell scripts held by other formats, per kind of file, and those the shell parser
     * reports an error in.
     */
    @Test
    fun `corpus`() {
        val dirs = LiteCorpus.dirs("LITE_FMT_CORPUS", testRootDisposable) ?: return
        val manager = InjectedLanguageManager.getInstance(project)
        val skipped = setOf(
            "node_modules",
            ".git",
            "target",
            "build",
            "dist",
            ".terraform",
            ".terragrunt-cache",
            ".venv",
        )
        val wanted = Regex("""(?i).*\.(?:ya?ml|toml|mk|just|dockerfile)|Dockerfile.*|Containerfile|Makefile|justfile""")
        val scripts = dirs
            .flatMap { d ->
                d
                    .walkTopDown()
                    .onEnter { it.name !in skipped }
                    .filter { it.isFile && it.length() < 1_000_000 && wanted.matches(it.name) }
            }
            .mapIndexedNotNull { index, file ->
                // copied into the test project; the bundled Docker plugin takes the name `Dockerfile` in tests,
                // `Containerfile` is ours alone
                val name = "Containerfile".takeIf { file.name.startsWith("Dockerfile") } ?: file.name
                myFixture.addFileToProject("corpus/$index/$name", file.readText()) as? FmtFile
            }
            .flatMap { file ->
                PsiTreeUtil
                    .findChildrenOfType(file, FmtWord::class.java)
                    .filter { Scripts.code(it).pieces.isNotEmpty() }
            }
            .mapNotNull { word -> manager.getInjectedPsiFiles(word)?.firstOrNull()?.first as? PsiFile }
        val broken = scripts.mapNotNull { script ->
            PsiTreeUtil
                .findChildOfType(script, PsiErrorElement::class.java)
                ?.let { script to it }
        }
        println(
            "script corpus: "
            + "${scripts.groupingBy { manager.getTopLevelFile(it).name.substringAfterLast('.') }.eachCount()}, "
            + "${broken.size} with a shell syntax error",
        )
        broken
            .groupingBy { (_, error) ->
                (
                    "${error.errorDescription} at '${error.text.take(30)}' <- "
                    + "${manager.getTopLevelFile(error).name}: "
                    + "${error.parent.text.take(60).replace('\n', ' ')}"
                )
            }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(20)
            .forEach { println("  ${it.value} x ${it.key}") }
    }

    @Test
    fun `dockerfile argument is still the dockerfile's`() {
        check(TestFile(
            "Containerfile",
            "FROM node\nARG <def>VERSION=1\nRUN echo \"$d<ref>VERSION\"\n",
        ))
    }

    @Test
    fun `dockerfile run, with flags and continued lines`() {
        val text = (
            "FROM node\nARG VERSION=1\nRUN --mount=type=cache,target=/root/.npm npm ci && \\\n"
            + "    # a comment in the middle\n    echo \"${d}VERSION ${d}HOME\"\nCMD [\"node\", \"x.js\"]\nENTRYPOINT "
            + "exec node x.js\n"
        )
        assertEquals(
            "npm ci && \\\n    # a comment in the middle\n    echo \"${d}__name__ ${d}HOME\"",
            script("Containerfile", text, "npm ci"),
        )
        assertEquals(
            "exec node x.js",
            script("Containerfile", text, "exec node"),
        )
        assertNull(script(
            "Containerfile",
            text,
            "\"node\"",
        ))
        clean("Containerfile", text)
    }

    @Test
    fun `expressions of a script still lead to the workflow`() {
        check(TestFile(
            "ci.yml",
            (
                "on:\n  workflow_dispatch:\n    inputs:\n      <def>dry-run:\n        type: boolean\njobs:\n  a:\n  "
                + "  steps:\n      "
                + "- "
                + "run: |\n          echo \"$d{{ inputs.<ref>dry-run }}\"\n"
            ),
        ))
    }

    @Test
    fun `just interpolation is still just's`() {
        check(TestFile(
            "justfile",
            "<def>version := '1'\nrelease:\n    git tag v{{ <ref>version }}\n",
        ))
    }

    @Test
    fun `just recipe lines and interpolations`() {
        val text = (
            "version := '1'\nbuild target='x':\n    @echo {{target}}\n    cargo build --release\n\ntest:\n    cargo "
            + "test\n"
        )
        assertEquals(
            "echo __name__\ncargo build --release",
            script("justfile", text, "cargo build"),
        )
        assertEquals(
            "cargo test",
            script("justfile", text, "cargo test"),
        )
        clean("justfile", text)
    }

    @Test
    fun `just shebang recipe`() {
        val bash = "run:\n    #!/usr/bin/env bash\n    set -euo pipefail\n    if true; then\n      echo ok\n    fi\n"
        assertEquals(
            "set -euo pipefail\nif true; then\n  echo ok\nfi",
            script("justfile", bash, "set -euo"),
        )
        clean("justfile", bash)
        assertNull(script(
            "justfile",
            "run:\n    #!/usr/bin/env python3\n    print('x')\n",
            "print",
        ))
    }

    @Test
    fun `makefile recipe without its tab, prefixes and make variables`() {
        val text = (
            "CC := gcc\nall: main.o\n\t@echo building\n\t-$d(CC) -o app main.o && \\\n\t  echo ${d}${d}HOME\n\n"
            + "clean:\n\trm -f app\n"
        )
        assertEquals(
            "echo building\n$d(__name__) -o app main.o && \\\n  echo ${d}HOME",
            script("Makefile", text, "echo building"),
        )
        assertEquals(
            "rm -f app",
            script("Makefile", text, "rm -f"),
        )
        clean("Makefile", text)
    }

    @Test
    fun `makefile variable in a recipe is still make's`() {
        check(TestFile(
            "Makefile",
            "<def>CC := gcc\nall:\n\t$d(<ref>CC) -o app\n",
        ))
    }

    @Test
    fun `mise task scripts`() {
        val text = (
            "[tools]\nnode = \"22\"\nrun = \"not a task\"\n\n[tasks.build]\ndescription = \"build\"\nrun = \"\"\"\n"
            + "set -e\ncargo build {{arg(name=\"profile\")}}\n\"\"\"\n\n[tasks.lint]\nrun = ['cargo fmt --check', "
            + "'cargo clippy']\n"
        )
        assertEquals(
            "set -e\ncargo build __name__\n",
            script("mise.toml", text, "cargo build"),
        )
        assertEquals(
            "cargo clippy",
            script("mise.toml", text, "cargo clippy"),
        )
        assertNull(script("mise.toml", text, "not a task"))
        assertNull(script("mise.toml", text, "build\"\n"))
        clean("mise.toml", text)
    }

    @Test
    fun `nothing is reported in the workflow`() {
        myFixture.configureByText("ci.yml", workflow)
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    @Test
    fun `other toml files are left alone`() {
        assertNull(script(
            "Cargo.toml",
            "[package]\nrun = \"echo x\"\n",
            "echo",
        ))
    }

    private fun clean(
        name: String,
        text: String,
    ) {
        myFixture.configureByText(name, text)
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    private fun injected(
        text: String,
        at: String,
    ): PsiFile? {
        val file = myFixture.configureByText("ci.yml", text)
        val element = InjectedLanguageManager
            .getInstance(project)
            .findInjectedElementAt(file, text.indexOf(at))
            ?: return null
        return element.containingFile
    }

    private fun script(
        name: String,
        text: String,
        at: String,
    ): String? {
        val file = myFixture.configureByText(name, text)
        return InjectedLanguageManager
            .getInstance(project)
            .findInjectedElementAt(file, text.indexOf(at))
            ?.containingFile
            ?.text
    }
}

package me.kevinlot.lite.formats

import com.intellij.testFramework.PsiTestUtil
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.core.psiOf
import me.kevinlot.lite.core.targetsAt
import me.kevinlot.lite.core.tempFile
import me.kevinlot.lite.core.withFileAbove
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class GithubActionsTest : FmtTestCase() {
    private val d = "$"

    private val workflow = """
        name: release
        on:
          workflow_call:
            inputs:
              environment:
                type: string
            secrets:
              token:
                required: true
            outputs:
              version:
                value: $d{{ jobs.build.outputs.version }}
          workflow_dispatch:
            inputs:
              dry-run:
                type: boolean
        env:
          REGION: eu-west-1
        jobs:
          build:
            runs-on: ubuntu-latest
            env:
              TARGET: lambda
            outputs:
              version: $d{{ steps.tag.outputs.value }}
            strategy:
              matrix:
                node: [20, 22]
            steps:
              - id: tag
                env:
                  LOCAL: 1
                run: |
                  echo "value=1.2.3" >> "${d}GITHUB_OUTPUT"
                  echo "$d{{ env.LOCAL }} $d{{ matrix.node }}"
              - name: show
                if: steps.tag.outputs.value != '' && inputs.dry-run
                run: echo "$d{{ env.TARGET }} $d{{ env.REGION }} $d{{ inputs.environment }} $d{{ secrets.token }}"
          deploy:
            needs: [build]
            if: needs.build.result == 'success'
            uses: ./.github/workflows/_deploy.yml
            with:
              version: $d{{ needs.build.outputs.version }}
            secrets:
              key: $d{{ secrets.token }}
          notify:
            needs:
              - build
              - deploy # last
            runs-on: ubuntu-latest
            steps:
              - uses: ./.github/actions/say
                with:
                  text: $d{{ needs.deploy.outputs.url }}
        """
        .trimIndent()

    private val deploy = """
        on:
          workflow_call:
            inputs:
              version:
                type: string
            secrets:
              key:
                required: true
            outputs:
              url:
                value: $d{{ jobs.run.outputs.url }}
        jobs:
          run:
            runs-on: ubuntu-latest
            outputs:
              url: x
            steps:
              - run: echo
        """
        .trimIndent()

    private val action = (
        "inputs:\n  text:\n    required: true\nruns:\n  using: composite\n  steps:\n    - id: one\n"
        + "      run: echo \"$d{{ inputs.text }}\"\n      shell: bash\n"
    )

    @Test
    fun `a yaml file that is not a workflow has no such links`() {
        myFixture.configureByText(
            "values.yml",
            "steps:\n  - id: a\nmessage: $d{{ steps.a.outputs.x }}\n",
        )
        assertEmpty(Fmt.links(myFixture.file).refs)
    }

    @Test
    fun `job env`() {
        link("|TARGET: lambda", "env.^TARGET }}")
    }

    @Test
    fun `job output`() {
        link(
            "    outputs:\n      |version: $d{{ steps",
            "needs.build.outputs.^version }}",
        )
    }

    @Test
    fun `jobs context of a called workflow`() {
        link(
            "    outputs:\n      |version: $d{{ steps",
            "jobs.build.outputs.^version",
        )
    }

    @Test
    fun `matrix key`() {
        link("|node: [20, 22]", "matrix.^node }}")
    }

    @Test
    fun `needs in a condition`() {
        link(
            "  |build:\n    runs-on",
            "if: needs.^build.result",
        )
    }

    @Test
    fun `needs items to the job`() {
        link(
            "  |deploy:\n    needs",
            "- ^deploy # last",
        )
    }

    @Test
    fun `needs list to the job`() {
        link(
            "  |build:\n    runs-on",
            "needs: [^build]",
        )
    }

    @Test
    fun `output of a job that calls a workflow`() {
        link(
            "      |url:\n        value",
            "needs.deploy.outputs.^url",
            defIn = "deploy",
        )
    }

    @Test
    fun `rename a job renames needs and expressions`() {
        myFixture.checkRename(
            "build",
            "compile",
            TestFile(
                "ci.yml",
                "on: push\njobs:\n  <caret>build:\n    runs-on: x\n  test:\n    needs: <ref>build\n"
                + "    if: needs.<ref>build.result == 'success'\n    runs-on: $d{{ needs.<ref>build.outputs.os }}\n",
            ),
        )
    }

    @Test
    fun `secret`() {
        link(
            "      |token:",
            "$d{{ secrets.^token }}\"",
        )
    }

    @Test
    fun `secrets key to the secret of the called workflow`() {
        link(
            "      |key:\n        required",
            "    secrets:\n      ^key:",
            defIn = "deploy",
        )
    }

    @Test
    fun `step env wins inside its step`() {
        link("|LOCAL: 1", "env.^LOCAL }}")
    }

    @Test
    fun `step id`() {
        link(
            "- id: |tag",
            "$d{{ steps.^tag.outputs.value }}",
        )
    }

    @Test
    fun `step in a condition without braces`() {
        link("- id: |tag", "if: steps.^tag.outputs")
    }

    @Test
    fun `step output written by the script`() {
        link(
            "echo \"|value=1.2.3\"",
            "steps.tag.outputs.^value }}",
        )
    }

    @Test
    fun `uses leads to nothing above the open folder`() {
        val workflow = "jobs:\n  say:\n    steps:\n      - uses: ./.github/actions/say\n"
        myFixture.withFileAbove(
            TestFile(".github/actions/say/action.yml", action),
        ) { myFixture.withFileAbove(
            TestFile(".github/workflows/ci.yml", workflow),
        ) {
            val above = myFixture
                .tempFile("")
                .parent
            val file = above.findFileByRelativePath(".github/workflows/ci.yml") ?: error("no workflow")
            val offset = workflow.indexOf("actions/say")
            assertEquals(
                1,
                targetsAt(project.psiOf(file), offset).size,
            )
            PsiTestUtil.addContentRoot(module, file.parent)
            try {
                assertEmpty(targetsAt(project.psiOf(file), offset))
            } finally {
                PsiTestUtil.removeContentEntry(module, file.parent)
            }
        } }
    }

    @Test
    fun `uses leads to the action file`() {
        check(
            TestFile(".github/actions/say/action.yml", action),
            TestFile(
                ".github/workflows/release.yml",
                workflow.replaceFirst(
                    "uses: ./.github/actions/say",
                    "uses: ./.github/<ref>actions/say",
                ),
            ),
        )
    }

    @Test
    fun `uses leads to the workflow file`() {
        check(
            TestFile(".github/workflows/_deploy.yml", deploy),
            TestFile(
                ".github/workflows/release.yml",
                workflow.replaceFirst(
                    "uses: ./.github/workflows/_deploy.yml",
                    "uses: ./.github/<ref>workflows/_deploy.yml",
                ),
            ),
        )
    }

    @Test
    fun `with key to the input of a local action`() {
        link(
            "  |text:\n    required",
            "        with:\n          ^text:",
            defIn = "action",
        )
    }

    @Test
    fun `with key to the input of the called workflow`() {
        link(
            "      |version:\n        type",
            "    with:\n      ^version:",
            defIn = "deploy",
        )
    }

    @Test
    fun `workflow env`() {
        link("|REGION: eu-west-1", "env.^REGION }}")
    }

    @Test
    fun `workflow_call input`() {
        link(
            "      |environment:",
            "inputs.^environment }}",
        )
    }

    @Test
    fun `workflow_dispatch input in a condition`() {
        link("      |dry-run:", "&& inputs.^dry-run")
    }

    private fun link(
        def: String,
        ref: String,
        defIn: String = "main",
    ) {
        val files = mapOf(
            "main" to ".github/workflows/release.yml",
            "deploy" to ".github/workflows/_deploy.yml",
            "action" to ".github/actions/say/action.yml",
        )
        val texts = mapOf(
            "main" to workflow,
            "deploy" to deploy,
            "action" to action,
        )
        val marked = texts.mapValues { (name, text) ->
            val withRef = text.takeIf { name != "main" } ?: markRef(text, ref)
            withRef.takeIf { name != defIn } ?: markDef(withRef, def)
        }
        check(*files.map { (name, path) -> TestFile(path, marked.getValue(name)) }.toTypedArray())
    }
}

package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * The `<ref>` and `<def>` markers of the resolve tests: a wrong target must fail. Real files of a format give the
 * references.
 */
@RunWith(JUnit4::class)
class MarkedResolveTest : FmtTestCase() {
    private val main = TestFile(
        "main.tf",
        "module \"net\" {\n  source = \"<ref>./modules/net\"\n}\n",
    )
    private val module = TestFile(
        "modules/net/main.tf",
        "variable \"cidr\" {}\n",
    )

    @Test
    fun `a definition at another name fails`() {
        fails { resolve.check(variables(
            "variable \"<def>region\" {}\nvariable \"zone\" {}\n",
        )) }
    }

    @Test
    fun `a definition at the name passes`() {
        resolve.check(variables(
            "variable \"region\" {}\nvariable \"<def>zone\" {}\n",
        ))
    }

    @Test
    fun `a folder above the target fails`() {
        fails { resolve.toFolder("modules", main, module) }
    }

    @Test
    fun `a second target fails`() {
        fails(
            "[main.tf:9 \"zone\", main.tf:28 \"zone\"]",
        ) { resolve.check(variables(
            "variable \"<def>zone\" {}\nvariable \"zone\" {}\n",
        )) }
    }

    @Test
    fun `a target where none is expected fails`() {
        fails { resolve.none(variables("variable \"zone\" {}\n")) }
    }

    @Test
    fun `another folder with the same end of name fails`() {
        fails { resolve.toFolder("et", main, module) }
    }

    @Test
    fun `no reference fails`() {
        fails { resolve.none(TestFile("main.tf", "# <ref>zone\n")) }
    }

    @Test
    fun `the folder of the target passes`() {
        resolve.toFolder("modules/net", main, module)
    }

    private fun variables(declarations: String): TestFile {
        return TestFile(
            "main.tf",
            "${declarations}output \"x\" {\n  value = var.<ref>zone\n}\n",
        )
    }
}

package me.kevinlot.lite.formats

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class BrunoTest : FmtTestCase() {
    private val request = """
        get {
          url: {{host}}/users?token={{token}}&key={{api.key}}&secret={{process.env.API_KEY}}
        }

        vars:pre-request {
          "api.key": 12
          cert: '''
            host: not-a-variable
          '''
          host: example.com
        }

        vars:post-response {
          @token: res.body.token
        }
        """
        .trimIndent() + "\n"

    @Test
    fun `a request far below its collection`() {
        check(
            TestFile("api/.env", "<def>API_KEY=secret\n"),
            TestFile("api/bruno.json", "{}"),
            TestFile(
                "api/a/b/c/d/e/f/g/h/i/list.bru",
                request.replaceFirst(
                    "process.env.API_KEY",
                    "process.env.<ref>API_KEY",
                ),
            ),
        )
    }

    @Test
    fun `a setter bruno does not have declares nothing`() {
        assertEmpty(targets(
            script("setGlobalVar"),
            "{{token}}",
        ))
    }

    @Test
    fun `global environment variable set by a script`() {
        check(TestFile(
            "api/users.bru",
            mark(
                script("setGlobalEnvVar"),
                "setGlobalEnvVar(\"|token\"",
                "{{^token}}",
            ),
        ))
    }

    @Test
    fun `line of a multi-line value is not a variable`() {
        val found = targets(request, "{{host}}")
        assertEquals(
            listOf(request.indexOf("host: example.com")),
            found.map { it.textOffset },
        )
    }

    @Test
    fun `local variable`() {
        check(TestFile(
            "api/users.bru",
            mark(
                request,
                "@|token: res",
                "token={{^token}}",
            ),
        ))
    }

    @Test
    fun `process environment variable`() {
        check(
            TestFile(
                "api/.env",
                "OTHER=1\n<def>API_KEY=secret\n",
            ),
            TestFile("api/bruno.json", "{}"),
            TestFile(
                "api/users/list.bru",
                request.replaceFirst(
                    "process.env.API_KEY",
                    "process.env.<ref>API_KEY",
                ),
            ),
        )
    }

    @Test
    fun `process environment variable without a dotenv file`() {
        assertEmpty(targets(
            request,
            "{{process.env.API_KEY}}",
        ))
    }

    @Test
    fun `quoted key`() {
        check(TestFile(
            "api/users.bru",
            mark(
                request,
                "\"|api.key\": 12",
                "key={{^api.key}}",
            ),
        ))
    }

    @Test
    fun `quoted key is colored as a key`() {
        assertToken(
            tokens(
                "users.bru",
                "headers {\n  \"my key\": 1\n}\n",
            ),
            Cat.KEY,
            "\"my key\"",
        )
    }

    @Test
    fun `variable set for the collection by a script`() {
        check(TestFile(
            "api/users.bru",
            mark(
                script("setCollectionVar"),
                "setCollectionVar(\"|token\"",
                "{{^token}}",
            ),
        ))
    }

    private fun script(setter: String): String {
        return (
            "get {\n  url: https://example.com/{{token}}\n}\n\nscript:post-response {\n  bru.$setter(\"token\", "
            + "res.body.token);\n}\n"
        )
    }

    private fun targets(
        text: String,
        word: String,
    ): List<PsiElement> {
        val file = myFixture.addFileToProject("api/users.bru", text)
        return PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .first { it.text == word }
            .references
            .flatMap { reference ->
                (reference as PsiPolyVariantReference)
                    .multiResolve(false)
                    .mapNotNull { it.element }
            }
    }
}

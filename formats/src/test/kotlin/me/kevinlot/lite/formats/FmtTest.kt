package me.kevinlot.lite.formats

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.CorpusReport
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.formats.template.Handlebars
import me.kevinlot.lite.formats.template.HtmlInjector
import me.kevinlot.lite.formats.template.Jinja
import me.kevinlot.lite.formats.template.JinjaLexer
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class FmtTest : FmtTestCase() {
    private val oas3 = """
        openapi: 3.1.0
        paths:
          /pets/{id}:
            get:
              responses:
                '200':
                  content:
                    application/json:
                      schema:
                        ${'$'}ref: '#/components/schemas/<ref>Pet'
        components:
          schemas:
            <def>Pet:
              type: object
    """

    private val terragruntUnit = (
        "terraform {\n  source = \"\${get_parent_terragrunt_dir()}/../stacks//api\"\n}\n"
        + "include \"root\" {\n  path   = find_in_parent_folders(\"root.hcl\")\n  expose = true\n}\n"
    )

    private val flex = (
        "package x;\n%%\n%class L\n%state STRING, COMMENT // lexing modes\n%xstate RAW\nDIGIT = [0-9]\n"
        + "NUMBER = {DIGIT}+ (\".\" {DIGIT}+)?\nSTRING = \\\" [^\\\"]* \\\"\n%%\n"
        + "<YYINITIAL> {NUMBER} { return T.NUMBER; }\n<YYINITIAL> \"/*\" { yybegin(COMMENT); return T.STRING; }\n"
        + "<STRING, RAW> {STRING} { "
        + "push(RAW); }\n// {DIGIT} COMMENT\n"
    )

    private val feature = """
        Feature: Offers
          Background:
            Given the server is running

          # Given a comment
          @smoke
          Scenario: Ongoing offer
            Given API missions V2 returns "filled" fixture for user
            When the offer tool has been called
            Then I have 3 cucumbers and 2.5 apples

          Scenario Outline: Eating
            Given there are <start> cucumbers
            When I eat <eat> cucumbers
            Then I should have <left> cucumber

            Examples:
              | start | eat | left |
              | 12    | 5   | 7    |

          Scenario Outline: Other
            Given there are <start> cucumbers
            Examples:
              | start |
              | 1     |
        """
        .trimIndent() + "\n"

    private val workflow = """
        <# Deploys one environment. #>
        <% set runner = r.get('runner', 'l') %>
        <% macro deploy_with(envname, wait=false) %>
        <% set lines = ['environment: ' ~ envname] %>
        <% for line in lines|sort %>
              << line >>
        <% endfor %>
        <% endmacro %>
        name: Release
        on: push
        jobs:
          deploy:
            runs-on: << runner >>
            if: ${'$'}{{ github.ref == 'refs/heads/master' }}
            with:
        << deploy_with('prod') >>
        <% for img in imgs %>
              << img.input >>: ${'$'}{{ needs.build.outputs.image }}
        <% endfor %>
        <% set runner = 'xl' %>
        <% include "parts/_footer.yml.j2" %>
        """
        .trimIndent() + "\n"

    private val request = (
        "meta {\n  name: missions\n  seq: 2\n}\n\nget {\n"
        + "  url: {{url}}/api/users/{{user}}/missions?page={{page}}\n  auth: none\n}\n\nheaders {\n  X-Token: "
        + "{{token}}\n  ~X-Debug: 1\n"
        + "}\n\nvars:pre-request {\n  page: 1\n}\n\nscript:post-response {\n  bru.setVar(\"token\", res.body.token);\n"
        + "}\n"
    )

    private val owners = (
        "# Owners\n*           @acme/platform-team\n/deploy/    @acme/sre ops@example.com\n"
        + "src/main.rs @alice # entry point\n*.sql       @betclicgroup/dba\n/docs/guide.md @bob\n"
    )

    private val helpers = (
        "package common\n\nimport future.keywords.if\n\nin_department(name) if {\n"
        + "\tinput.user.department == name\n}\n\nhas_role(role) if {\n\tsome r in input.user.roles\n\tr == role\n}\n"
    )

    private val policy = """
        package care.qualifiers

        import data.common
        import data.care.access as acl
        import future.keywords.if

        default is_admin := false

        # is_admin: a comment
        is_admin if {
        	common.in_department("CARE")
        	level := acl.levels[input.user.id]
        	level > 2
        }

        is_admin if {
        	data.common.has_role("ADMIN")
        }

        allowed contains user if {
        	some user, level in data.care.access.levels
        	is_admin
        	level >= minimum("is_admin")
        }

        minimum(kind) := 3 if {
        	kind == "strict"
        }
        """
        .trimIndent()
        .replace("    ", "\t") + "\n"

    private val access = "package care.access\n\nlevels := {\"alice\": 3}\n"

    @Test
    fun `a hocon file added later is seen`() {
        val app = myFixture.addFileToProject(
            "application.conf",
            "workers = \${db.size}\n",
        )
        val reference = {
            PsiTreeUtil
                .findChildrenOfType(app, FmtWord::class.java)
                .flatMap { it.references.toList() }
                .last()
        }
        assertNull(reference().resolve())
        myFixture.addFileToProject("conf/reference.conf", "db.size = 1\n")
        assertNotNull(reference().resolve())
    }

    @Test
    fun `a renamed file renames the patterns that name it`() {
        val main = myFixture.addFileToProject("src/main.rs", "fn main() {}\n")
        val ignored = myFixture.addFileToProject(".gitignore", "/src/main.rs\n")
        val owners = myFixture.addFileToProject(
            "CODEOWNERS",
            "/src/main.rs @acme/core\n",
        )
        myFixture.renameElement(main, "app.rs")
        assertEquals("/src/app.rs\n", ignored.text)
        assertEquals("/src/app.rs @acme/core\n", owners.text)
    }

    @Test
    fun `a string of very many escapes does not overflow the regex stack`() {
        val escapes = "\\n".repeat(20_000)
        assertToken(
            tokens("a.json5", "{ k: \"$escapes\" }\n"),
            Cat.STRING,
            "\"$escapes\"",
        )
        assertToken(
            tokens(
                "main.tf",
                "locals {\n  a = \"$escapes\"\n}\n",
            ),
            Cat.STRING,
            "\"$escapes\"",
        )
        assertToken(
            tokens(".gitignore", "$escapes\n"),
            Cat.KEY,
            escapes,
        )
    }

    @Test
    fun `a stylesheet added later is seen`() {
        val app = myFixture.addFileToProject("app.css", "a { color: var(--brand); }")
        val reference = {
            PsiTreeUtil
                .findChildrenOfType(app, FmtWord::class.java)
                .flatMap { it.references.toList() }
                .single()
        }
        assertNull(reference().resolve())
        myFixture.addFileToProject("vars.css", ":root { --brand: #333; }")
        assertNotNull(reference().resolve())
    }

    @Test
    fun `a very long name does not overflow the regex stack of a linker`() {
        val long = "x".repeat(40_000)
        val keys = Fmt.links(myFixture.configureByText(
            "a.yml",
            "\"$long\": 1\n'q$long': 2\nx:\n  \$ref: $long\n",
        ))
        assertEquals(
            listOf(
                "key:/$long",
                "key:/q$long",
                "key:/x",
                "key:/x/\$ref",
            ),
            keys.decls.map { it.key.value },
        )
        assertEquals(
            listOf("ref:$long"),
            keys.refs.flatMap { it.keys }.map { it.value },
        )
        val recipes = Fmt.links(myFixture.configureByText(
            "justfile",
            "v := \"$long\"\nbuild target=\"$long\": (lint \"$long\")\n    echo\n",
        ))
        assertEquals(
            listOf(
                "var:v",
                "recipe:build",
                "param:build:target",
            ),
            recipes.decls.map { it.key.value },
        )
        assertEquals(
            1,
            Fmt.links(myFixture.configureByText(".gitignore", "$long\n")).paths.size,
        )
    }

    @Test
    fun `a very long string does not overflow the regex stack`() {
        val long = "x".repeat(40_000)
        assertToken(
            tokens("a.yml", "key: \"$long\"\n"),
            Cat.STRING,
            "\"$long\"",
        )
        assertToken(
            tokens(
                "main.tf",
                "locals {\n  a = \"$long\"\n}\n",
            ),
            Cat.STRING,
            "\"$long\"",
        )
        assertToken(
            tokens("a.fish", "set a '$long'\n"),
            Cat.STRING,
            "'$long'",
        )
        assertToken(
            tokens("a.json5", "{ k: '$long' }\n"),
            Cat.STRING,
            "'$long'",
        )
        assertToken(
            tokens("b.yml", "key: '$long'\n"),
            Cat.STRING,
            "'$long'",
        )
        assertToken(
            tokens("api.yaml", "x:\n  \$ref: $long\n"),
            Cat.STRING,
            long,
        )
        assertToken(
            tokens("q.sql", "SELECT '$long';\n"),
            Cat.STRING,
            "'$long'",
        )
        assertToken(
            tokens(".gitignore", "$long\n"),
            Cat.KEY,
            long,
        )
    }

    @Test
    fun `any conf file is hocon`() {
        check(TestFile(
            "config.conf",
            "aws {\n  <def>region = \"eu-west-1\"\n}\nendpoint = \${aws.<ref>region}\n",
        ))
    }

    @Test
    fun `bruno coloring`() {
        tokens("missions.bru", request).let {
            assertToken(it, Cat.KEYWORD, "meta")
            assertToken(it, Cat.KEYWORD, "vars:pre-request")
            assertToken(it, Cat.KEY, "url")
            assertToken(it, Cat.VARIABLE, "{{user}}")
            assertToken(it, Cat.KEY, "~X-Debug")
            assertToken(it, Cat.STRING, "\"token\"")
            assertToken(it, Cat.NUMBER, "2")
        }
    }

    @Test
    fun `bruno secret variable`() {
        check(
            TestFile(
                "api/environments/prod.bru",
                "vars {\n  url: https://example.com\n}\nvars:secret [\n  <def>user\n]\n",
            ),
            TestFile(
                "api/collection.bru",
                "meta {\n  name: api\n}\n",
            ),
            TestFile(
                "api/missions.bru",
                request.replaceFirst("{{user}}", "{{<ref>user}}"),
            ),
        )
    }

    @Test
    fun `bruno variable of an environment`() {
        check(
            TestFile(
                "api/environments/dev.bru",
                "vars {\n  <def>url: https://dev.example.com\n  user: 12\n}\n",
            ),
            TestFile("api/bruno.json", "{}"),
            TestFile(
                "api/offers/missions.bru",
                request.replaceFirst("{{url}}", "{{<ref>url}}"),
            ),
        )
    }

    @Test
    fun `bruno variable of another collection is not seen`() {
        myFixture.addFileToProject(
            "other/environments/dev.bru",
            "vars {\n  url: https://other.example.com\n}\n",
        )
        myFixture.addFileToProject("other/bruno.json", "{}")
        myFixture.addFileToProject("api/bruno.json", "{}")
        val file = myFixture.addFileToProject("api/missions.bru", request)
        val word = PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .first { it.text == "{{url}}" }
        assertEmpty(word.references.mapNotNull { it.resolve() })
    }

    @Test
    fun `bruno variable of the folder`() {
        check(
            TestFile(
                "api/offers/folder.bru",
                "vars:pre-request {\n  <def>user: 42\n}\n",
            ),
            TestFile("api/bruno.json", "{}"),
            TestFile(
                "api/offers/missions.bru",
                request.replaceFirst("{{user}}", "{{<ref>user}}"),
            ),
        )
    }

    @Test
    fun `bruno variable of the request`() {
        check(TestFile(
            "api/missions.bru",
            mark(request, "  |page: 1", "page={{^page}}"),
        ))
    }

    @Test
    fun `bruno variable set by a script`() {
        check(TestFile(
            "api/missions.bru",
            mark(
                request,
                "setVar(\"|token\"",
                "X-Token: {{^token}}",
            ),
        ))
    }

    @Test
    fun `codeowners coloring`() {
        tokens("CODEOWNERS", owners).let {
            assertToken(it, Cat.COMMENT, "# Owners")
            assertToken(it, Cat.KEY, "/deploy/")
            assertToken(it, Cat.KEY, "*.sql")
            assertToken(it, Cat.META, "@acme/sre")
            assertToken(it, Cat.STRING, "ops@example.com")
            assertToken(it, Cat.META, "@alice")
            assertToken(it, Cat.COMMENT, "# entry point")
        }
    }

    @Test
    fun `codeowners file`() {
        check(
            TestFile("src/main.rs", "fn main() {}"),
            TestFile(
                "CODEOWNERS",
                owners.replaceFirst("src/main.rs", "<ref>src/main.rs"),
            ),
        )
    }

    @Test
    fun `codeowners folder`() {
        resolve.toFolder(
            "deploy",
            TestFile("deploy/live/main.tf", ""),
            TestFile(
                "CODEOWNERS",
                owners.replaceFirst("/deploy/", "/<ref>deploy/"),
            ),
        )
    }

    @Test
    fun `codeowners globs are not paths`() {
        val file = myFixture.configureByText("CODEOWNERS", owners)
        assertEquals(
            listOf("deploy", "src/main.rs", "docs/guide.md"),
            Fmt.links(file).paths.map { it.path.value },
        )
    }

    @Test
    fun `codeowners in the github folder`() {
        check(
            TestFile("docs/guide.md", "# Guide"),
            TestFile(
                ".github/CODEOWNERS",
                owners.replaceFirst("/docs/guide.md", "/<ref>docs/guide.md"),
            ),
        )
    }

    /** LITE_FMT_CORPUS=<dir:dir>: every file of a format lexes (contiguous tokens) and links without error. */
    // A regex that overflows the stack names no file: the catch adds it
    @Suppress("hardening:catch_only_exception")
    @Test
    fun `corpus`() {
        val dirs = LiteCorpus.dirs("LITE_FMT_CORPUS", testRootDisposable) ?: return
        val report = CorpusReport("fmt corpus")
        for (d in dirs) {
            for (f in
                d
                    .walkTopDown()
                    .onEnter { it.name !in setOf(
                        "node_modules",
                        ".git",
                        "target",
                        "build",
                        ".gradle",
                        ".dart_tool",
                    ) }
                    .filter { it.isFile && it.length() < 2_000_000 }) {
                val vf = LocalFileSystem
                    .getInstance()
                    .refreshAndFindFileByIoFile(f)
                    ?: continue
                val psi = psiManager.findFile(vf) as? FmtFile ?: continue
                val lexer = psi
                    .format
                    .lexer()
                val links = try {
                    lexer.start(psi.text)
                    var last = 0
                    while (lexer.tokenType != null) {
                        assertEquals(f.path, last, lexer.tokenStart)
                        last = lexer.tokenEnd
                        lexer.advance()
                    }
                    assertEquals(f.path, psi.textLength, last)
                    Fmt.links(psi)
                } catch (e: StackOverflowError) {
                    throw AssertionError("${f.path} (${psi.format.displayName}, ${psi.textLength} chars): stack overflow in a regex")
                }
                for (r in links.refs.map { it.range } + links.paths.map { it.range }) {
                    val word = PsiTreeUtil.getParentOfType(
                        psi.findElementAt(r.startOffset),
                        FmtWord::class.java,
                    )
                        ?: continue
                    val refs = word
                        .references
                        .filter { it.rangeInElement.shiftRight(word.textRange.startOffset) == r }
                    val resolved = refs.any { (it as PsiPolyVariantReference).multiResolve(false).isNotEmpty() }
                    report.name(
                        word,
                        resolved,
                        psi.format.displayName,
                        text = r.substring(psi.text),
                    )
                }
                report.file(psi)
            }
        }
        report.check()
    }

    @Test
    fun `css custom property across files`() {
        check(
            TestFile(
                "vars.css",
                ":root { <def>--brand: #333; }",
            ),
            TestFile(
                "app.css",
                "a { color: var(<ref>--brand); }",
            ),
        )
    }

    @Test
    fun `css import`() {
        check(
            TestFile("base.css", "a{}"),
            TestFile("app.css", "@import \"<ref>base.css\";"),
        )
    }

    @Test
    fun `csv columns`() {
        tokens(
            "a.csv",
            "name;age;city\nann;31;\"Paris; FR\"\n",
        ).let {
            assertToken(it, Cat.COL0, "ann")
            assertToken(it, Cat.COL1, "31")
            assertToken(it, Cat.COL2, "\"Paris; FR\"")
        }
    }

    @Test
    fun `csv doubled quote stays in the value`() {
        tokens("b.csv", "a,\"x \"\"y\"\", z\",c\n").let {
            assertToken(it, Cat.COL1, "\"x \"\"y\"\", z\"")
            assertToken(it, Cat.COL2, "c")
        }
    }

    @Test
    fun `dockerfile arg`() {
        check(TestFile(
            "Containerfile",
            "ARG <def>VERSION=1\nFROM node:\${<ref>VERSION}\n",
        ))
    }

    @Test
    fun `dockerfile env pairs`() {
        check(TestFile(
            "Containerfile",
            "FROM node\nENV A=1 <def>B=2\nRUN echo \$<ref>B\n",
        ))
    }

    @Test
    fun `dockerfile env without an equals sign`() {
        check(TestFile(
            "Containerfile",
            "FROM node\nENV <def>NAME some value\nRUN echo \$<ref>NAME\n",
        ))
    }

    @Test
    fun `dockerfile stage`() {
        check(TestFile(
            "Containerfile",
            "FROM node AS <def>build\nRUN make\nFROM nginx\nCOPY --from=<ref>build /app /usr/share\n",
        ))
    }

    @Test
    fun `dockerignore`() {
        resolve.toFolder(
            "node_modules",
            TestFile("node_modules/a.js", ""),
            TestFile(".dockerignore", "<ref>node_modules\n"),
        )
    }

    @Test
    fun `env single-quoted value is literal`() {
        myFixture.configureByText(
            ".env",
            "HOST=x\nA='\$HOST'\nB=\$HOST\nC='it' \$HOST 's'\n",
        )
        assertEquals(2, Fmt.links(myFixture.file).refs.size)
    }

    @Test
    fun `env variable`() {
        check(TestFile(
            ".env",
            "<def>HOST=localhost\nURL=http://\${<ref>HOST}:8080\n",
        ))
    }

    @Test
    fun `find usages of a custom property`() {
        val vars = myFixture.addFileToProject("vars.css", ":root { --brand: #333; }\n")
        myFixture.addFileToProject("a.css", "a { color: var(--brand); }\n")
        myFixture.addFileToProject(
            "b.css",
            "b { color: var(--brand); border-color: var(--brand); }\n",
        )
        val decl = PsiTreeUtil
            .findChildrenOfType(vars, FmtWord::class.java)
            .first { it.decl != null }
        assertEquals(
            3,
            ReferencesSearch.search(
                decl,
                GlobalSearchScope.projectScope(project),
            ).findAll().size,
        )
        assertEquals(
            1,
            ReferencesSearch
                .search(
                    decl,
                    GlobalSearchScope.filesScope(
                        project,
                        listOf(myFixture.findFileInTempDir("a.css")),
                    ),
                )
                .findAll()
                .size,
        )
    }

    @Test
    fun `find usages of an openapi schema`() {
        myFixture.addFileToProject(
            "a.yaml",
            "x:\n  \$ref: 'api.yaml#/components/schemas/Pet'\n",
        )
        myFixture.addFileToProject(
            "b.json",
            "{\"\$ref\": \"api.yaml#/components/schemas/Pet\"}",
        )
        val api = myFixture.addFileToProject(
            "api.yaml",
            "components:\n  schemas:\n    Pet: {}\n    L:\n      \$ref: '#/components/schemas/Pet'\n",
        )
        val pet = PsiTreeUtil
            .findChildrenOfType(api, FmtWord::class.java)
            .first { it.name == "Pet" }
        assertEquals(
            3,
            ReferencesSearch.search(
                pet,
                GlobalSearchScope.projectScope(project),
            ).findAll().size,
        )
    }

    @Test
    fun `fish coloring`() {
        tokens(
            "a.fish",
            "# c\nfunction greet --description 'hi'\n  set -l who \$argv[1]\nend\n",
        ).let {
            assertToken(it, Cat.COMMENT, "# c")
            assertToken(it, Cat.KEYWORD, "function")
            assertToken(it, Cat.DECL, "greet")
            assertToken(it, Cat.ATTRIBUTE, "--description")
            assertToken(it, Cat.STRING, "'hi'")
            assertToken(it, Cat.KEY, "who")
            assertToken(it, Cat.VARIABLE, "\$argv")
        }
    }

    @Test
    fun `fish function argument`() {
        check(TestFile(
            "main.fish",
            "function greet -a <def>who greeting\n  echo \$greeting \$<ref>who\nend\n",
        ))
    }

    @Test
    fun `fish function of a sourced file`() {
        check(
            TestFile(
                "lib/common.fish",
                "function <def>log\n  echo \$argv\nend\n",
            ),
            TestFile(
                "elsewhere/log.fish",
                "function log\nend\n",
            ),
            TestFile(
                "main.fish",
                "source lib/common.fish\nif true; <ref>log start; end\n",
            ),
        )
    }

    @Test
    fun `fish function of an autoloaded file`() {
        check(
            TestFile(
                "functions/greet.fish",
                "function <def>greet\n  echo hi\nend\n",
            ),
            TestFile(
                "other/greet_all.fish",
                "function greet_all\n  echo all\nend\n",
            ),
            TestFile(
                "main.fish",
                "set -l who world\n<ref>greet \$who\n",
            ),
        )
    }

    @Test
    fun `fish global variable seen from a function`() {
        check(TestFile(
            "main.fish",
            "set -g <def>mode dev\nfunction show\n  echo \$<ref>mode\nend\n",
        ))
    }

    @Test
    fun `fish later assignment refers to the first`() {
        check(TestFile(
            "main.fish",
            "set <def>count 1\nset <ref>count 2\necho \$count\n",
        ))
    }

    @Test
    fun `fish local variable of a function`() {
        check(TestFile(
            "main.fish",
            "set name global\nfunction greet\n  set -l <def>name local\n  if true\n    echo \$<ref>name\n  end\n"
            + "end\necho \$name\n",
        ))
    }

    @Test
    fun `fish loop variable`() {
        check(TestFile(
            "main.fish",
            "function all\n  for <def>f in *.txt\n    echo \$<ref>f\n  end\nend\n",
        ))
    }

    @Test
    fun `fish quoted text is not code`() {
        val file = myFixture.configureByText(
            "main.fish",
            "set x 1\necho '\$x' # \$x\n",
        )
        val refs = PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .flatMap { it.references.toList() }
        assertTrue(refs.none { it.canonicalText.contains("x") && it.element.text.startsWith("'") })
    }

    @Test
    fun `fish script without extension`() {
        val file = myFixture.configureByText(
            "deploy",
            "#!/usr/bin/env fish\nfunction helper\nend\nhelper\n",
        )
        assertEquals(
            "fish",
            (file as? FmtFile)?.format?.displayName,
        )
    }

    @Test
    fun `fish source`() {
        check(
            TestFile("lib/common.fish", "set x 1"),
            TestFile(
                "main.fish",
                "source <ref>lib/common.fish\n",
            ),
        )
    }

    @Test
    fun `fish variable`() {
        check(TestFile(
            "main.fish",
            "set -l <def>who world\necho \"hi \$<ref>who\"\n",
        ))
    }

    @Test
    fun `gherkin coloring`() {
        tokens("offer.feature", feature).let {
            assertToken(it, Cat.KEYWORD, "Feature")
            assertToken(it, Cat.KEYWORD, "Scenario Outline")
            assertToken(it, Cat.KEYWORD, "Given")
            assertToken(it, Cat.META, "@smoke")
            assertToken(it, Cat.COMMENT, "# Given a comment")
            assertToken(it, Cat.STRING, "\"filled\"")
            assertToken(it, Cat.VARIABLE, "<eat>")
            assertToken(it, Cat.KEY, "left")
            assertToken(it, Cat.KEY, "12")
            assertToken(it, Cat.KEYWORD, "Examples")
        }
    }

    @Test
    fun `gherkin comment is not a step`() {
        val file = myFixture.configureByText("offer.feature", feature)
        val words = PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .filter { it.references.isNotEmpty() }
            .map { it.textRange.startOffset }
        assertFalse(feature.indexOf("a comment") in words)
        assertTrue(feature.indexOf("server is running") in words)
    }

    @Test
    fun `gherkin french keywords`() {
        tokens(
            "offre.feature",
            "# language: fr\nFonctionnalité: Offres\n  Scénario: En cours\n    Etant donné que le serveur tourne\n  "
            + "  Quand j'appelle "
            + "l'outil\n    Alors la réponse est \"ok\"\n",
        )
            .let {
                assertToken(it, Cat.KEYWORD, "Fonctionnalité")
                assertToken(it, Cat.KEYWORD, "Scénario")
                assertToken(it, Cat.KEYWORD, "Etant donné que")
                assertToken(it, Cat.KEYWORD, "Alors")
            }
    }

    @Test
    fun `gherkin placeholder`() {
        check(TestFile(
            "eat.feature",
            feature.replaceFirst("I eat <eat>", "I eat <<ref>eat>").replaceFirst("| eat |", "| <def>eat |"),
        ))
    }

    @Test
    fun `gherkin placeholder of the second outline`() {
        check(TestFile(
            "eat.feature",
            feature
                    .replace(
                        "Scenario Outline: Other\n    Given there are <start>",
                        "Scenario Outline: Other\n    Given there are <<ref>start>",
                    )
                    .replace("| start |\n", "| <def>start |\n"),
        ))
    }

    @Test
    fun `gherkin step to a java definition`() {
        check(
            TestFile(
                "src/test/java/Steps.java",
                (
                    "import io.cucumber.java.en.When;\nclass Steps {\n  @When(\"<def>the offer tool has been "
                    + "called\")\n  public void "
                    + "called() {}\n}\n"
                ),
            ),
            TestFile(
                "src/test/resources/offer.feature",
                feature.replaceFirst("offer tool has", "offer <ref>tool has"),
            ),
        )
    }

    @Test
    fun `gherkin step to a javascript definition`() {
        check(
            TestFile(
                "features/steps.js",
                (
                    "const { Given, When } = require('@cucumber/cucumber');\nWhen('<def>I eat {int} cucumber(s)', "
                    + "function (n) {});\n"
                    + "Given(/^there were (\\d+) cucumbers$/, function (n) {});\n"
                ),
            ),
            TestFile(
                "features/eat.feature",
                feature.replaceFirst("I eat <eat>", "I <ref>eat <eat>"),
            ),
        )
    }

    @Test
    fun `gherkin step to a kotlin regex with escapes`() {
        check(
            TestFile(
                "src/test/kotlin/Steps.kt",
                (
                    "import io.cucumber.java8.En\nclass Steps : En {\n  init {\n    Then(\"<def>^I have (\\\\d+) "
                    + "cucumbers and (.+) "
                    + "apples$\") { a: Int, b: String -> }\n  }\n}\n"
                ),
            ),
            TestFile(
                "src/test/resources/offer.feature",
                feature.replaceFirst(
                    "3 cucumbers and",
                    "3 <ref>cucumbers and",
                ),
            ),
        )
    }

    @Test
    fun `gherkin step to a python definition`() {
        check(
            TestFile(
                "features/steps/eat.py",
                "from behave import given\n\n@given(u'<def>there are {start:d} cucumbers')\ndef step_impl(context, "
                + "start):\n    pass\n",
            ),
            TestFile(
                "features/eat.feature",
                feature.replaceFirst(
                    "there are <start>",
                    "<ref>there are <start>",
                ),
            ),
        )
    }

    @Test
    fun `gherkin step to a rust definition`() {
        check(
            TestFile(
                "tests/steps/offer.rs",
                (
                    "use cucumber::{given, when};\n#[given(expr = \"<def>the server is running\")]\nasync fn "
                    + "running(w: &mut World) {}\n"
                    + "#[when(expr = \"the server is stopped\")]\nasync fn stopped(w: &mut World) {}\n"
                ),
            ),
            TestFile(
                "tests/features/offer.feature",
                feature.replaceFirst("the server is", "the <ref>server is"),
            ),
        )
    }

    @Test
    fun `gherkin step to a rust regex`() {
        check(
            TestFile(
                "tests/steps/offer.rs",
                (
                    "use cucumber::then;\n#[then(regex = r\"<def>^I have (\\d+) cucumbers and ([\\d.]+) "
                    + "apples$\")]\nasync fn f(w: &mut "
                    + "World) {}\n"
                ),
            ),
            TestFile(
                "tests/features/offer.feature",
                feature.replaceFirst(
                    "3 cucumbers and",
                    "3 <ref>cucumbers and",
                ),
            ),
        )
    }

    @Test
    fun `gherkin step with a string parameter`() {
        check(
            TestFile(
                "tests/steps/offer.rs",
                (
                    "use cucumber::given;\n#[given(expr = \"<def>API missions V{int} returns {string} fixture for "
                    + "user\")]\nasync fn "
                    + "f(w: "
                    + "&mut World, v: u8, name: String) {}\n"
                ),
            ),
            TestFile(
                "tests/features/offer.feature",
                feature.replaceFirst(
                    "returns \"filled\"",
                    "<ref>returns \"filled\"",
                ),
            ),
        )
    }

    @Test
    fun `gitignore folder`() {
        resolve.toFolder(
            "build",
            TestFile("build/out.txt", "x"),
            TestFile(
                ".gitignore",
                "# c\n/<ref>build/\n*.log\n",
            ),
        )
    }

    @Test
    fun `gitignore negated file`() {
        check(
            TestFile("config.local.json", "{}"),
            TestFile(
                ".gitignore",
                "*.json\n!<ref>config.local.json\n",
            ),
        )
    }

    @Test
    fun `handlebars block parameter`() {
        check(TestFile(
            "page.hbs",
            "{{#each users as |<def>user index|}}<li>{{index}} {{<ref>user.name}}</li>{{/each}}",
        ))
    }

    @Test
    fun `handlebars block parameter as helper argument`() {
        check(TestFile(
            "page.hbs",
            "{{#with user as |<def>u|}}{{format name=<ref>u.name}}{{/with}}",
        ))
    }

    @Test
    fun `handlebars coloring`() {
        tokens(
            "a.hbs",
            "<a href=\"/x\" class=\"b {{kind}}\">{{!-- note --}}{{#if user.admin}}{{> badge size=2 "
            + "label=\"A\"}}{{else}}{{{raw}}}{{/if}}</a>",
        )
            .let {
                assertToken(it, Cat.TAG, "<a")
                assertToken(it, Cat.ATTRIBUTE, "href")
                assertToken(it, Cat.STRING, "\"/x\"")
                assertToken(it, Cat.COMMENT, "{{!-- note --}}")
                assertToken(it, Cat.LBRACE, "{{")
                assertToken(it, Cat.KEYWORD, "if")
                assertToken(it, Cat.VARIABLE, "admin")
                assertToken(it, Cat.FUNCTION, "badge")
                assertToken(it, Cat.ATTRIBUTE, "size")
                assertToken(it, Cat.NUMBER, "2")
                assertToken(it, Cat.STRING, "\"A\"")
                assertToken(it, Cat.KEYWORD, "else")
                assertToken(it, Cat.LBRACE, "{{{")
                assertToken(it, Cat.RBRACE, "}}}")
                assertToken(it, Cat.VARIABLE, "kind")
                assertToken(it, Cat.TAG, "</a")
            }
    }

    @Test
    fun `handlebars inline partial`() {
        check(
            TestFile("row.hbs", "<p/>"),
            TestFile(
                "page.hbs",
                "{{#*inline \"<def>row\"}}<li>{{name}}</li>{{/inline}}\n{{#each items}}{{> <ref>row}}{{/each}}\n",
            ),
        )
    }

    @Test
    fun `handlebars inner block parameter wins`() {
        check(TestFile(
            "page.hbs",
            (
                "{{#each groups as |item|}}{{#each item.users as |<def>item|}}{{#if "
                + "<ref>item.active}}x{{/if}}{{/each}}{{item.name}}{{/each}}"
            ),
        ))
    }

    @Test
    fun `handlebars name outside its block is not a parameter`() {
        val file = myFixture.configureByText(
            "page.hbs",
            "{{#each users as |user|}}{{/each}}{{user.name}} {{../user}} {{!-- {{> gone}} --}}",
        )
        val refs = PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .flatMap { it.references.toList() }
        assertTrue(refs.toString(), refs.isEmpty())
    }

    @Test
    fun `handlebars nearest partial wins`() {
        check(
            TestFile("emails/welcome/header.hbs", "<h1/>"),
            TestFile("emails/reset/header.hbs", "<h2/>"),
            TestFile(
                "emails/welcome/body.hbs",
                "{{> <ref>header}}",
            ),
        )
    }

    @Test
    fun `handlebars partial block`() {
        check(
            TestFile(
                "layout.hbs",
                "<html>{{> @partial-block}}</html>",
            ),
            TestFile(
                "page.hbs",
                "{{#> <ref>layout}}body{{/layout}}",
            ),
        )
    }

    @Test
    fun `handlebars partial file`() {
        check(
            TestFile("partials/footer.hbs", "<footer/>"),
            TestFile(
                "views/page.hbs",
                "<main>{{> <ref>footer year=2026}}</main>",
            ),
        )
    }

    @Test
    fun `handlebars partial with underscore and folder`() {
        check(
            TestFile("shared/_card.hbs", "<div/>"),
            TestFile("other/_card.hbs", "<p/>"),
            TestFile(
                "views/page.hbs",
                "{{> <ref>shared/card item}}",
            ),
        )
    }

    @Test
    fun `hocon block opened after an equals sign`() {
        check(TestFile(
            "application.conf",
            "db = {\n  <def>host = \"x\"\n}\nother : {\n  host = \"y\"\n}\nurl = \${db.<ref>host}\n",
        ))
    }

    @Test
    fun `hocon dotted key declares each level`() {
        check(TestFile(
            "application.conf",
            "<def>db.pool.size = 10\nworkers = \${<ref>db.pool.size}\n",
        ))
    }

    @Test
    fun `hocon include`() {
        check(
            TestFile("base.conf", "a = 1"),
            TestFile(
                "application.conf",
                "include \"<ref>base.conf\"\n",
            ),
        )
    }

    @Test
    fun `hocon include without extension`() {
        check(
            TestFile("conf/base.conf", "a = 1"),
            TestFile(
                "application.conf",
                "include \"conf/<ref>base\"\n",
            ),
        )
    }

    @Test
    fun `hocon key of an included conf file`() {
        check(
            TestFile(
                "defaults.conf",
                "app {\n  http {\n    <def>host = \"localhost\"\n  }\n}\n",
            ),
            TestFile(
                "application.conf",
                "include \"defaults.conf\"\nurl = \"http://\"\${app.http.<ref>host}\n",
            ),
        )
    }

    @Test
    fun `hocon key of another file of the project`() {
        check(
            TestFile(
                "conf/reference.conf",
                "db.pool.<def>size = 1\n",
            ),
            TestFile(
                "application.conf",
                "workers = \${db.pool.<ref>size}\n",
            ),
        )
    }

    @Test
    fun `hocon key of the file wins over another file`() {
        check(
            TestFile("reference.conf", "db.size = 1\n"),
            TestFile(
                "application.conf",
                "db.<def>size = 2\nworkers = \${db.<ref>size}\n",
            ),
        )
    }

    @Test
    fun `hocon substitution`() {
        check(TestFile(
            "application.conf",
            "db {\n  <def>host = \"localhost\"\n}\nurl = \"jdbc://\"\${db.<ref>host}\n",
        ))
    }

    @Test
    fun `hocon substitution segment`() {
        check(TestFile(
            "application.conf",
            "db {\n  <def>pool { size = 10 }\n}\nworkers = \${db.<ref>pool.size}\n",
        ))
    }

    /**
     * The official CSS/JavaScript plugins are loaded in tests (they parse `<style>`/`<script>` themselves): the choice
     * is tested.
     */
    @Test
    fun `html hosts`() {
        val file = myFixture.configureByText(
            "a.html",
            "<html><body style=\"margin: 0\" onclick=\"go()\" title=\"t\"></body></html>",
        )
        val values = PsiTreeUtil
            .findChildrenOfType(
                file,
                com.intellij.psi.xml.XmlAttributeValue::class.java,
            )
            .toList()
        assertEquals(
            listOf("LiteCss", "LiteTypeScript", null),
            values.map { HtmlInjector().languageFor(it) },
        )
    }

    @Test
    fun `ignore coloring`() {
        tokens(
            ".gitattributes",
            "# c\n*.png binary -diff\n!keep\n",
        ).let {
            assertToken(it, Cat.COMMENT, "# c")
            assertToken(it, Cat.KEY, "*.png")
            assertToken(it, Cat.ATTRIBUTE, "-diff")
            assertToken(it, Cat.OPERATOR, "!")
        }
    }

    @Test
    fun `ini`() {
        tokens(
            ".editorconfig",
            "root = true\n[*.kt]\nindent_size = 4\n; c\n",
        ).let {
            assertToken(it, Cat.SECTION, "[*.kt]")
            assertToken(it, Cat.KEY, "indent_size")
            assertToken(it, Cat.COMMENT, "; c")
        }
    }

    @Test
    fun `jflex coloring`() {
        tokens("L.flex", flex).let {
            assertToken(it, Cat.META, "%%")
            assertToken(it, Cat.META, "%state")
            assertToken(it, Cat.DECL, "DIGIT")
            assertToken(it, Cat.STRING, "[0-9]")
            assertToken(it, Cat.VARIABLE, "{DIGIT}")
            assertToken(it, Cat.TYPE, "<STRING, RAW>")
            assertToken(it, Cat.KEYWORD, "return")
            assertToken(it, Cat.COMMENT, "// {DIGIT} COMMENT")
        }
    }

    @Test
    fun `jflex comments and token types are not names`() {
        val file = myFixture.configureByText("L.flex", flex)
        val refs = PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .flatMap { word ->
                word
                    .references
                    .map { it.rangeInElement.shiftRight(word.textRange.startOffset).startOffset }
            }
        assertFalse(flex.indexOf("T.STRING") + 2 in refs)
        assertFalse(flex.indexOf("// {DIGIT}") + 4 in refs)
        assertFalse(flex.indexOf("lexing") in refs)
        assertEquals(
            listOf(
                "macro:DIGIT",
                "macro:NUMBER",
                "macro:STRING",
                "state:STRING",
                "state:COMMENT",
                "state:RAW",
            ),
            Fmt.links(file).decls.map { it.key.value },
        )
    }

    @Test
    fun `jflex macro`() {
        check(TestFile(
            "L.flex",
            mark(flex, "|DIGIT =", "{^DIGIT}+ ("),
        ))
    }

    @Test
    fun `jflex macro in a rule`() {
        check(TestFile(
            "L.flex",
            mark(
                flex,
                "|NUMBER =",
                "<YYINITIAL> {^NUMBER}",
            ),
        ))
    }

    @Test
    fun `jflex macro named like a state`() {
        check(TestFile(
            "L.flex",
            mark(flex, "|STRING = ", "RAW> {^STRING}"),
        ))
    }

    @Test
    fun `jflex second state of a rule`() {
        check(TestFile(
            "L.flex",
            mark(flex, "%xstate |RAW", "<STRING, ^RAW>"),
        ))
    }

    @Test
    fun `jflex state in a rule`() {
        check(TestFile(
            "L.flex",
            mark(flex, "%state |STRING", "<^STRING, RAW>"),
        ))
    }

    @Test
    fun `jflex state in java code`() {
        check(TestFile(
            "L.flex",
            mark(
                flex,
                "STRING, |COMMENT //",
                "yybegin(^COMMENT)",
            ),
        ))
    }

    @Test
    fun `jinja coloring`() {
        tokens("release.yml.j2", workflow).let {
            assertToken(
                it,
                Cat.COMMENT,
                "<# Deploys one environment. #>",
            )
            assertToken(it, Cat.LBRACE, "<%")
            assertToken(it, Cat.RBRACE, "%>")
            assertToken(it, Cat.KEYWORD, "macro")
            assertToken(it, Cat.VARIABLE, "deploy_with")
            assertToken(it, Cat.STRING, "'prod'")
            assertToken(it, Cat.FUNCTION, "sort")
            assertToken(it, Cat.LBRACE, "<<")
            assertToken(it, Cat.CONSTANT, "false")
            assertToken(it, Cat.KEYWORD, "endfor")
            assertFalse(it.any { (cat, text) -> cat == Cat.VARIABLE && text == "github" })
        }
    }

    @Test
    fun `jinja default delimiters`() {
        check(TestFile(
            "page.html.j2",
            "{% set <def>title = 'Home' %}\n<h1>{{ <ref>title|upper }}</h1>\n{# {{ title }} #}",
        ))
    }

    @Test
    fun `jinja default delimiters leave github expressions alone`() {
        val file = myFixture.configureByText(
            "ci.yml.j2",
            "{% set <caret>ref = 'main' %}\nif: ${'$'}{{ github.ref }} == {{ ref }}\n",
        )
        assertEquals(
            listOf("ref", "'main'", "ref"),
            PsiTreeUtil.findChildrenOfType(file, FmtWord::class.java).map { it.text },
        )
    }

    @Test
    fun `jinja github expressions and unknown names are not jinja names`() {
        val file = myFixture.configureByText("release.yml.j2", workflow)
        val resolved = PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .filter { word -> word.references.any { it.resolve() != null } }
            .map { it.text }
        assertFalse(
            resolved.toString(),
            resolved.any { it in setOf(
                "github",
                "needs",
                "r",
                "imgs",
                "sort",
                "wait",
            ) },
        )
        val macro = workflow.indexOf("<% macro")
        val lines = workflow.indexOf("<% for line")
        val images = workflow.indexOf("<% for img")
        val expected = listOf(
            "macro:deploy_with",
            "var:envname@$macro",
            "var:img@$images",
            "var:line@$lines",
            "var:lines@$macro",
            "var:runner",
            "var:wait@$macro",
        )
        assertEquals(
            expected,
            Fmt.links(file).decls.map { it.key.value }.sorted(),
        )
    }

    @Test
    fun `jinja imported macro`() {
        check(
            TestFile(
                "macros.j2",
                "{% macro <def>field(name) %}<input name=\"{{ name }}\">{% endmacro %}",
            ),
            TestFile(
                "form.html.j2",
                "{% from \"macros.j2\" import field %}\n<form>{{ <ref>field('email') }}</form>",
            ),
        )
    }

    @Test
    fun `jinja include`() {
        check(
            TestFile(
                "templates/parts/_footer.yml.j2",
                "# end",
            ),
            TestFile(
                "templates/release.yml.j2",
                workflow.replaceFirst(
                    "include \"parts/",
                    "include \"<ref>parts/",
                ),
            ),
        )
    }

    @Test
    fun `jinja include from the loader root`() {
        check(
            TestFile(
                "templates/parts/_footer.yml.j2",
                "# end",
            ),
            TestFile(
                "templates/workflows/release.yml.j2",
                "<% if x %><% include \"<ref>parts/_footer.yml.j2\" %><% endif %>",
            ),
        )
    }

    @Test
    fun `jinja later set refers to the first`() {
        check(TestFile(
            "release.yml.j2",
            mark(
                workflow,
                "set |runner = r.get",
                "set ^runner = 'xl'",
            ),
        ))
    }

    @Test
    fun `jinja lexer restarts inside a tag`() {
        val lexer = Jinja.lexer()
        lexer.start(
            workflow,
            workflow.indexOf("runner = r.get"),
            workflow.length,
            0,
        )
        assertEquals(
            Cat.VARIABLE,
            (lexer.tokenType as FmtToken).cat,
        )
        lexer.start(
            workflow,
            workflow.indexOf("name: Release"),
            workflow.length,
            0,
        )
        assertEquals(
            Cat.PUNCT,
            (lexer.tokenType as FmtToken).cat,
        )
    }

    @Test
    fun `jinja loop variable`() {
        check(TestFile(
            "release.yml.j2",
            mark(
                workflow,
                "for |line in lines",
                "<< ^line >>",
            ),
        ))
    }

    @Test
    fun `jinja loop variable attribute`() {
        check(TestFile(
            "release.yml.j2",
            mark(
                workflow,
                "for |img in imgs",
                "<< ^img.input >>",
            ),
        ))
    }

    @Test
    fun `jinja macro call`() {
        check(TestFile(
            "release.yml.j2",
            mark(
                workflow,
                "macro |deploy_with(",
                "<< ^deploy_with('prod') >>",
            ),
        ))
    }

    @Test
    fun `jinja macro parameter`() {
        check(TestFile(
            "release.yml.j2",
            mark(
                workflow,
                "deploy_with(|envname, wait",
                "~ ^envname]",
            ),
        ))
    }

    @Test
    fun `jinja template with custom variables only`() {
        val text = "name: << name >>\nrun: echo ${'$'}{{ github.sha }} && cat <<EOF\n"
        val file = myFixture.configureByText("setup.yml.j2", text)
        assertEquals(
            listOf("name"),
            PsiTreeUtil
                .findChildrenOfType(file, FmtWord::class.java)
                .filter { it.references.isNotEmpty() }
                .map { it.text },
        )
    }

    @Test
    fun `jinja text is colored as the generated format`() {
        val lexer = JinjaLexer(Jinja, Jinja.hostOf("release.yml.j2"))
        lexer.start(workflow)
        val seen = generateSequence {
            lexer
                .tokenType
                ?.let { type ->
                    FoundToken(
                        (type as? FmtToken)?.cat,
                        workflow.substring(lexer.tokenStart, lexer.tokenEnd),
                    )
                        .also { lexer.advance() }
                }
        }.toList()
        assertEquals(
            "YAML",
            Jinja.hostOf("release.yml.j2")?.displayName,
        )
        assertNull(Jinja.hostOf("macros.j2"))
        assertToken(seen, Cat.KEY, "jobs")
        assertToken(seen, Cat.KEY, "runs-on")
        assertToken(seen, Cat.VARIABLE, "runner")
        assertToken(seen, Cat.KEYWORD, "set")
        assertEquals(
            workflow,
            seen.joinToString("") { it.text },
        )
    }

    @Test
    fun `jinja variable`() {
        check(TestFile(
            "release.yml.j2",
            mark(
                workflow,
                "set |runner = r.get",
                "runs-on: << ^runner >>",
            ),
        ))
    }

    @Test
    fun `jinja variable set in a macro`() {
        check(TestFile(
            "release.yml.j2",
            mark(
                workflow,
                "set |lines = [",
                "for line in ^lines|sort",
            ),
        ))
    }

    @Test
    fun `json openapi local ref`() {
        check(TestFile(
            "api.json",
            (
                "{\"openapi\": \"3.0.0\", \"components\": {\"schemas\": {<def>\"Pet\": {}}},\n \"x\": {\"\$ref\": "
                + "\"#/components/schemas/<ref>Pet\"}}"
            ),
        ))
    }

    @Test
    fun `json ref to a yaml file`() {
        check(
            TestFile(
                "pet.yaml",
                "<def>Pet:\n  type: object\n",
            ),
            TestFile(
                "api.json",
                "{\"x\": {\"\$ref\": \"pet.yaml#/<ref>Pet\"}}",
            ),
        )
    }

    @Test
    fun `json5`() {
        tokens(
            "a.json5",
            "{\n  // c\n  key: 'v',\n  \"q\": Infinity,\n}\n",
        ).let {
            assertToken(it, Cat.KEY, "key")
            assertToken(it, Cat.KEY, "\"q\"")
            assertToken(it, Cat.CONSTANT, "Infinity")
        }
    }

    @Test
    fun `just alias`() {
        check(TestFile(
            "justfile",
            "<def>build:\n    make\nalias b := <ref>build\n",
        ))
    }

    @Test
    fun `just coloring`() {
        tokens(
            "justfile",
            "set shell := [\"bash\", \"-c\"]\n# c\n[private]\n@build target='x': lint\n    #!/usr/bin/env bash\n    "
            + "echo {{target}}\n",
        )
            .let {
                assertToken(it, Cat.KEYWORD, "set")
                assertToken(it, Cat.KEY, "shell")
                assertToken(it, Cat.META, "[private]")
                assertToken(it, Cat.DECL, "@build")
                assertToken(
                    it,
                    Cat.TEXT,
                    "#!/usr/bin/env bash\n    echo {{target}}",
                )
            }
    }

    @Test
    fun `just dependency`() {
        check(TestFile(
            "justfile",
            "<def>build:\n    cargo build\ntest: <ref>build\n    cargo test\n",
        ))
    }

    @Test
    fun `just exported parameter`() {
        check(TestFile(
            "justfile",
            "run \$<def>PORT=\"8080\":\n    ./serve --port \$<ref>PORT\n",
        ))
    }

    @Test
    fun `just function call is not a variable`() {
        myFixture.configureByText(
            "justfile",
            "os := os()\nx := env_var('HOME')\n",
        )
        assertTrue(Fmt.links(myFixture.file).refs.none { it.keys.any { k -> k.name == "os" || k.name == "env_var" } })
    }

    @Test
    fun `just import`() {
        check(
            TestFile("common.just", "x := '1'"),
            TestFile(
                "justfile",
                "import '<ref>common.just'\n",
            ),
        )
    }

    @Test
    fun `just module`() {
        check(
            TestFile("docs/mod.just", "x := '1'"),
            TestFile("justfile", "mod <ref>docs\n"),
        )
    }

    @Test
    fun `just module with an explicit path`() {
        check(
            TestFile("documentation/x.just", "x := '1'"),
            TestFile(
                "justfile",
                "mod docs '<ref>documentation/x.just'\n",
            ),
        )
    }

    @Test
    fun `just parameter wins over variable`() {
        check(TestFile(
            "justfile",
            "target := \"x\"\nbuild <def>target=\"debug\":\n    echo {{<ref>target}}\n",
        ))
    }

    @Test
    fun `just quiet recipe and dependency with arguments`() {
        check(TestFile(
            "justfile",
            "@<def>greet who:\n    echo {{who}}\nall: (<ref>greet \"x\")\n",
        ))
    }

    @Test
    fun `just recipe from an import`() {
        check(
            TestFile("common.just", "<def>lint:\n    echo"),
            TestFile(
                "justfile",
                "import 'common.just'\nci: <ref>lint\n",
            ),
        )
    }

    @Test
    fun `just variable in body`() {
        check(TestFile(
            "justfile",
            "<def>version := \"1.0\"\nrelease:\n    git tag v{{ <ref>version }}\n",
        ))
    }

    @Test
    fun `just variable in expression`() {
        check(TestFile(
            "justfile",
            "<def>root := justfile_directory()\nout := <ref>root / \"out\"\n",
        ))
    }

    @Test
    fun `kdl`() {
        tokens(
            "config.kdl",
            "layout {\n    pane size=1 borderless=#true\n    // c\n}\n",
        ).let {
            assertToken(it, Cat.KEY, "layout")
            assertToken(it, Cat.ATTRIBUTE, "size")
            assertToken(it, Cat.CONSTANT, "#true")
        }
    }

    /** A long dotted name, path or header must not overflow the stack of a regex. */
    @Test
    fun `long names do not overflow the stack`() {
        val dotted = "a.".repeat(5_000) + "b"
        listOf(
            "config.fish" to "echo $dotted\n",
            "Makefile" to "x = $dotted\n",
            "a.toml" to "$dotted = 1\n",
            "main.tf" to "x = $dotted\n",
            "blocks.tf" to "a ".repeat(5_000) + "{\n}\n",
            "a.rego" to "package p\n\nx := $dotted\n",
        )
            .forEach { (name, text) ->
                myFixture.configureByText(name, text)
                myFixture.doHighlighting()
            }
    }

    @Test
    fun `make call`() {
        check(TestFile(
            "Makefile",
            "define <def>greet\n\techo $(1)\nendef\nall:\n\t$(call <ref>greet,world)\n",
        ))
    }

    @Test
    fun `make coloring`() {
        tokens(
            "Makefile",
            "CC := gcc\nOBJ := $(wildcard *.c) $(CC)\nall: main.o\n\t$(CC) $$" + "HOME\n",
        ).let {
            assertToken(it, Cat.DECL, "CC")
            assertToken(it, Cat.FUNCTION, "$(wildcard")
            assertToken(it, Cat.VARIABLE, "$(CC)")
            assertToken(it, Cat.TEXT, "$(CC) $$" + "HOME")
        }
    }

    @Test
    fun `make ifdef`() {
        check(TestFile(
            "Makefile",
            "<def>DEBUG ?= 1\nifdef <ref>DEBUG\nX = 1\nendif\n",
        ))
    }

    @Test
    fun `make include`() {
        check(
            TestFile("rules.mk", "x = 1"),
            TestFile("Makefile", "include <ref>rules.mk\n"),
        )
    }

    @Test
    fun `make phony`() {
        check(TestFile(
            "Makefile",
            ".PHONY: <ref>test\n<def>test:\n\techo\n",
        ))
    }

    @Test
    fun `make prerequisite file`() {
        check(
            TestFile("src/main.c", "int main;"),
            TestFile(
                "Makefile",
                "main.o: <ref>src/main.c\n\tcc -c $<\n",
            ),
        )
    }

    @Test
    fun `make shell variable is not make`() {
        myFixture.configureByText(
            "Makefile",
            "HOME := x\nall:\n\techo $$" + "{HOME}\n",
        )
        val refs = Fmt
            .links(myFixture.file)
            .refs
        assertTrue(
            refs.toString(),
            refs.none { LinkKey("var:HOME") in it.keys },
        )
    }

    @Test
    fun `make substitution reference`() {
        check(TestFile(
            "Makefile",
            "<def>SRCS := a.c\nOBJS := $(<ref>SRCS:.c=.o)\n",
        ))
    }

    @Test
    fun `make target`() {
        check(TestFile(
            "Makefile",
            "all: <ref>build\n<def>build:\n\techo\n",
        ))
    }

    @Test
    fun `make variable`() {
        check(TestFile(
            "Makefile",
            "<def>CC := gcc\nall:\n\t$(<ref>CC) main.c\n",
        ))
    }

    @Test
    fun `make variable of the including makefile`() {
        check(
            TestFile(
                "Makefile",
                "<def>APP := lite\ninclude build/common.mk\n",
            ),
            TestFile(
                "build/common.mk",
                "show:\n\techo $(<ref>APP)\n",
            ),
        )
    }

    /** Many blank lines must take a time that grows with the lines, not with their square. */
    @Test
    fun `many blank lines highlight and resolve in linear time`() {
        val blank = "\n".repeat(20_000)
        val times = listOf(
            "main.tf" to "${blank}x = 1\n",
            "Containerfile" to "FROM alpine\n${blank}RUN echo\n",
            "Makefile" to "${blank}all:\n\techo\n",
            "a.env" to "${blank}A=1\n",
            "vars.scss" to "${blank}a { color: red; }\n",
            "dashes.scss" to "-".repeat(20_000) + "\n",
        )
            .map { (name, text) ->
                val start = System.nanoTime()
                val file = myFixture.configureByText(name, text)
                myFixture.doHighlighting()
                PsiTreeUtil
                    .findChildrenOfType(file, FmtWord::class.java)
                    .forEach { word ->
                        word
                            .references
                            .forEach { (it as? PsiPolyVariantReference)?.multiResolve(false) }
                    }
                name to (System.nanoTime() - start) / 1_000_000
            }
        assertTrue(
            "ms per file: $times",
            times.all { (_, millis) -> millis < 4_000 },
        )
    }

    @Test
    fun `mustache coloring`() {
        tokens(
            "a.mustache",
            "Hello {{name}}{{! greeting }}\n{{#items}}{{.}}{{/items}}{{^items}}none{{/items}}",
        ).let {
            assertToken(it, Cat.VARIABLE, "name")
            assertToken(it, Cat.COMMENT, "{{! greeting }}")
            assertToken(it, Cat.OPERATOR, "^")
            assertToken(it, Cat.VARIABLE, "items")
            assertEquals(
                null,
                it.first { (_, text) -> text == "Hello" }.cat?.key,
            )
        }
    }

    @Test
    fun `mustache partial file`() {
        check(
            TestFile("partials/item.mustache", "<li/>"),
            TestFile(
                "list.mustache",
                "<ul>{{#items}}{{> <ref>item}}{{/items}}</ul>",
            ),
        )
    }

    @Test
    fun `openapi 3 local ref`() {
        check(TestFile("api.yaml", oas3))
    }

    @Test
    fun `openapi discriminator mapping`() {
        check(TestFile(
            "api.yaml",
            (
                "components:\n  schemas:\n    <def>Dog: {}\n    Pet:\n      discriminator:\n        mapping:\n      "
                + "    dog: "
                + "'#/components/schemas/<ref>Dog'\n"
            ),
        ))
    }

    @Test
    fun `openapi flow ref in a sequence`() {
        check(TestFile(
            "api.yaml",
            (
                "components:\n  schemas:\n    <def>Cat: {}\n    Pet:\n      oneOf:\n        - { \$ref: "
                + "'#/components/schemas/<ref>Cat' "
                + "}\n"
            ),
        ))
    }

    @Test
    fun `openapi ref to a path item`() {
        check(TestFile(
            "api.yaml",
            "openapi: 3.0.0\npaths:\n  /pets/{id}:\n    <def>get: {}\nx:\n  \$ref: '#/paths/~1pets~1{id}/<ref>get'\n",
        ))
    }

    @Test
    fun `openapi ref to a whole file`() {
        check(
            TestFile("pet.yaml", "type: object"),
            TestFile(
                "api.yaml",
                "schema:\n  \$ref: './<ref>pet.yaml'\n",
            ),
        )
    }

    @Test
    fun `openapi unquoted ref to another file`() {
        check(
            TestFile(
                "schemas/common.yaml",
                "<def>Error:\n  type: object\n",
            ),
            TestFile(
                "api.yaml",
                "openapi: 3.0.0\ncomponents:\n  responses:\n    E:\n      \$ref: schemas/common.yaml#/<ref>Error\n",
            ),
        )
    }

    @Test
    fun `rego coloring`() {
        tokens("qualifiers.rego", policy).let {
            assertToken(it, Cat.KEYWORD, "package")
            assertToken(it, Cat.KEYWORD, "default")
            assertToken(it, Cat.KEYWORD, "contains")
            assertToken(it, Cat.KEYWORD, "some")
            assertToken(it, Cat.DECL, "is_admin")
            assertToken(it, Cat.DECL, "minimum")
            assertToken(it, Cat.FUNCTION, "in_department")
            assertToken(it, Cat.STRING, "\"CARE\"")
            assertToken(it, Cat.META, "input")
            assertToken(it, Cat.META, "data")
            assertToken(it, Cat.COMMENT, "# is_admin: a comment")
            assertToken(it, Cat.CONSTANT, "false")
            assertToken(it, Cat.NUMBER, "2")
            assertToken(it, Cat.WORD, "level")
        }
    }

    @Test
    fun `rego comments strings and builtins are not names`() {
        val file = myFixture.configureByText("qualifiers.rego", policy)
        val resolved = PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .filter { word -> word.references.any { it.resolve() != null } }
            .map { it.textRange.startOffset }
        assertFalse(policy.indexOf("# is_admin") + 2 in resolved)
        assertFalse(policy.indexOf("\"is_admin\"") + 1 in resolved)
        assertFalse(policy.indexOf("input.user.id") in resolved)
        val keys = Fmt
            .links(file)
            .decls
            .map { it.key.value.substringBefore('@') }
            .sorted()
        assertEquals(
            listOf(
                "import:acl",
                "import:common",
                "local:kind",
                "local:level",
                "local:level",
                "local:user",
                "pkg:care.qualifiers",
                "rule:care.qualifiers.allowed",
                "rule:care.qualifiers.is_admin",
                "rule:care.qualifiers.minimum",
            ),
            keys,
        )
    }

    @Test
    fun `rego function argument`() {
        check(*rego(
            "minimum(|kind)",
            "\t^kind == \"strict\"",
        ))
    }

    @Test
    fun `rego function of the file`() {
        check(*rego(
            "|minimum(kind)",
            "level >= ^minimum(",
        ))
    }

    @Test
    fun `rego head variable`() {
        check(TestFile(
            "a.rego",
            "package a\n\nallowed contains <def>user if {\n\t<ref>user == input.user\n}\n",
        ))
    }

    @Test
    fun `rego import alias`() {
        check(*rego("as |acl", "level := ^acl.levels"))
    }

    @Test
    fun `rego imported package`() {
        check(*rego(
            "import data.|common",
            "\t^common.in_department",
        ))
    }

    @Test
    fun `rego later definition refers to the first`() {
        check(*rego(
            "default |is_admin := false",
            "}\n\n^is_admin if {\n\tdata.common",
        ))
    }

    @Test
    fun `rego local variable`() {
        check(*rego("\t|level := acl", "\t^level > 2"))
    }

    @Test
    fun `rego package segment`() {
        check(
            TestFile(
                "policies/care/access.rego",
                access.replaceFirst("care.access", "care.<def>access"),
            ),
            TestFile(
                "policies/care/qualifiers.rego",
                policy.replaceFirst(
                    "in data.care.access.levels",
                    "in data.care.<ref>access.levels",
                ),
            ),
        )
    }

    @Test
    fun `rego rule of another file of the package`() {
        check(
            TestFile(
                "policies/care/base.rego",
                "package care.qualifiers\n\n<def>is_agent if input.user.agent\n",
            ),
            TestFile(
                "policies/other/base.rego",
                "package other\n\nis_agent := true\n",
            ),
            TestFile(
                "policies/care/qualifiers.rego",
                "package care.qualifiers\n\nallow if <ref>is_agent\n",
            ),
        )
    }

    @Test
    fun `rego rule of the file`() {
        check(*rego(
            "default |is_admin := false",
            "user, level in data.care.access.levels\n\t^is_admin",
        ))
    }

    @Test
    fun `rego rule through an alias`() {
        check(
            TestFile(
                "policies/care/access.rego",
                access.replaceFirst("levels :=", "<def>levels :="),
            ),
            TestFile(
                "policies/care/qualifiers.rego",
                policy.replaceFirst("acl.levels", "acl.<ref>levels"),
            ),
        )
    }

    @Test
    fun `rego rule through an import`() {
        check(
            TestFile(
                "policies/common/helpers.rego",
                helpers.replaceFirst(
                    "in_department(name)",
                    "<def>in_department(name)",
                ),
            ),
            TestFile(
                "policies/care/qualifiers.rego",
                policy.replaceFirst(
                    "common.in_department",
                    "common.<ref>in_department",
                ),
            ),
        )
    }

    @Test
    fun `rego rule through data`() {
        check(
            TestFile(
                "policies/common/helpers.rego",
                helpers.replaceFirst("has_role(role)", "<def>has_role(role)"),
            ),
            TestFile(
                "policies/care/qualifiers.rego",
                policy.replaceFirst(
                    "data.common.has_role",
                    "data.common.<ref>has_role",
                ),
            ),
        )
    }

    @Test
    fun `rego some variable`() {
        check(TestFile(
            "a.rego",
            "package a\n\nallowed contains name if {\n\tsome <def>user in input.users\n\tname := <ref>user.name\n}\n",
        ))
    }

    @Test
    fun `rego unification with a rule compares`() {
        check(TestFile(
            "a.rego",
            "package a\n\n<def>limit := 3\n\nallow {\n\t<ref>limit = input.level\n}\n",
        ))
    }

    @Test
    fun `rego variable bound by unification`() {
        check(TestFile(
            "a.rego",
            "package a\n\nallow {\n\t<def>level = input.level\n\t<ref>level > 2\n}\n",
        ))
    }

    @Test
    fun `rego variable of another rule is another variable`() {
        check(*rego(
            "some user, |level in",
            "\t^level >= minimum",
        ))
    }

    @Test
    fun `rego wildcard and boolean keywords are not names`() {
        val file = myFixture.configureByText(
            "a.rego",
            "package a\n\nallow if {\n\tsome _, user in input.users\n\tuser.admin or user.owner and not "
            + "user.banned\n}\n",
        )
        assertEquals(
            listOf("local:user", "pkg:a", "rule:a.allow"),
            Fmt.links(file).decls.map { it.key.value.substringBefore('@') }.sorted(),
        )
        assertToken(
            tokens("b.rego", file.text),
            Cat.KEYWORD,
            "or",
        )
        assertToken(
            tokens("c.rego", file.text),
            Cat.KEYWORD,
            "and",
        )
    }

    @Test
    fun `rename bruno variable across the collection`() {
        myFixture.checkRename(
            "host",
            "base",
            TestFile("api/bruno.json", "{}"),
            TestFile(
                "api/environments/dev.bru",
                "vars {\n  <caret>host: https://dev\n}\n",
            ),
            TestFile(
                "api/get.bru",
                "get {\n  url: {{<ref>host}}/x\n}\n",
            ),
        )
    }

    @Test
    fun `rename css file in a scss file`() {
        val reset = myFixture.addFileToProject("reset.css", "a {}\n")
        val page = myFixture.addFileToProject(
            "page.scss",
            "@import \"reset.css\";\n@import url(\"reset.css\");\n",
        )
        myFixture.renameElement(reset, "_base.css")
        assertEquals(
            "@import \"_base.css\";\n@import url(\"_base.css\");\n",
            page.text,
        )
    }

    @Test
    fun `rename fish function across files`() {
        myFixture.checkRename(
            "greet",
            "hello",
            TestFile("main.fish", "<ref>greet world\n"),
            TestFile(
                "greet.fish",
                "function <caret>greet\n  echo hi\nend\n",
            ),
        )
    }

    @Test
    fun `rename fish local variable`() {
        myFixture.checkRename(
            "who",
            "name",
            TestFile(
                "main.fish",
                "set who global\nfunction greet\n  set -l <ref>who world\n  echo \$<caret>who\nend\necho \$who\n",
            ),
        )
    }

    @Test
    fun `rename gherkin column`() {
        myFixture.checkRename(
            "n",
            "count",
            TestFile(
                "eat.feature",
                "Feature: F\n  Scenario Outline: A\n    Given <<ref>n> and <<caret>n>\n    Examples:\n      | "
                + "<ref>n |\n      | 1 |\n"
                + "  Scenario Outline: B\n    Given <n>\n    Examples:\n      | n |\n      | 2 |\n",
            ),
        )
    }

    @Test
    fun `rename handlebars block parameter`() {
        myFixture.checkRename(
            "user",
            "member",
            TestFile(
                "page.hbs",
                "{{#each users as |<ref>user|}}{{<caret>user.name}}{{/each}}{{user}}",
            ),
        )
    }

    @Test
    fun `rename handlebars inline partial`() {
        myFixture.checkRename(
            "row",
            "line",
            TestFile(
                "page.hbs",
                "{{#*inline \"<caret>row\"}}x{{/inline}}{{> <ref>row}}{{> <ref>row a=1}}",
            ),
        )
    }

    @Test
    fun `rename handlebars partial file`() {
        val partial = myFixture.addFileToProject("partials/footer.hbs", "<footer/>")
        val page = myFixture.addFileToProject(
            "page.hbs",
            "{{> footer}} {{> partials/footer year=1}}",
        )
        myFixture.renameElement(partial, "bottom.hbs")
        assertEquals(
            "{{> bottom}} {{> partials/bottom year=1}}",
            page.text,
        )
    }

    @Test
    fun `rename handlebars partial file with an underscore`() {
        val partial = myFixture.addFileToProject("partials/_footer.hbs", "<footer/>")
        val page = myFixture.addFileToProject(
            "page.hbs",
            "{{> footer}} {{> partials/footer year=1}}",
        )
        myFixture.renameElement(partial, "_bottom.hbs")
        assertEquals(
            "{{> bottom}} {{> partials/bottom year=1}}",
            page.text,
        )
    }

    @Test
    fun `rename hocon file keeps the form of its path`() {
        val base = myFixture.addFileToProject("base.conf", "a = 1\n")
        val main = myFixture.addFileToProject(
            "main.conf",
            "include \"base\"\ninclude \"base.conf\"\n",
        )
        myFixture.renameElement(base, "common.conf")
        assertEquals(
            "include \"common\"\ninclude \"common.conf\"\n",
            main.text,
        )
    }

    @Test
    fun `rename hocon key`() {
        myFixture.checkRename(
            "host",
            "server",
            TestFile(
                "application.conf",
                "db {\n  <caret>host = \"x\"\n}\nurl = \${db.<ref>host}\n",
            ),
        )
    }

    @Test
    fun `rename hocon path level`() {
        myFixture.checkRename(
            "pool",
            "connections",
            TestFile(
                "application.conf",
                "db {\n  <caret>pool { size = 10 }\n}\nworkers = \${db.<ref>pool.size}\nother.pool = 1\n",
            ),
        )
    }

    @Test
    fun `rename jflex macro`() {
        myFixture.checkRename(
            "DIGIT",
            "NUM",
            TestFile(
                "L.flex",
                "%%\n<ref>DIGIT = [0-9]\nINT = {<caret>DIGIT}+\n%%\n{<ref>DIGIT} { return DIGIT; }\n",
            ),
        )
    }

    @Test
    fun `rename jflex state`() {
        myFixture.checkRename(
            "IN_STRING",
            "TEXT",
            TestFile(
                "L.flex",
                "%%\n%state <ref>IN_STRING\n%%\n<<caret>IN_STRING> \\\" { yybegin(YYINITIAL); }\n"
                + ". { yybegin(<ref>IN_STRING); return T.IN_STRING; }\n",
            ),
        )
    }

    @Test
    fun `rename jinja macro`() {
        myFixture.checkRename(
            "field",
            "input",
            TestFile(
                "a.html.j2",
                "{% macro <caret>field(n) %}{{ n }}{% endmacro %}\n{{ <ref>field('a') }} {{ <ref>field('b') }}\n",
            ),
        )
    }

    @Test
    fun `rename jinja macro parameter`() {
        myFixture.checkRename(
            "name",
            "label",
            TestFile(
                "a.yml.j2",
                "<% macro job(<ref>name) %>\n<< <caret>name >>: << <ref>name|upper >>\n<% endmacro %>\n<< name >>\n",
            ),
        )
    }

    @Test
    fun `rename just recipe`() {
        myFixture.checkRename(
            "build",
            "compile",
            TestFile(
                "justfile",
                "<caret>build:\n    make\ntest: <ref>build\nalias b := <ref>build\n",
            ),
        )
    }

    @Test
    fun `rename make variable`() {
        myFixture.checkRename(
            "CC",
            "COMPILER",
            TestFile(
                "Makefile",
                "<caret>CC := gcc\nall:\n\t$(<ref>CC) main.c\n",
            ),
        )
    }

    @Test
    fun `rename openapi schema`() {
        myFixture.checkRename(
            "Pet",
            "Animal",
            TestFile(
                "other.json",
                "{\"\$ref\": \"api.yaml#/components/schemas/<ref>Pet\"}",
            ),
            TestFile(
                "api.yaml",
                "components:\n  schemas:\n    <caret>Pet: {}\n    List:\n      items:\n        \$ref: "
                + "'#/components/schemas/<ref>Pet'\n",
            ),
        )
    }

    @Test
    fun `rename rego rule across files`() {
        myFixture.checkRename(
            "is_admin",
            "is_root",
            TestFile(
                "policies/b.rego",
                "package b\n\nimport data.a\n\nallow if a.<ref>is_admin\nallow if data.a.<ref>is_admin\n",
            ),
            TestFile(
                "a.rego",
                "package a\n\ndefault <caret>is_admin := false\n\n<ref>is_admin if input.admin\n\nroot if "
                + "<ref>is_admin\n",
            ),
        )
    }

    @Test
    fun `rename rego variable`() {
        myFixture.checkRename(
            "level",
            "rank",
            TestFile(
                "a.rego",
                "package a\n\nallow if {\n\t<ref>level := input.level\n\t<caret>level > 2\n}\n\ndeny if {\n\tlevel "
                + ":= 0\n}\n",
            ),
        )
    }

    @Test
    fun `rename sass partial file`() {
        val partial = myFixture.addFileToProject("lib/_base.sass", "\$x: 1\n")
        val page = myFixture.addFileToProject("page.sass", "@use \"lib/base\"\n")
        myFixture.renameElement(partial, "_theme.sass")
        assertEquals("@use \"lib/theme\"\n", page.text)
    }

    @Test
    fun `rename scss file in a url`() {
        val image = myFixture.addFileToProject("logo.svg", "<svg/>")
        val page = myFixture.addFileToProject(
            "page.scss",
            "a { background: url(\"logo.svg\"); }\n",
        )
        myFixture.renameElement(image, "_mark.svg")
        assertEquals(
            "a { background: url(\"_mark.svg\"); }\n",
            page.text,
        )
    }

    @Test
    fun `rename scss file keeps the form of its path`() {
        val base = myFixture.addFileToProject("_base.scss", "\$x: 1;\n")
        val page = myFixture.addFileToProject(
            "page.scss",
            "@use \"base\";\n@use \"_base\";\n@use \"base.scss\";\n@use \"_base.scss\";\n",
        )
        myFixture.renameElement(base, "_dark.theme.scss")
        assertEquals(
            "@use \"dark.theme\";\n@use \"_dark.theme\";\n@use \"dark.theme.scss\";\n@use \"_dark.theme.scss\";\n",
            page.text,
        )
        myFixture.renameElement(base, "_base.scss")
        assertEquals(
            "@use \"base\";\n@use \"_base\";\n@use \"base.scss\";\n@use \"_base.scss\";\n",
            page.text,
        )
    }

    @Test
    fun `rename scss file without an underscore`() {
        val base = myFixture.addFileToProject("base.scss", "\$x: 1;\n")
        val page = myFixture.addFileToProject("page.scss", "@use \"base\";\n")
        myFixture.renameElement(base, "theme.scss")
        assertEquals("@use \"theme\";\n", page.text)
    }

    @Test
    fun `rename terraform output in what reads it`() {
        myFixture.checkRename(
            "arn",
            "bucket_arn",
            TestFile(
                "root/main.tf",
                "module \"api\" {\n  source = \"../stacks/api\"\n}\nlocals {\n  x = module.api.<ref>arn\n}\n",
            ),
            TestFile(
                "live/api/terragrunt.hcl",
                "terraform {\n  source = \"../../stacks/api\"\n}\n",
            ),
            TestFile(
                "live/web/terragrunt.hcl",
                "dependency \"api\" {\n  config_path = \"../api\"\n}\ninputs = {\n  arn = "
                + "dependency.api.outputs.<ref>arn\n}\n",
            ),
            TestFile(
                "stacks/api/main.tf",
                "output \"<caret>arn\" { value = \"a\" }\n",
            ),
        )
    }

    @Test
    fun `rename terraform variable across files`() {
        myFixture.checkRename(
            "region",
            "aws_region",
            TestFile(
                "main.tf",
                "provider \"aws\" { region = var.<ref>region }\n",
            ),
            TestFile(
                "vars.tf",
                "variable \"<caret>region\" {}\n",
            ),
        )
    }

    @Test
    fun `rename terraform variable in what calls the module`() {
        myFixture.checkRename(
            "size",
            "capacity",
            TestFile(
                "root/main.tf",
                "variable \"size\" {}\nmodule \"api\" {\n  source = \"../stacks/api\"\n  <ref>size   = var.size\n}\n",
            ),
            TestFile(
                "live/api/terragrunt.hcl",
                "terraform {\n  source = \"../../stacks//api\"\n}\ninputs = {\n  <ref>size = 2\n  other = { size = "
                + "3 }\n}\n",
            ),
            TestFile(
                "stacks/api/dev.tfvars",
                "<ref>size = 1\n",
            ),
            TestFile(
                "stacks/api/main.tf",
                "variable \"<caret>size\" {}\nlocals {\n  twice = var.<ref>size * 2 # var.size\n}\n",
            ),
        )
    }

    @Test
    fun `sass coloring`() {
        tokens(
            "a.sass",
            "// c\n\$gap: 4px\n.card\n  color: red\n  +rounded\n",
        ).let {
            assertToken(it, Cat.COMMENT, "// c")
            assertToken(it, Cat.KEY, "color")
            assertToken(it, Cat.FUNCTION, "+rounded")
            assertToken(it, Cat.TYPE, ".card")
        }
    }

    @Test
    fun `sass mixin from partial`() {
        check(
            TestFile(
                "_mixins.sass",
                "@mixin <def>card\n  padding: 1px",
            ),
            TestFile(
                "app.sass",
                "@use \"mixins\"\n.x\n  @include <ref>card\n",
            ),
        )
    }

    @Test
    fun `sass shorthand mixin`() {
        check(TestFile(
            "a.sass",
            "=<def>rounded\n  border-radius: 4px\n.card\n  +<ref>rounded\n",
        ))
    }

    @Test
    fun `sass variable`() {
        check(TestFile(
            "a.sass",
            "$<def>gap: 4px\n.card\n  margin: $<ref>gap\n",
        ))
    }

    @Test
    fun `scss declaration is not a use of the variable`() {
        myFixture.configureByText(
            "a.scss",
            "\$gap: 4px;\n.x { margin: \$gap; }\n",
        )
        assertEquals(
            listOf(25),
            Fmt.links(myFixture.file).refs.map { it.range.startOffset },
        )
    }

    @Test
    fun `scss mixin from partial`() {
        check(
            TestFile(
                "_mixins.scss",
                "@mixin <def>card { padding: 1px; }",
            ),
            TestFile(
                "app.scss",
                "@use \"mixins\";\n.x { @include <ref>card; }",
            ),
        )
    }

    @Test
    fun `scss variable`() {
        check(TestFile(
            "a.scss",
            "$<def>gap: 4px;\n.x { margin: $<ref>gap; }",
        ))
    }

    @Test
    fun `sql`() {
        tokens(
            "q.sql",
            "SELECT id, count(*) FROM users u -- c\nWHERE u.name = 'x' AND age > :min;\n",
        ).let {
            assertToken(it, Cat.KEYWORD, "SELECT")
            assertToken(it, Cat.FUNCTION, "count")
            assertToken(it, Cat.STRING, "'x'")
            assertToken(it, Cat.VARIABLE, ":min")
        }
    }

    @Test
    fun `swagger 1 models`() {
        check(TestFile(
            "pet.json",
            (
                "{\"swaggerVersion\": \"1.2\", \"models\": {<def>\"Tag\": {\"id\": \"Tag\"},\n \"Pet\": "
                + "{\"properties\": {\"tags\": "
                + "{\"type\": \"array\", \"items\": {\"\$ref\": \"<ref>Tag\"}}}}}}"
            ),
        ))
    }

    @Test
    fun `swagger 1 type`() {
        check(TestFile(
            "pet.json",
            (
                "{\"swaggerVersion\": \"1.2\", \"models\": {<def>\"Category\": {},\n \"Pet\": {\"properties\": "
                + "{\"category\": "
                + "{\"type\": \"<ref>Category\"}}}}}"
            ),
        ))
    }

    @Test
    fun `swagger 2 bare model name`() {
        check(TestFile(
            "swagger.yaml",
            "swagger: '2.0'\ndefinitions:\n  <def>Tag: {}\nx:\n  \$ref: <ref>Tag\n",
        ))
    }

    @Test
    fun `swagger 2 definitions`() {
        check(TestFile(
            "swagger.yaml",
            (
                "swagger: '2.0'\ndefinitions:\n  <def>Tag:\n    type: object\n  Pet:\n    properties:\n      tags:\n"
                + "        type: "
                + "array\n        items:\n          \$ref: '#/definitions/<ref>Tag'\n"
            ),
        ))
    }

    @Test
    fun `template lexer restarts inside a tag`() {
        val text = "<p>{{#each users as |user|}}{{user.name}}{{/each}}</p>"
        val lexer = Handlebars.lexer()
        lexer.start(
            text,
            text.indexOf("users"),
            text.length,
            0,
        )
        assertEquals(
            Cat.VARIABLE,
            (lexer.tokenType as FmtToken).cat,
        )
        lexer.start(
            text,
            text.indexOf("</p>"),
            text.length,
            0,
        )
        assertEquals(
            Cat.TAG,
            (lexer.tokenType as FmtToken).cat,
        )
    }

    @Test
    fun `terraform downloaded module`() {
        check(
            TestFile(
                "stack/.terraform/modules/db/terraform/variables.tf",
                "variable \"<def>size\" {}",
            ),
            TestFile(
                "stack/.terraform/modules/modules.json",
                "{\"Modules\":[{\"Key\":\"\",\"Dir\":\".\"},{\"Key\":\"db\",\"Dir\":\".terraform/modules/db/terraform\"}]}",
            ),
            TestFile(
                "stack/main.tf",
                "module \"db\" {\n  source = \"git@github.com:acme/db.git//terraform?ref=1.0.0\"\n  <ref>size   = "
                + "1\n}\n",
            ),
        )
    }

    @Test
    fun `terraform interpolation`() {
        check(TestFile(
            "main.tf",
            "variable \"<def>env\" {}\nlocals { n = \"app-\${var.<ref>env}\" }",
        ))
    }

    @Test
    fun `terraform local`() {
        check(TestFile(
            "main.tf",
            "locals {\n  <def>name = \"x\"\n  tags = { a = 1 }\n}\noutput \"o\" { value = local.<ref>name }",
        ))
    }

    @Test
    fun `terraform module argument`() {
        check(
            TestFile(
                "modules/naming/variables.tf",
                "variable \"<def>prefix\" {}",
            ),
            TestFile(
                "main.tf",
                "variable \"prefix\" {}\nmodule \"naming\" {\n  source = \"./modules/naming\"\n  <ref>prefix = "
                + "var.prefix\n}\n",
            ),
        )
    }

    @Test
    fun `terraform module output`() {
        check(
            TestFile(
                "modules/naming/main.tf",
                "output \"<def>bucket\" { value = \"b\" }",
            ),
            TestFile(
                "main.tf",
                "module \"naming\" {\n  source = \"./modules/naming\"\n}\nlocals {\n  b = "
                + "module.naming[0].<ref>bucket\n}\n",
            ),
        )
    }

    @Test
    fun `terraform module source`() {
        myFixture.addFileToProject("modules/vpc/main.tf", "x = 1")
        val main = myFixture.addFileToProject(
            "main.tf",
            "module \"vpc\" { source = \"./modules/vpc\" }",
        )
        val ref = PsiTreeUtil
            .findChildrenOfType(main, FmtWord::class.java)
            .flatMap { it.references.toList() }
            .first { it is FmtPathReference }
        assertEquals(
            "vpc",
            (ref.resolve() as com.intellij.psi.PsiDirectory).name,
        )
    }

    @Test
    fun `terraform registry source is not a path`() {
        val main = myFixture.addFileToProject(
            "main.tf",
            "module \"vpc\" {\n  source = \"terraform-aws-modules/vpc/aws\"\n}\n",
        )
        val paths = PsiTreeUtil
            .findChildrenOfType(main, FmtWord::class.java)
            .flatMap { it.references.toList() }
            .filterIsInstance<FmtPathReference>()
        assertTrue(paths.isEmpty())
    }

    @Test
    fun `terraform resource`() {
        check(TestFile(
            "main.tf",
            "resource \"aws_s3_bucket\" \"<def>logs\" {}\noutput \"o\" { value = aws_s3_bucket.<ref>logs.arn }",
        ))
    }

    @Test
    fun `terraform two references in one string`() {
        check(TestFile(
            "main.tf",
            "variable \"a\" {}\nvariable \"<def>b\" {}\nlocals { n = \"\${var.a}-\${var.<ref>b}\" }",
        ))
    }

    @Test
    fun `terraform variable across files`() {
        check(
            TestFile("vars.tf", "variable \"<def>region\" {}"),
            TestFile(
                "main.tf",
                "provider \"aws\" { region = var.<ref>region }",
            ),
        )
    }

    @Test
    fun `terragrunt dependency`() {
        check(TestFile(
            "terragrunt.hcl",
            "dependency \"<def>vpc\" { config_path = \"../vpc\" }\ninputs = { id = dependency.<ref>vpc.outputs.id }",
        ))
    }

    @Test
    fun `terragrunt dependency output`() {
        check(
            TestFile(
                "deploy/stacks/base/outputs.tf",
                "output \"<def>key\" { value = \"k\" }",
            ),
            TestFile(
                "deploy/live/base/terragrunt.hcl",
                "terraform {\n  source = \"../../stacks/base\"\n}\n",
            ),
            TestFile(
                "deploy/live/api/terragrunt.hcl",
                "dependency \"base\" {\n  config_path = \"../base\"\n}\ninputs = {\n  key = "
                + "dependency.base.outputs.<ref>key\n}\n",
            ),
        )
    }

    @Test
    fun `terragrunt find in parent folders`() {
        check(
            TestFile("deploy/live/root.hcl", "locals {}"),
            TestFile(
                "deploy/live/api/terragrunt.hcl",
                "include \"root\" {\n  path = find_in_parent_folders(\"<ref>root.hcl\")\n}\n",
            ),
        )
    }

    @Test
    fun `terragrunt include block`() {
        check(
            TestFile("live/root.hcl", "locals {}"),
            TestFile(
                "live/api/terragrunt.hcl",
                (
                    "include \"<def>root\" {\n  path = find_in_parent_folders(\"root.hcl\")\n}\nlocals {\n  e = "
                    + "include.<ref>root.locals.e\n"
                    + "}\n"
                ),
            ),
        )
    }

    @Test
    fun `terragrunt include with a literal path`() {
        check(
            TestFile("live/root.hcl", "locals {}"),
            TestFile(
                "live/api/terragrunt.hcl",
                "include \"root\" {\n  path = \"../<ref>root.hcl\"\n}\n",
            ),
        )
    }

    @Test
    fun `terragrunt included local`() {
        check(
            TestFile(
                "deploy/live/root.hcl",
                "locals {\n  <def>environment = \"dev\"\n}\n",
            ),
            TestFile(
                "deploy/live/api/terragrunt.hcl",
                terragruntUnit + "locals {\n  env = include.root.locals.<ref>environment\n}\n",
            ),
        )
    }

    @Test
    fun `terragrunt input through the included root`() {
        check(
            TestFile(
                "deploy/stacks/api/variables.tf",
                "variable \"<def>app_version\" {}",
            ),
            TestFile(
                "deploy/live/root.hcl",
                "locals {\n  environment = \"dev\"\n}\n",
            ),
            TestFile(
                "deploy/live/api/terragrunt.hcl",
                terragruntUnit + "inputs = {\n  <ref>app_version = \"1\"\n  nested = { app_version = 2 }\n}\n",
            ),
        )
    }

    @Test
    fun `terragrunt source with directory functions`() {
        resolve.toFolder(
            "deploy/stacks/api",
            TestFile("deploy/stacks/api/main.tf", "x = 1"),
            TestFile("deploy/live/root.hcl", "locals {}"),
            TestFile(
                "deploy/live/api/terragrunt.hcl",
                (
                    "include \"root\" {\n  path = find_in_parent_folders(\"root.hcl\")\n}\nterraform {\n  source = "
                    + "\"\${get_parent_terragrunt_dir()}/../stacks//<ref>api\"\n}\n"
                ),
            ),
        )
    }

    @Test
    fun `tfvars`() {
        check(
            TestFile(
                "variables.tf",
                "variable \"<def>region\" {}",
            ),
            TestFile(
                "prod.tfvars",
                "<ref>region = \"eu-west-3\"",
            ),
        )
    }

    @Test
    fun `the states and the macros of a lexer are found`() {
        val text = """
            package a;
            import com.intellij.psi.tree.IElementType;
            %%
            %{
              private int depth = 0;
              private void open() { depth++; yybegin(COMMENT); }
            %}
            %public
            %class CalcLexer
            %function advance
            %type IElementType
            %state COMMENT
            %xstate TEXT, ESCAPE
            DIGIT = [0-9]
            NUMBER = {DIGIT}+ ("." {DIGIT}*)?
            %%
            <YYINITIAL> {
              {NUMBER} { return NUMBER; }
              "/*" { open(); }
              \" { yybegin(TEXT); }
            }
            <COMMENT> "*/" { yybegin(YYINITIAL); }
            <TEXT, ESCAPE> [^] { return yystate() == TEXT ? STRING : BAD; }
        """.trimIndent()
        val file = myFixture.configureByText("Calc.flex", text)
        assertEquals(5, Fmt.links(file).decls.size)
        val unresolved = PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .flatMap { it.references.toList() }
            .filter { it.resolve() == null }
        assertEquals(
            emptyList<String>(),
            unresolved.map { it.canonicalText },
        )
    }

    @Test
    fun `toml`() {
        tokens(
            "Cargo.toml",
            "[package]\nname = \"lite\" # c\n[dependencies.serde]\nversion = '1'\nfeatures = [\"derive\"]\nwhen = "
            + "2024-01-01T10:00:00Z\n",
        )
            .let {
                assertToken(it, Cat.SECTION, "[package]")
                assertToken(it, Cat.KEY, "name")
                assertToken(it, Cat.STRING, "\"lite\"")
                assertToken(it, Cat.COMMENT, "# c")
                assertToken(it, Cat.CONSTANT, "2024-01-01T10:00:00Z")
            }
    }

    @Test
    fun `yaml`() {
        tokens(
            "ci.yml",
            "on:\n  push:\n    branches: [main] # c\njobs:\n  build:\n    runs-on: ubuntu-latest\n    steps:\n      "
            + "- uses: "
            + "actions/checkout@v4\n      - run: |\n          echo hi\n",
        )
            .let {
                assertToken(it, Cat.KEY, "runs-on")
                assertToken(it, Cat.KEY, "uses")
                assertToken(it, Cat.COMMENT, "# c")
                assertToken(it, Cat.OPERATOR, "|")
            }
    }

    @Test
    fun `yaml anchor`() {
        check(TestFile(
            "a.yml",
            "base: &<def>defaults\n  a: 1\nprod:\n  <<: *<ref>defaults\n",
        ))
    }

    @Test
    fun `yaml keys after a block scalar`() {
        check(TestFile(
            "a.yaml",
            "info:\n  description: |\n    text: not a key\n  <def>title: x\ny:\n  \$ref: '#/info/<ref>title'\n",
        ))
    }

    @Test
    fun `yaml pointer into a sequence`() {
        check(TestFile(
            "a.yaml",
            "tags:\n  - name: a\n  - <def>name: b\nx:\n  \$ref: '#/tags/1/<ref>name'\n",
        ))
    }

    @Test
    fun `yaml ref to a json file`() {
        check(
            TestFile("defs.json", "{<def>\"Pet\": {}}"),
            TestFile(
                "api.yaml",
                "x:\n  \$ref: 'defs.json#/<ref>Pet'\n",
            ),
        )
    }

    private fun rego(
        def: String,
        ref: String,
    ): Array<TestFile> {
        return arrayOf(
            TestFile("policies/common/helpers.rego", helpers),
            TestFile("policies/care/access.rego", access),
            TestFile(
                "policies/care/qualifiers.rego",
                mark(policy, def, ref),
            ),
        )
    }
}

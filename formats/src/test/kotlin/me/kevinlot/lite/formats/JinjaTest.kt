package me.kevinlot.lite.formats

import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.TestFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class JinjaTest : FmtTestCase() {
    /** A close inside a string of a long tag does not end the tag, also far from the start of the tag. */
    @Test
    fun `a long tag ends after its strings`() {
        val text = "{{ value | replace(\"}}\", \"" + "a".repeat(300) + "\") }} after"
        val tags = me.kevinlot.lite.formats.template.JinjaTags.of(text)
        assertEquals(
            listOf(0..text.lastIndexOf("}}") + 1),
            tags.map { it.range },
        )
    }

    @Test
    fun `alias of an imported name`() {
        check(TestFile(
            "page.j2",
            "{% from 'm.j2' import field as <def>f, other %}{{ <ref>f() }}",
        ))
    }

    @Test
    fun `attribute of a plain variable is not a member`() {
        val text = "{% import \"m.j2\" as m %}{% set u = 1 %}{{ u.render }}{{ 'm.render' }}"
        val file = myFixture.configureByText("page.j2", text)
        assertEquals(
            listOf("u"),
            Fmt.links(file).refs.map { it.range.substring(text) },
        )
    }

    @Test
    fun `block name is not a variable`() {
        val text = "{% set title = 'x' %}{% block title %}{{ title }}{% endblock title %}"
        val file = myFixture.configureByText("base.html.j2", text)
        assertEquals(
            listOf("block:title", "var:title"),
            Fmt.links(file).decls.map { it.key.value }.sorted(),
        )
        check(TestFile(
            "page.html.j2",
            "{% set <def>title = 'x' %}{% block title %}{{ <ref>title }}{% endblock %}",
        ))
    }

    @Test
    fun `block of the extended template`() {
        check(
            TestFile(
                "base.html.j2",
                "<title>{% block <def>title %}Home{% endblock %}</title>",
            ),
            TestFile(
                "page.html.j2",
                "{% extends \"base.html.j2\" %}\n{% block <ref>title %}Page{% endblock title %}",
            ),
        )
    }

    @Test
    fun `block of the grandparent template`() {
        check(
            TestFile(
                "base.html.j2",
                "{% block <def>title %}Home{% endblock %}",
            ),
            TestFile(
                "section.html.j2",
                "{% extends \"base.html.j2\" %}{% block nav %}{% endblock %}",
            ),
            TestFile(
                "page.html.j2",
                "{% extends \"section.html.j2\" %}{% block <ref>title %}Page{% endblock %}",
            ),
        )
    }

    @Test
    fun `block of the nearest ancestor wins`() {
        check(
            TestFile(
                "base.html.j2",
                "{% block title %}Home{% endblock %}{% block other %}{% endblock %}",
            ),
            TestFile(
                "layouts/base.html.j2",
                "{% block <def>title %}Layout{% endblock %}",
            ),
            TestFile(
                "layouts/page.html.j2",
                "{% extends \"base.html.j2\" %}{% block <ref>title %}Page{% endblock %}",
            ),
        )
    }

    @Test
    fun `braces inside an expression do not close it`() {
        val text = "{% set x = 1 %}{{ {'a': {'b': 1}} | combine(x) }}"
        val seen = tokens("a.j2", text)
        assertToken(seen, Cat.FUNCTION, "combine")
        assertEquals(
            1,
            seen.count { it == FoundToken(Cat.RBRACE, "}}") },
        )
        assertEquals(
            listOf(text.lastIndexOf("x")),
            resolvedOffsets(myFixture.file),
        )
    }

    @Test
    fun `call parameter`() {
        check(TestFile(
            "a.j2",
            (
                "{% macro each(xs) %}{{ caller(xs) }}{% endmacro %}{% call(<def>item, last=none) each(items) %}{{ "
                + "<ref>item }}{% "
                + "endcall %}{{ item }}"
            ),
        ))
    }

    @Test
    fun `call parameter ends at endcall`() {
        val text = "{% call(item) each(items) %}{% endcall %}{{ item }}"
        val file = myFixture.configureByText("a.j2", text)
        assertEquals(
            listOf("var:item@0"),
            Fmt.links(file).decls.map { it.key.value },
        )
        assertTrue(resolvedOffsets(file).isEmpty())
    }

    @Test
    fun `closing delimiter inside a string does not close the tag`() {
        val seen = tokens(
            "a.j2",
            "{% set s = '%}' ~ \"}}\" %}{{ s }}",
        )
        assertToken(seen, Cat.STRING, "'%}'")
        assertToken(seen, Cat.STRING, "\"}}\"")
        assertEquals(
            1,
            seen.count { it == FoundToken(Cat.RBRACE, "%}") },
        )
        val custom = tokens("a.yml.j2", "key: << '>>' ~ x >>\n")
        assertToken(custom, Cat.STRING, "'>>'")
        assertToken(custom, Cat.VARIABLE, "x")
    }

    @Test
    fun `endblock names its block`() {
        check(TestFile(
            "base.html.j2",
            "{% block <def>title %}Home{% endblock <ref>title %}",
        ))
    }

    @Test
    fun `endblock of a child names the block of its parent`() {
        check(
            TestFile(
                "base.html.j2",
                "{% block <def>body scoped %}{% endblock %}",
            ),
            TestFile(
                "page.html.j2",
                "{%- extends 'base.html.j2' -%}\n{% block body %}Page{% endblock <ref>body %}",
            ),
        )
    }

    @Test
    fun `keywords`() {
        tokens(
            "a.j2",
            "{% autoescape false %}{% endautoescape %}{% block a scoped %}{% endblock %}{% block b required %}{% "
            + "endblock %}",
        )
            .let {
                assertToken(it, Cat.KEYWORD, "autoescape")
                assertToken(it, Cat.KEYWORD, "endautoescape")
                assertToken(it, Cat.KEYWORD, "scoped")
                assertToken(it, Cat.KEYWORD, "required")
            }
    }

    @Test
    fun `member is looked up in its own template`() {
        check(
            TestFile(
                "forms.j2",
                "{% macro render() %}{% endmacro %}",
            ),
            TestFile(
                "tables.j2",
                "{% macro <def>render() %}{% endmacro %}",
            ),
            TestFile(
                "page.j2",
                "{% import 'forms.j2' as f %}{% import 'tables.j2' as t %}{{ f.render() }}{{ t.<ref>render() }}",
            ),
        )
    }

    @Test
    fun `member of an imported template`() {
        check(
            TestFile(
                "m.j2",
                "{% macro <def>render(x) %}{{ x }}{% endmacro %}",
            ),
            TestFile(
                "page.j2",
                "{% import \"m.j2\" as m %}{{ m.<ref>render(1) }}",
            ),
        )
    }

    @Test
    fun `name imported under an alias`() {
        check(
            TestFile(
                "m.j2",
                "{% macro <def>field() %}{% endmacro %}",
            ),
            TestFile(
                "page.j2",
                "{% from 'm.j2' import <ref>field as f %}{{ f() }}",
            ),
        )
    }

    @Test
    fun `numbers`() {
        tokens(
            "a.j2",
            "{{ 1e5 + 1_000 + 2.5e-3 + 0x1F + 42 + 4.2 }}",
        ).let {
            assertEquals(
                listOf(
                    "1e5",
                    "1_000",
                    "2.5e-3",
                    "0x1F",
                    "42",
                    "4.2",
                ),
                it.filter { (cat, _) -> cat == Cat.NUMBER }.map { (_, text) -> text },
            )
        }
    }

    @Test
    fun `raw block is text`() {
        val text = "{% set x = 1 %}{% raw %}{{ x }} {% if x %}{% endraw %}{{ x }}"
        val seen = tokens("a.html.j2", text)
        assertEquals(
            2,
            seen.count { it == FoundToken(Cat.VARIABLE, "x") },
        )
        assertFalse(
            seen.toString(),
            seen.any { it == FoundToken(Cat.KEYWORD, "if") },
        )
        assertToken(seen, Cat.KEYWORD, "raw")
        assertToken(seen, Cat.KEYWORD, "endraw")
        assertEquals(
            listOf(text.lastIndexOf("x")),
            resolvedOffsets(myFixture.file),
        )
    }

    @Test
    fun `raw block with custom delimiters is text`() {
        val text = "<% set x = 1 %>\n<%- raw -%>\n<< x >> <% if x %>\n<%- endraw -%>\n<< x >>\n"
        val seen = tokens("a.yml.j2", text)
        assertEquals(
            2,
            seen.count { it == FoundToken(Cat.VARIABLE, "x") },
        )
        assertFalse(
            seen.toString(),
            seen.any { it == FoundToken(Cat.KEYWORD, "if") },
        )
        assertEquals(
            listOf(text.lastIndexOf("x")),
            resolvedOffsets(myFixture.file),
        )
    }

    @Test
    fun `second with variable`() {
        check(TestFile(
            "a.j2",
            "{% with a = 1, <def>b = f(a, k=2) %}{{ a }}{{ <ref>b }}{% endwith %}",
        ))
    }

    @Test
    fun `unbalanced tag still ends at its delimiter`() {
        val seen = tokens(
            "a.j2",
            "{{ foo( }} it's {{ bar] }} {{ baz }}",
        )
        assertEquals(
            3,
            seen.count { it == FoundToken(Cat.RBRACE, "}}") },
        )
        assertToken(seen, Cat.VARIABLE, "baz")
    }

    @Test
    fun `variable of an imported template`() {
        check(
            TestFile("m.j2", "{% set <def>version = '1' %}"),
            TestFile(
                "page.j2",
                "{% import \"m.j2\" as m %}{{ m.<ref>version }}",
            ),
        )
    }

    @Test
    fun `with variable`() {
        check(TestFile(
            "a.j2",
            "{% with <def>a = 1, b = f(a, k=2) %}{{ <ref>a }}{{ b }}{% endwith %}",
        ))
    }

    @Test
    fun `with variable ends at endwith`() {
        val text = "{% with a = 1, b = f(x, k=[2, 3]) %}{{ a }}{% endwith %}{{ a }}{{ k }}"
        val file = myFixture.configureByText("a.j2", text)
        assertEquals(
            listOf("var:a@0", "var:b@0"),
            Fmt.links(file).decls.map { it.key.value }.sorted(),
        )
        assertEquals(
            listOf(text.indexOf("{{ a") + 3),
            resolvedOffsets(file),
        )
    }

    private fun resolvedOffsets(file: PsiFile): List<Int> {
        return PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .filter { word -> word.references.any { it.resolve() != null } }
            .map { it.textRange.startOffset }
    }
}

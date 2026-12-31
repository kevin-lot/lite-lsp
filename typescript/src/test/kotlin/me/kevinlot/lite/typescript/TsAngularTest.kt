package me.kevinlot.lite.typescript

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.CorpusReport
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.tempPsi
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import me.kevinlot.lite.typescript.psi.TsReferenceExpr
import me.kevinlot.lite.typescript.resolve.TsResolver
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class TsAngularTest : BasePlatformTestCase() {
    private val component = """
        interface Item { id: number; name: string; }
        @Component({ selector: 'app-list', templateUrl: './list.component.html' })
        export class ListComponent {
            title = 'Items';
            items: Item[] = [];
            busy = false;
            when = new Date();
            save(item?: Item): void {}
        }
        """
        .trimIndent()

    private val manager: InjectedLanguageManager
        get() {
            return InjectedLanguageManager.getInstance(project)
        }

    private val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture, single = true)
        }

    @Test
    fun `a handler named like a keyword`() {
        assertEquals(
            listOf("this.delete.emit()"),
            fragmentTexts("<a (click)=\"delete.emit()\"></a>"),
        )
    }

    @Test
    fun `a member named like a keyword`() {
        assertEquals(
            listOf(
                "(this. class );",
                "(this.case().title);",
            ),
            fragmentTexts("<p [a]=\"case().title\">{{ class }}</p>").sorted(),
        )
    }

    @Test
    fun `a pipe in parentheses`() {
        assertEquals(
            listOf("( busy ? (when | date( 'short')) : (title | as( Item)).name );"),
            fragmentTexts("<p>{{ busy ? (when | date: 'short') : (title | as: Item).name }}</p>"),
        )
    }

    @Test
    fun `a pipe is a call`() {
        assertEquals(
            listOf("( when | date( 'short' , zone )| uppercase );"),
            fragmentTexts("<p>{{ when | date: 'short' : zone | uppercase }}</p>"),
        )
    }

    @Test
    fun `a realistic template has no syntax error`() {
        val file = template(
            """
                @if (items.length > 0 && !busy) {
                  <ul [class.busy]="busy" [style.width.px]="items.length * 10">
                    @for (item of items; track item.id; let i = ${'$'}index) {
                      <li #row (click)="save(item); ${'$'}event.stopPropagation()" [title]="item.name | uppercase">{{ i + 1 }}. {{ item?.name ?? 'none' }} {{ when | date: 'dd/MM' }}</li>
                    } @empty {
                      <li>nothing</li>
                    }
                  </ul>
                } @else {
                  <app-spinner [options]="{ size: 12, labels: ['a', 'b'] }" (done)="busy = false" />
                }
                @let label = busy ? 'Saving…' : title;
                <footer>{{ label }} {{ items[0]!.name }} {{ `${'$'}{title}!` }}</footer>
                """
                .trimIndent(),
        )
        val fragments = fragments(file)
        assertEquals(17, fragments.size)
        fragments.forEach { f ->
            assertNull(
                "${f.text}: ${PsiTreeUtil.findChildOfType(f, PsiErrorElement::class.java)?.errorDescription}",
                PsiTreeUtil.findChildOfType(f, PsiErrorElement::class.java),
            )
        }
    }

    @Test
    fun `a template property outside a component is a string`() {
        val file = myFixture.configureByText(
            "x.ts",
            "const options = { template: `<b>{{ title }}</b>` };\n@Directive({ template: `{{ a }}` }) class D {}",
        )
        assertEmpty(fragments(file))
    }

    @Test
    fun `a ternary in a pipe argument`() {
        assertEquals(
            listOf("( when | date( busy ? 'a' : 'b' ));"),
            fragmentTexts("<p>{{ when | date: busy ? 'a' : 'b' }}</p>"),
        )
    }

    @Test
    fun `a ternary keeps its colon`() {
        assertEquals(
            listOf("( busy ? 'a:b' : title || 'x' );"),
            fragmentTexts("<p>{{ busy ? 'a:b' : title || 'x' }}</p>"),
        )
    }

    @Test
    fun `alias`() {
        variable(
            "@if (items.length; as count) { {{ <ref>count }} }",
            "count)",
        )
    }

    @Test
    fun `an alias`() {
        assertEquals(
            listOf(
                "(items.length);",
                "const count = 0;",
                "( count );",
            ),
            fragmentTexts("@if (items.length; as count) { {{ count }} }"),
        )
    }

    @Test
    fun `an html file without a component is left alone`() {
        myFixture.addFileToProject(
            "other.ts",
            "export class Other { title = 1 }",
        )
        assertEmpty(fragments(
            myFixture.configureByText("page.html", "<h1>{{ title }}</h1>"),
        ))
    }

    @Test
    fun `an interpolation in an attribute`() {
        assertEquals(
            listOf("( title );"),
            fragmentTexts("<img alt=\"the {{ title }}\">"),
        )
    }

    @Test
    fun `an interpolation is an expression`() {
        assertEquals(
            listOf("( title );"),
            fragmentTexts("<h1>{{ title }}</h1>"),
        )
    }

    @Test
    fun `an unknown name is not resolved`() {
        resolve.none(
            TestFile("list.component.ts", component),
            TestFile(
                "list.component.html",
                "<p>{{ <ref>missing }}</p>",
            ),
        )
    }

    @Test
    fun `binding to a property`() {
        member(
            "<button [disabled]=\"<ref>busy\"></button>",
            "busy =",
        )
    }

    @Test
    fun `bindings`() {
        assertEquals(
            listOf(
                "(busy || !items.length);",
                "save(); busy = true",
                "(title);",
                "({ on: busy, 'is-off': !busy });",
            ),
            fragmentTexts(
                "<button [disabled]=\"busy || !items.length\" (click)=\"save(); busy = true\" [(value)]=\"title\" "
                + "[ngClass]=\"{ on: "
                + "busy, 'is-off': !busy }\" class=\"x\">ok</button>",
            ),
        )
    }

    @Test
    fun `block header to a property`() {
        member(
            "@if (<ref>items.length) { x }",
            "items:",
        )
    }

    @Test
    fun `block headers`() {
        assertEquals(
            listOf(
                "(items.length > 0);",
                "for (const item of (items | slice(0,3))) {}",
                "(item.id);",
                "let i = \$index, last = \$last;",
                "( i );",
                "(busy);",
                "const total =( items.length + 1);",
                "(title);",
            ),
            fragmentTexts(
                "@if (items.length > 0) {\n@for (item of items | slice:0:3; track item.id; let i = \$index, last = "
                + "\$last) {\n<b>{{ i "
                + "}}</b>\n} @empty { none }\n} @else if (busy) { wait } @else { no }\n@let total = items.length + "
                + "1;\n@switch (title) { "
                + "@default { x } }",
            ),
        )
    }

    /**
     * LITE_NG_CORPUS=<dir>: fragments of every `*.component.html` without syntax error, and how many of their names
     * resolve.
     */
    @Test
    fun `corpus`() {
        val dirs = LiteCorpus.dirs("LITE_NG_CORPUS", testRootDisposable) ?: return
        val inline = Regex("""\btemplate\s*:""")
        val files = LiteCorpus.files(
            dirs,
            maxBytes = Long.MAX_VALUE,
            skipped = setOf("node_modules", "dist"),
        ) {
            it.name.endsWith(".component.html")
                || (
                    it.name.endsWith(".ts")
                    && !it.name.endsWith(".spec.ts")
                    && it.readText().let { text -> "@Component" in text && inline.containsMatchIn(text) }
                )
        }
        val report = CorpusReport("ng corpus")
        for (f in files) {
            val psi = LiteCorpus.psi(project, f) ?: continue
            for (fragment in fragments(psi).filter { it.language == TsLanguage }) {
                report.file(fragment, path = f.path)
                PsiTreeUtil
                    .findChildrenOfType(fragment, TsReferenceExpr::class.java)
                    .filter { it.qualifier == null && it.reference != null }
                    .forEach { report.name(it, TsResolver.resolve(it).isNotEmpty()) }
            }
        }
        report.check()
    }

    @Test
    fun `defer triggers`() {
        assertEquals(
            listOf("(busy && title);"),
            fragmentTexts(
                "@defer (on viewport; when busy && title) { <a></a> } @placeholder (minimum 1s) { x } @loading "
                + "(after 100ms; minimum "
                + "1s) { y }",
            ),
        )
    }

    @Test
    fun `event to a method`() {
        member(
            "<button (click)=\"<ref>save()\"></button>",
            "save(",
        )
    }

    @Test
    fun `inline event to a method`() {
        inlineLink(
            "<a (click)=\"<ref>save()\"></a>",
            "save(item",
        )
    }

    @Test
    fun `inline interpolation to a property`() {
        inlineLink("<h1>{{ <ref>title }}</h1>", "title =")
    }

    @Test
    fun `inline loop item`() {
        inlineLink(
            "@for (item of items; track item.id) { {{ <ref>item.name }} }",
            "item of",
        )
    }

    @Test
    fun `inline template fragments`() {
        val file = myFixture.configureByText(
            "list.component.ts",
            inline(
                "<h1 [title]=\"title\">{{ title | upper: 1 }}</h1>\n@if (items.length) { <a "
                + "(click)=\"save()\">x</a> }",
            ),
        )
        val injected = fragments(file)
        assertEquals(
            listOf(
                "(title);",
                "( title | upper( 1 ));",
                "(items.length);",
                "save()",
            ),
            injected.filter { it.language == TsLanguage }.map { it.text.trim() },
        )
        assertEquals(
            "<h1 [title]=\"\">{{}}</h1>\n@if () { <a (click)=\"\">x</a> }",
            injected.filter { it.language.id == "HTML" }.map { it.text }.distinct().single(),
        )
        injected.forEach { assertNull(
            it.text,
            PsiTreeUtil.findChildOfType(it, PsiErrorElement::class.java),
        ) }
    }

    @Test
    fun `inline template in a plain string`() {
        inlineLink(
            "<b>{{ <ref>title }}</b>",
            "title =",
            "'",
        )
    }

    @Test
    fun `inline template reference`() {
        inlineLink(
            "<input #box><a (click)=\"<ref>box.focus()\"></a>",
            "#box",
        )
    }

    @Test
    fun `interpolation to a property`() {
        member("<h1>{{ <ref>title }}</h1>", "title =")
    }

    @Test
    fun `let`() {
        variable(
            "@let total = items.length;\n<p>{{ <ref>total }}</p>",
            "total =",
        )
    }

    @Test
    fun `let attribute`() {
        variable(
            "<ng-template let-row><b>{{ <ref>row.id }}</b></ng-template>",
            "let-row",
        )
    }

    @Test
    fun `loop index`() {
        variable(
            "@for (item of items; track item; let i = \$index) { {{ <ref>i }} }",
            "i =",
        )
    }

    @Test
    fun `loop item`() {
        variable(
            "@for (item of items; track item.id) { <b>{{ <ref>item.name }}</b> }",
            "item of",
        )
    }

    @Test
    fun `loop item in track`() {
        variable(
            "@for (item of items; track <ref>item.id) { x }",
            "item of",
        )
    }

    @Test
    fun `loop source to a property`() {
        member(
            "@for (item of <ref>items; track item) { x }",
            "items:",
        )
    }

    @Test
    fun `member of a loop item`() {
        myFixture.addFileToProject(
            "lib.d.ts",
            "interface Array<T> { length: number; }",
        )
        member(
            "@for (item of items; track item.id) { {{ item.<ref>name }} }",
            "name: string",
        )
    }

    @Test
    fun `pipe`() {
        resolve.check(
            TestFile("list.component.ts", component),
            TestFile(
                "money.pipe.ts",
                "@Pipe({ name: 'money', standalone: true })\n"
                + "export class <def>MoneyPipe { transform(value: number): string { return '' } }",
            ),
            TestFile(
                "list.component.html",
                "<p>{{ items.length | <ref>money: 'EUR' }}</p>",
            ),
        )
    }

    @Test
    fun `piped value to a property`() {
        member(
            "<p>{{ <ref>when | date: 'short' }}</p>",
            "when =",
        )
    }

    @Test
    fun `pipes in an array and an object`() {
        assertEquals(
            listOf(
                "([title | upper, when | date( 'short'), busy]);",
                "({ a: title | cut( 3), b: busy });",
            ),
            fragmentTexts("<a [x]=\"[title | upper, when | date: 'short', busy]\" [y]=\"{ a: title | cut: 3, b: busy }\"></a>"),
        )
    }

    @Test
    fun `structural directive variable`() {
        variable(
            "<td *matCellDef=\"let row; let i = index\">{{ <ref>i }}</td>",
            "*matCellDef",
        )
    }

    @Test
    fun `template reference`() {
        variable(
            "<input #box><button (click)=\"<ref>box.focus()\"></button>",
            "#box",
        )
    }

    @Test
    fun `the nearest loop item`() {
        variable(
            "@for (item of items; track item) { a }\n@for (item of items; track item) { {{ <ref>item }} }",
            "item of items; track item) { {{",
        )
    }

    @Test
    fun `usages and rename of a property`() {
        val html = template("<h1>{{ title }}</h1>\n@if (title) { <p [title]=\"title\"></p> }\n")
        val source = myFixture.tempPsi("list.component.ts")
        val title = PsiTreeUtil
            .findChildrenOfType(source, TsNamedDecl::class.java)
            .first { it.name == "title" }
        assertEquals(
            3,
            ReferencesSearch.search(title).findAll().size,
        )
        myFixture.renameElement(title, "heading")
        assertEquals(
            "<h1>{{ heading }}</h1>\n@if (heading) { <p [title]=\"heading\"></p> }\n",
            html.text,
        )
    }

    @Test
    fun `usages and rename reach an inline template`() {
        val file = myFixture.configureByText(
            "list.component.ts",
            inline("<h1>{{ title }}</h1>\n@if (title) { x }"),
        )
        val title = PsiTreeUtil
            .findChildrenOfType(file, TsNamedDecl::class.java)
            .first { it.name == "title" }
        assertEquals(
            2,
            ReferencesSearch.search(title).findAll().size,
        )
        myFixture.renameElement(title, "heading")
        assertTrue(
            file.text,
            file.text.contains("template: `<h1>{{ heading }}</h1>\n@if (heading) { x }`")
            && file.text.contains("heading = 'Items'"),
        )
    }

    private fun fragments(file: PsiFile): List<PsiFile> {
        val found = LinkedHashSet<PsiFile>()
        file
            .viewProvider
            .allFiles
            .forEach { root ->
                PsiTreeUtil.processElements(
                    root,
                ) { e ->
                    if (e is PsiLanguageInjectionHost) {
                        manager.enumerate(e) { injected, _ -> found += injected }
                    }
                    true
                }
            }
        return found.sortedBy { manager.injectedToHost(it, it.textLength / 2) }
    }

    private fun fragmentTexts(html: String): List<String> {
        return fragments(template(html)).map { it.text.trim() }
    }

    private fun inline(
        template: String,
        quote: String = "`",
    ): String {
        return """
            interface Item { id: number; name: string; }
            @Component({
                selector: 'app-list',
                template: $quote$template$quote,
            })
            export class ListComponent {
                title = 'Items';
                items: Item[] = [];
                save(item?: Item): void {}
            }
            """
            .trimIndent()
    }

    /** `<ref>` of the inline [template] points to [declaration]. */
    private fun inlineLink(
        template: String,
        declaration: String,
        quote: String = "`",
    ) {
        resolve.check(TestFile(
            "list.component.ts",
            markDef(inline(template, quote), declaration),
        ))
    }

    /** [text] with `<def>` before [declaration]. */
    private fun markDef(
        text: String,
        declaration: String,
    ): String {
        return text.replaceFirst(declaration, "<def>$declaration")
    }

    /** `<ref>` of the template [html] points to [name] of its component. */
    private fun member(
        html: String,
        name: String,
    ) {
        resolve.check(
            TestFile(
                "list.component.ts",
                markDef(component, name),
            ),
            TestFile("list.component.html", html),
        )
    }

    private fun template(
        html: String,
        source: String = component,
    ): PsiFile {
        myFixture.addFileToProject("list.component.ts", source)
        return myFixture.configureByText("list.component.html", html)
    }

    /** `<ref>` of the template [html] points to [declaration] of the same template. */
    private fun variable(
        html: String,
        declaration: String,
    ) {
        resolve.check(
            TestFile("list.component.ts", component),
            TestFile(
                "list.component.html",
                markDef(html, declaration),
            ),
        )
    }
}

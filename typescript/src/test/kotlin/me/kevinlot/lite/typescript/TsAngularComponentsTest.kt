package me.kevinlot.lite.typescript

import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.tempPsi
import me.kevinlot.lite.typescript.angular.AngularAttributeReference
import me.kevinlot.lite.typescript.angular.AngularComponents
import me.kevinlot.lite.typescript.angular.AngularTagReference
import me.kevinlot.lite.typescript.psi.TsClass
import me.kevinlot.lite.typescript.psi.TsFunction
import me.kevinlot.lite.typescript.psi.TsNamedDecl
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class TsAngularComponentsTest : BasePlatformTestCase() {
    private val card = """
        class Base { @Input() tone = 'plain'; }
        @Component({ selector: 'app-card, section[appCard]', template: '' })
        export class CardComponent extends Base {
            @Input() title = '';
            @Input('kind') variant = 'info';
            @Input({ alias: 'wide', required: true }) isWide = false;
            @Input() set level(value: number) {}
            @Output() closed = new EventEmitter<void>();
            size = input<number>(1);
            label = input.required<string>({ alias: 'caption' });
            value = model('');
            picked = output<string>();
            hidden = false;
        }
        """
        .trimIndent()

    private val tip = """
        @Directive({ selector: '[appTip], button[appHint]:not([disabled])' })
        export class TipDirective {
            @Input() appTip = '';
            @Input() tipDelay = 0;
            @Output() tipShown = new EventEmitter<void>();
        }
        """
        .trimIndent()

    private val host = (
        "@Component({ selector: 'app-page', templateUrl: './page.component.html' })\n"
        + "export class PageComponent { name = ''; done(): void {} }\n"
    )

    private val panel = """
        import { TipDirective } from './tip.directive';
        @Component({
            selector: 'app-panel', template: '', inputs: ['depth', 'shade: tint'], outputs: ['moved'],
            hostDirectives: [{ directive: TipDirective, inputs: ['tipDelay: delay'], outputs: ['tipShown'] }],
        })
        export class PanelComponent { depth = 0; shade = ''; moved = new EventEmitter<void>(); }
        """
        .trimIndent()

    private val resolve: MarkedResolve
        get() {
            return MarkedResolve(myFixture)
        }

    @Test
    fun `a plain member is no input`() {
        assertEmpty(targets(
            "<app-card [<ref>hidden]=\"true\"></app-card>",
        ))
    }

    @Test
    fun `an input is no event`() {
        assertEmpty(targets(
            "<app-card (<ref>title)=\"done()\"></app-card>",
        ))
    }

    @Test
    fun `an output is no property`() {
        assertEmpty(targets(
            "<app-card [<ref>closed]=\"name\"></app-card>",
        ))
    }

    @Test
    fun `bare names`() {
        assertEquals(
            listOf(
                "size",
                "saved",
                "value",
                "size",
                "saved",
                "value",
                "appIf",
                "size",
            ),
            listOf(
                "[size]",
                "(saved)",
                "[(value)]",
                "bind-size",
                "on-saved",
                "bindon-value",
                "*appIf",
                "size",
            )
                .map(AngularComponents::bare),
        )
        assertEquals(
            listOf(null, null, null, null),
            listOf(
                "#ref",
                "let-row",
                "[attr.role]",
                "@fade",
            ).map(AngularComponents::bare),
        )
    }

    @Test
    fun `bind prefix`() {
        assertEquals(
            listOf("title"),
            targets("<app-card bind-<ref>title=\"name\"></app-card>"),
        )
    }

    @Test
    fun `decorated input`() {
        assertEquals(
            listOf("title"),
            targets("<app-card [<ref>title]=\"name\"></app-card>"),
        )
    }

    @Test
    fun `decorated output`() {
        assertEquals(
            listOf("closed"),
            targets("<app-card (<ref>closed)=\"done()\"></app-card>"),
        )
    }

    @Test
    fun `directive attribute that is its input`() {
        assertEquals(
            listOf("appTip"),
            targets("<p [<ref>appTip]=\"name\"></p>"),
        )
    }

    @Test
    fun `directive attribute that is no input`() {
        assertEquals(
            listOf("TipDirective"),
            targets("<button <ref>appHint></button>"),
        )
    }

    @Test
    fun `directive bound to another element`() {
        assertEmpty(targets("<p <ref>appHint></p>"))
    }

    @Test
    fun `directive on a component`() {
        assertEquals(
            listOf("tipDelay"),
            targets("<app-card appTip [<ref>tipDelay]=\"3\"></app-card>"),
        )
    }

    @Test
    fun `element`() {
        assertEquals(
            listOf("CardComponent"),
            targets("<<ref>app-card></app-card>"),
        )
    }

    @Test
    fun `host directive input that is not exposed`() {
        assertEmpty(targets(
            "<app-panel [<ref>tipDelay]=\"3\"></app-panel>",
        ))
    }

    @Test
    fun `inherited input`() {
        assertEquals(
            listOf("tone"),
            targets("<app-card [<ref>tone]=\"name\"></app-card>"),
        )
    }

    @Test
    fun `inline template`() {
        sources()
        val source = (
            "@Component({ selector: 'app-box', template: `<app-card [title]=\"name\" "
            + "(closed)=\"done()\"></app-card>` })\n"
            + "export class BoxComponent { name = ''; done(): void {} }\n"
        )

        fun names(text: String): List<String> {
            val marked = source.replaceFirst(
                text,
                "${text.first()}<ref>${text.drop(1)}",
            )
            return namesOf(TestFile(
                "${text.filter(Char::isLetter)}.component.ts",
                marked,
            ))
        }
        assertEquals(
            listOf("CardComponent"),
            names("<app-card").distinct(),
        )
        assertEquals(
            listOf("title"),
            names("[title]").distinct(),
        )
        assertEquals(
            listOf("closed"),
            names("(closed)").distinct(),
        )
    }

    @Test
    fun `input alias as a string`() {
        assertEquals(
            listOf("variant"),
            targets("<app-card [<ref>kind]=\"name\"></app-card>"),
        )
    }

    @Test
    fun `input alias in an object`() {
        assertEquals(
            listOf("isWide"),
            targets("<app-card [<ref>wide]=\"true\"></app-card>"),
        )
    }

    @Test
    fun `input listed in the decorator`() {
        assertEquals(
            listOf("depth"),
            targets("<app-panel [<ref>depth]=\"1\"></app-panel>"),
        )
    }

    @Test
    fun `input of a host directive under its alias`() {
        assertEquals(
            listOf("tipDelay"),
            targets("<app-panel [<ref>delay]=\"3\"></app-panel>"),
        )
    }

    @Test
    fun `input of an element with the attribute its selector asks for`() {
        assertEquals(
            listOf("title"),
            targets("<section appCard [<ref>title]=\"name\"></section>"),
        )
    }

    @Test
    fun `listed input is not bound under its member name`() {
        assertEmpty(targets(
            "<app-panel [<ref>shade]=\"name\"></app-panel>",
        ))
    }

    @Test
    fun `listed input with an alias`() {
        assertEquals(
            listOf("shade"),
            targets("<app-panel [<ref>tint]=\"name\"></app-panel>"),
        )
    }

    @Test
    fun `member name is not bound when it has an alias`() {
        assertEmpty(targets(
            "<app-card [<ref>variant]=\"name\"></app-card>",
        ))
    }

    @Test
    fun `model as an event`() {
        assertEquals(
            listOf("value"),
            targets("<app-card (<ref>valueChange)=\"done()\"></app-card>"),
        )
    }

    @Test
    fun `model as two way binding`() {
        assertEquals(
            listOf("value"),
            targets("<app-card [(<ref>value)]=\"name\"></app-card>"),
        )
    }

    @Test
    fun `native attribute of a native element has no reference`() {
        assertEmpty(targets(
            "<p [<ref>hidden]=\"true\" (click)=\"done()\"></p>",
        ))
    }

    @Test
    fun `native element is no component`() {
        assertEmpty(targets(
            "<<ref>section [title]=\"name\"></section>",
        ))
    }

    @Test
    fun `on prefix`() {
        assertEquals(
            listOf("closed"),
            targets("<app-card on-<ref>closed=\"done()\"></app-card>"),
        )
    }

    @Test
    fun `other input of a directive`() {
        assertEquals(
            listOf("tipDelay"),
            targets("<p appTip [<ref>tipDelay]=\"3\"></p>"),
        )
    }

    @Test
    fun `output listed in the decorator`() {
        assertEquals(
            listOf("moved"),
            targets("<app-panel (<ref>moved)=\"done()\"></app-panel>"),
        )
    }

    @Test
    fun `output of a directive`() {
        assertEquals(
            listOf("tipShown"),
            targets("<p appTip (<ref>tipShown)=\"done()\"></p>"),
        )
    }

    @Test
    fun `output of a host directive`() {
        assertEquals(
            listOf("tipShown"),
            targets("<app-panel (<ref>tipShown)=\"done()\"></app-panel>"),
        )
    }

    @Test
    fun `rename of an aliased input keeps the alias`() {
        sources()
        val html = myFixture.configureByText(
            "page.component.html",
            "<app-card [kind]=\"name\"></app-card>\n",
        )
        myFixture.renameElement(
            member("card.component.ts", "variant"),
            "flavor",
        )
        assertEquals(
            "<app-card [kind]=\"name\"></app-card>\n",
            html.text,
        )
    }

    @Test
    fun `rename of an input a host directive exposes`() {
        sources()
        myFixture.configureByText(
            "page.component.html",
            "<app-panel [delay]=\"3\" (tipShown)=\"done()\"></app-panel>\n",
        )
        myFixture.renameElement(
            member("tip.directive.ts", "tipDelay"),
            "tipWait",
        )
        myFixture.renameElement(
            member("tip.directive.ts", "tipShown"),
            "tipOpened",
        )
        val panel = text("panel.component.ts")
        assertTrue(
            panel,
            "inputs: ['tipWait: delay'], outputs: ['tipOpened']" in panel,
        )
        assertEquals(
            "<app-panel [delay]=\"3\" (tipOpened)=\"done()\"></app-panel>\n",
            myFixture.file.text,
        )
    }

    @Test
    fun `rename of an input listed in the decorator`() {
        sources()
        val html = myFixture.configureByText(
            "page.component.html",
            "<app-panel [depth]=\"1\" [tint]=\"name\"></app-panel>\n",
        )
        myFixture.renameElement(
            member("panel.component.ts", "depth"),
            "level",
        )
        myFixture.renameElement(
            member("panel.component.ts", "shade"),
            "color",
        )
        assertTrue(
            text("panel.component.ts"),
            "inputs: ['level', 'color: tint']" in text("panel.component.ts"),
        )
        assertEquals(
            "<app-panel [level]=\"1\" [tint]=\"name\"></app-panel>\n",
            html.text,
        )
    }

    @Test
    fun `rename of an output and of a model`() {
        sources()
        val html = myFixture.configureByText(
            "page.component.html",
            "<app-card (closed)=\"done()\" [(value)]=\"name\"></app-card>\n",
        )
        myFixture.renameElement(
            member("card.component.ts", "closed"),
            "dismissed",
        )
        myFixture.renameElement(
            member("card.component.ts", "value"),
            "text",
        )
        assertEquals(
            "<app-card (dismissed)=\"done()\" [(text)]=\"name\"></app-card>\n",
            html.text,
        )
    }

    @Test
    fun `required signal input with an alias`() {
        assertEquals(
            listOf("label"),
            targets("<app-card [<ref>caption]=\"name\"></app-card>"),
        )
    }

    @Test
    fun `selectors`() {
        sources()
        val found = AngularComponents
            .selectors(project)
            .map { "${it.element}${it.attributes}" }
            .sorted()
        assertEquals(
            listOf(
                "app-card[]",
                "app-page[]",
                "app-panel[]",
                "button[appHint]",
                "null[appTip]",
                "section[appCard]",
            ),
            found,
        )
    }

    @Test
    fun `setter input`() {
        assertEquals(
            listOf("level"),
            targets("<app-card [<ref>level]=\"1\"></app-card>"),
        )
    }

    @Test
    fun `signal input`() {
        assertEquals(
            listOf("size"),
            targets("<app-card [<ref>size]=\"2\"></app-card>"),
        )
    }

    @Test
    fun `signal output`() {
        assertEquals(
            listOf("picked"),
            targets("<app-card (<ref>picked)=\"done()\"></app-card>"),
        )
    }

    @Test
    fun `static input`() {
        assertEquals(
            listOf("title"),
            targets("<app-card <ref>title=\"Hello\"></app-card>"),
        )
    }

    @Test
    fun `unknown element`() {
        assertEmpty(targets("<<ref>app-other></app-other>"))
    }

    @Test
    fun `usages and rename of an input`() {
        sources()
        val html = myFixture.configureByText(
            "page.component.html",
            "<app-card [title]=\"name\" title=\"x\"></app-card>\n<p title=\"y\">{{ name }}</p>\n",
        )
        val title = member("card.component.ts", "title")
        assertEquals(
            2,
            ReferencesSearch.search(title).findAll().count { it is AngularAttributeReference },
        )
        myFixture.renameElement(title, "heading")
        assertEquals(
            "<app-card [heading]=\"name\" heading=\"x\"></app-card>\n<p title=\"y\">{{ name }}</p>\n",
            html.text,
        )
    }

    @Test
    fun `usages of a component and rename of its class`() {
        sources()
        val html = myFixture.configureByText(
            "page.component.html",
            "<app-card></app-card>\n<section appCard></section>\n<button appHint></button>\n",
        )
        val cls = member("card.component.ts", "CardComponent") as TsClass
        assertEquals(
            1,
            ReferencesSearch.search(cls).findAll().count { it is AngularTagReference },
        )
        assertEquals(
            1,
            ReferencesSearch.search(cls).findAll().count { it is AngularAttributeReference },
        )
        assertEquals(
            1,
            ReferencesSearch
                .search(member(
                    "tip.directive.ts",
                    "TipDirective",
                ))
                .findAll()
                .count { it is AngularAttributeReference },
        )
        myFixture.renameElement(cls, "PanelComponent")
        assertEquals(
            "<app-card></app-card>\n<section appCard></section>\n<button appHint></button>\n",
            html.text,
        )
    }

    @Test
    fun `usages of a pipe and rename of its class`() {
        myFixture.addFileToProject(
            "money.pipe.ts",
            "@Pipe({ name: 'money' })\nexport class MoneyPipe { transform(value: number): string { return '' } }",
        )
        myFixture.addFileToProject("page.component.ts", host)
        val html = myFixture.configureByText(
            "page.component.html",
            "<p>{{ name | money }}</p>\n",
        )
        val pipe = member("money.pipe.ts", "MoneyPipe")
        assertEquals(
            1,
            ReferencesSearch.search(pipe).findAll().size,
        )
        myFixture.renameElement(pipe, "CashPipe")
        assertEquals("<p>{{ name | money }}</p>\n", html.text)
    }

    private fun member(
        file: String,
        name: String,
    ): TsNamedDecl {
        val psiFile = myFixture.tempPsi(file)
        return PsiTreeUtil
            .findChildrenOfType(psiFile, TsNamedDecl::class.java)
            .first { it.name == name && PsiTreeUtil.getParentOfType(it, TsFunction::class.java) == null }
    }

    /** The names of what `<ref>` of [file] points to in TypeScript: the platform also links a tag to itself. */
    private fun namesOf(file: TestFile): List<String> {
        return resolve
            .targets(file)
            .filterIsInstance<TsNamedDecl>()
            .mapNotNull { it.name }
    }

    private fun sources() {
        myFixture.addFileToProject("panel.component.ts", panel)
        myFixture.addFileToProject("card.component.ts", card)
        myFixture.addFileToProject("tip.directive.ts", tip)
        myFixture.addFileToProject("page.component.ts", host)
    }

    /** The names of what `<ref>` of [html] points to, in the template of the page. */
    private fun targets(html: String): List<String> {
        sources()
        return namesOf(TestFile("page.component.html", html))
    }

    private fun text(path: String): String {
        return myFixture
            .tempPsi(path)
            .text
    }
}

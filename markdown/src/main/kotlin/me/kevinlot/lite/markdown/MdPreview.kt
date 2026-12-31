/*
 * Markdown preview: GitHub-flavoured Markdown (intellij-markdown, bundled) as HTML, shown by Swing without a browser.
 * Code blocks get the colors of the Lite lexer of their fence, in the editor's color scheme.
 */

package me.kevinlot.lite.markdown

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.ColorUtil
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.io.DigestUtil
import com.intellij.util.ui.HTMLEditorKitBuilder
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Font
import java.awt.Toolkit
import java.awt.event.KeyEvent
import java.io.IOException
import java.io.StringReader
import java.net.URI
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JEditorPane
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.event.HyperlinkEvent
import javax.swing.text.BadLocationException
import javax.swing.text.Document as SwingDocument
import javax.swing.text.EditorKit
import javax.swing.text.StyleConstants
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLEditorKit
import kotlin.math.pow
import kotlin.math.roundToInt
import me.kevinlot.lite.core.EditorTypeId
import me.kevinlot.lite.core.Failure
import me.kevinlot.lite.core.LitePreviewEditor
import me.kevinlot.lite.core.LiteSplitEditorProvider
import me.kevinlot.lite.core.LiteText
import me.kevinlot.lite.core.Outcome
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.GeneratingProvider
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.LinkMap

/** Why the preview cannot show a page. */
sealed interface MdFailure : Failure {
    data class FillPage(
        val cause: String,
    ) : MdFailure {
        override val message = cause
    }

    data object NestedTooDeeply : MdFailure {
        override val message = "the text is nested too deeply"
    }
}

/** A page to show: its [html], and the [diagrams] that it refers to. */
class MdPage(
    val diagrams: MdDiagrams,
    val html: String,
)

/** The rendered side: re-rendered (off the UI thread) shortly after each change, keeping the scroll position. */
class MdPreviewEditor(
    private val project: Project,
    private val file: VirtualFile,
    document: Document,
) : LitePreviewEditor<MdPage>(
    document,
    file,
    "Preview",
) {
    private companion object {
        const val MAX_ZOOM = 4.0
        const val MIN_ZOOM = 0.5
        const val ZOOM_KEY = "lite.markdown.preview.zoom"
        const val ZOOM_STEP = 1.1
        val WEB_SCHEMES = setOf("http", "https", "mailto")
    }

    private val pane = JEditorPane().apply {
        isEditable = false
        editorKit = MdHtml.kit()
        putClientProperty(
            JEditorPane.HONOR_DISPLAY_PROPERTIES,
            true,
        )
        addHyperlinkListener { e ->
            if (e.eventType == HyperlinkEvent.EventType.ACTIVATED) {
                open(e.description ?: return@addHyperlinkListener)
            }
        }
    }

    private val scroll = JBScrollPane(pane).apply { border = JBUI.Borders.empty() }
    private var zoom = PropertiesComponent
        .getInstance()
        .getFloat(ZOOM_KEY, 1f)
        .toDouble()

    /** The diagrams of the page shown: the next page takes the ones it still has from here. */
    @Volatile
    private var diagrams = MdDiagrams(null)

    init {
        ApplicationManager
            .getApplication()
            .messageBus
            .connect(this)
            .subscribe(
                EditorColorsManager.TOPIC,
                EditorColorsListener { schedule() },
            )
        // a wheel listener on the pane takes the events the scroll pane would get: hand the plain ones back
        pane.addMouseWheelListener { e ->
            if (!e.isControlDown && !e.isMetaDown) {
                val event = SwingUtilities.convertMouseEvent(pane, e, scroll)
                return@addMouseWheelListener scroll.dispatchEvent(event)
            }
            val zoomed = zoom * ZOOM_STEP.pow(-e.preciseWheelRotation)
            zoomTo(zoomed)
        }
        val menu = Toolkit
            .getDefaultToolkit()
            .menuShortcutKeyMaskEx
        listOf(
            KeyEvent.VK_ADD,
            KeyEvent.VK_EQUALS,
            KeyEvent.VK_PLUS,
        )
            .forEach { key(it, menu) { zoomTo(zoom * ZOOM_STEP) } }
        listOf(KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT).forEach { key(it, menu) { zoomTo(zoom / ZOOM_STEP) } }
        listOf(KeyEvent.VK_0, KeyEvent.VK_NUMPAD0).forEach { key(it, menu) { zoomTo(1.0) } }
        schedule()
    }

    private val panel = JPanel(BorderLayout()).apply {
        val zoomOut = zoomAction(
            "Zoom Out",
            AllIcons.Graph.ZoomOut,
        ) { zoomTo(zoom / ZOOM_STEP) }
        val resetZoom = zoomAction(
            "Reset Zoom",
            AllIcons.Graph.ActualZoom,
        ) { zoomTo(1.0) }
        val zoomIn = zoomAction(
            "Zoom In",
            AllIcons.Graph.ZoomIn,
        ) { zoomTo(zoom * ZOOM_STEP) }
        val actions = DefaultActionGroup(zoomOut, resetZoom, zoomIn)
        val toolbar = ActionManager
            .getInstance()
            .createActionToolbar("LiteMarkdownPreview", actions, true)
        toolbar.targetComponent = pane
        val toolbarRow = JPanel(BorderLayout()).apply { add(toolbar.component, BorderLayout.EAST) }
        add(toolbarRow, BorderLayout.NORTH)
        add(scroll, BorderLayout.CENTER)
    }

    /** For tests: the HTML currently shown. */
    internal val shownText: String
        get() {
            return pane.text
        }

    override fun getComponent(): JComponent {
        return panel
    }

    override fun getPreferredFocusedComponent(): JComponent {
        return pane
    }

    override fun read(text: CharSequence): MdPage {
        val next = MdDiagrams(diagrams)
        val html = MdHtml.render(
            text.toString(),
            file,
            diagrams = next,
            zoom = zoom,
        )
        return MdPage(next, html)
    }

    /** [page] in a new document, whose images come from its diagrams and the files of the machine only ([MdImages]). */
    override fun show(page: MdPage) {
        val position = scroll.viewport.viewPosition
        diagrams = page.diagrams
        val images = page
            .diagrams
            .images()
        pane.document = MdHtml.document(
            pane.editorKit,
            page.html,
            MdImages(images),
        )
        SwingUtilities.invokeLater { scroll.viewport.viewPosition = position }
    }

    /** The zoom is kept for every preview and the next sessions. */
    internal fun zoomTo(value: Double) {
        zoom = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
        PropertiesComponent
            .getInstance()
            .setValue(ZOOM_KEY, zoom.toFloat(), 1f)
        schedule()
    }

    private fun key(
        code: Int,
        modifiers: Int,
        action: () -> Unit,
    ) {
        val stroke = KeyStroke.getKeyStroke(code, modifiers)
        pane.registerKeyboardAction(
            { action() },
            stroke,
            JComponent.WHEN_IN_FOCUSED_WINDOW,
        )
    }

    /** `#anchor` in place, web links in the browser, project files in the editor. */
    private fun open(href: String) {
        if (href.startsWith("#")) {
            val encoded = href.substring(1)
            val anchor = Md.decode(encoded)
            pane.scrollToReference(anchor)
            return
        }
        val uri = when (val parsed = LiteText.uri(href)) {
            is Outcome.Err -> return
            is Outcome.Ok -> parsed.value
        }
        val scheme = uri
            .scheme
            ?.lowercase()
        // only the web and mail: another scheme starts the program the system gives it
        if (scheme in WEB_SCHEMES) {
            BrowserUtil.browse(href)
            return
        }
        if (scheme != "file") return
        val target = LocalFileSystem
            .getInstance()
            .findFileByPath(uri.path)
            ?: file.fileSystem.findFileByPath(uri.path)
            ?: return
        if (target == file && uri.fragment != null) {
            pane.scrollToReference(uri.fragment)
            return
        }
        OpenFileDescriptor(project, target).navigate(true)
    }

    private fun zoomAction(
        text: String,
        icon: Icon,
        action: () -> Unit,
    ): DumbAwareAction {
        return object : DumbAwareAction(text, null, icon) {
            override fun actionPerformed(e: AnActionEvent) {
                action()
            }
        }
    }
}

/** Markdown files open as editor + preview (the toolbar switches to editor only / preview only). */
class MdSplitEditorProvider : LiteSplitEditorProvider(
    EditorTypeId("lite-markdown-preview"),
    MdFileType,
    "Markdown",
    ::MdPreviewEditor,
)

object MdHtml {
    /** Diagrams are shown larger than drawn: their image holds twice the pixels, and a wide one scrolls. */
    private const val DIAGRAM_ZOOM = 1.4

    private val CHECKBOX = Regex("""<input[^>]*type="checkbox"[^>]*>""")

    /** Tags that Swing turns into Java components (forms, `<object>`, frames): drawn as nothing. */
    private val COMPONENT_TAGS = setOf(
        HTML.Tag.APPLET,
        HTML.Tag.FRAME,
        HTML.Tag.INPUT,
        HTML.Tag.OBJECT,
        HTML.Tag.SELECT,
        HTML.Tag.TEXTAREA,
    )

    private val FRONT_MATTER = Regex("""\A---[ \t]*\n([\s\S]*?)\n---[ \t]*(?:\n|\z)""")
    private val HEADING = Regex(
        """<h([1-6])>(.*?)</h\1>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val IMAGE = Regex("""<img\s+([^>]*)/?>""")
    private val IMAGE_ALT = Regex("""alt="([^"]*)"""")
    private val IMAGE_SRC = Regex("""src="([^"]*)"""")
    private val STRUCK = Regex(
        """<span class="user-del">(.*?)</span>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    private val TAG = Regex("<[^>]+>")

    /**
     * A document of [kit] holding [html], whose images come from [images]; an HTML that Swing cannot read shows as an
     * error.
     */
    fun document(
        kit: EditorKit,
        html: String,
        images: MdImages,
    ): SwingDocument {
        return when (val filled = tryFill(kit, html, images)) {
            is Outcome.Err -> {
                val message = StringUtil.escapeXmlEntities(filled.failure.message)
                fill(
                    kit,
                    "<html><body><p>The preview failed: $message</p></body></html>",
                    images,
                )
            }
            is Outcome.Ok -> filled.value
        }
    }

    /** The preview's HTML kit. Behind [MdHtmlFilter], a second wall: no Java component for any tag. */
    fun kit(): HTMLEditorKit {
        return HTMLEditorKitBuilder()
            .withWordWrapViewFactory()
            .withViewFactoryExtensions({ element, view ->
                val tag = element
                    .attributes
                    .getAttribute(StyleConstants.NameAttribute)
                if (tag in COMPONENT_TAGS) NoView(element) else view
            })
            .build()
    }

    /**
     * A full HTML page for [markdown]; relative links and images are resolved from [base]'s folder. [zoom] scales text
     * and diagrams. The images of the diagrams go to [diagrams], which the page needs to show them.
     */
    fun render(
        markdown: String,
        base: VirtualFile?,
        scheme: EditorColorsScheme = EditorColorsManager.getInstance().globalScheme,
        zoom: Double = 1.0,
        diagrams: MdDiagrams = MdDiagrams(null),
    ): String {
        // YAML front matter (`---` … `---` on the first lines): shown as a YAML block, not as a rule and a paragraph
        val front = FRONT_MATTER.find(markdown)
        val full = front?.let { "```yaml\n${it.groupValues[1]}\n```\n" + markdown.substring(it.range.last + 1) }
            ?: markdown
        val flavour = GFMFlavourDescriptor()
        val bounded = when (val parsed = parse(full, flavour)) {
            is Outcome.Err -> return "<html><body><p>The preview failed: the text is nested too deeply.</p></body></html>"
            is Outcome.Ok -> parsed.value
        }
        val text = bounded.text
        val tree = bounded.tree
        val uri = folderUri(base)
        val links = LinkMap.buildLinkMap(tree, text)
        val providers = (
            flavour.createHtmlGeneratingProviders(links, uri)
            + MdHtmlFilter.providers(uri)
            + (MarkdownElementTypes.CODE_FENCE to FenceProvider(scheme, zoom, diagrams))
        )
        val body = HtmlGenerator(text, tree, providers, false).generateHtml()
        return "<html><head><style>${css(scheme, zoom)}</style></head>${polish(body)}</html>"
    }

    private fun css(
        scheme: EditorColorsScheme,
        zoom: Double,
    ): String {
        val bg = scheme.defaultBackground
        val fg = scheme.defaultForeground
        val code = mix(bg, fg, 0.07)
        val border = mix(bg, fg, 0.25)
        val muted = mix(bg, fg, 0.6)
        val link = JBUI.CurrentTheme.Link.Foreground.ENABLED
        val font = UIUtil.getLabelFont()
        val size = font.size + 1

        fun pt(points: Int): Int {
            return (points * zoom).roundToInt()
        }
        val mono = scheme.editorFontName
        return """
            body { font-family: '${font.family}'; font-size: ${pt(size)}pt; color: ${hex(fg)}; background-color: ${hex(bg)}; margin: 12px 24px; }
            p, ul, ol, table, pre, blockquote { margin-top: 6px; margin-bottom: 8px; }
            h1 { font-size: ${pt(size + 9)}pt; margin-top: 18px; margin-bottom: 8px; border-bottom: 1px solid ${hex(border)}; }
            h2 { font-size: ${pt(size + 6)}pt; margin-top: 16px; margin-bottom: 6px; border-bottom: 1px solid ${hex(border)}; }
            h3 { font-size: ${pt(size + 3)}pt; margin-top: 14px; margin-bottom: 4px; }
            h4, h5, h6 { font-size: ${pt(size + 1)}pt; margin-top: 12px; margin-bottom: 4px; }
            h1, h2, h3, h4, h5, h6, strong, b { font-weight: bold; }
            em, i { font-style: italic; }
            ul, ol { margin-left: 22px; }
            a { color: ${hex(link)}; }
            code { font-family: '$mono'; font-size: ${pt(size - 1)}pt; background-color: ${hex(code)}; }
            pre { font-family: '$mono'; font-size: ${pt(size - 1)}pt; background-color: ${hex(code)}; padding: 8px 10px; }
            blockquote { color: ${hex(muted)}; margin-left: 4px; padding-left: 12px; border-left: 3px solid ${hex(border)}; }
            th { background-color: ${hex(code)}; font-weight: bold; }
            th, td { border: 1px solid ${hex(border)}; }
            hr { color: ${hex(border)}; }
            li { margin-top: 2px; }
            """
            .trimIndent()
    }

    private fun fill(
        kit: EditorKit,
        html: String,
        images: MdImages,
    ): SwingDocument {
        val document = kit.createDefaultDocument()
        document.putProperty("imageCache", images)
        kit.read(StringReader(html), document, 0)
        return document
    }

    /** The document's own URI: relative references resolve against it, as a browser does. */
    private fun folderUri(file: VirtualFile?): URI? {
        return file?.let { URI("file", null, it.path, null) }
    }

    private fun hex(c: Color): String {
        return "#" + ColorUtil.toHex(c)
    }

    // The parser calls itself for each level: the bounds keep it far from the end of the stack, and this catch is a
    // second wall
    @Suppress("hardening:catch_only_exception")
    private fun parse(
        markdown: String,
        flavour: GFMFlavourDescriptor,
    ): Outcome<MdBounded, MdFailure> {
        return try {
            Outcome.Ok(MdBounds.parse(markdown, flavour))
        } catch (_: StackOverflowError) {
            Outcome.Err(MdFailure.NestedTooDeeply)
        }
    }

    /**
     * What Swing's HTML 3.2 cannot show as is: anchors on headers, task boxes, remote and SVG images, table borders.
     */
    private fun polish(html: String): String {
        val numbers = Md.AnchorNumbers()
        return html
            .replace(
                HEADING,
            ) { m ->
                val markup = m
                    .groupValues[2]
                    .replace(TAG, "")
                val title = StringUtil.unescapeXmlEntities(markup)
                val slug = Md.slug(title)
                val anchor = numbers.next(slug)
                "<h${m.groupValues[1]}><a name=\"$anchor\"></a>${m.groupValues[2]}</h${m.groupValues[1]}>"
            }
            .replace(
                CHECKBOX,
            ) { if ("checked" in it.value) "&#9745; " else "&#9744; " }
            .replace(
                IMAGE,
            ) { m ->
                val src = IMAGE_SRC
                    .find(m.groupValues[1])
                    ?.groupValues
                    ?.get(1)
                    .orEmpty()
                val alt = IMAGE_ALT
                    .find(m.groupValues[1])
                    ?.groupValues
                    ?.get(1)
                    .orEmpty()
                val remote = src.startsWith("http:") || src.startsWith("https:") || src.startsWith("//")
                val svg = src
                    .substringBefore('?')
                    .substringBefore('#')
                    .endsWith(".svg", ignoreCase = true)
                if (!remote && !svg) return@replace m.value
                val altSuffix = if (alt.isNotEmpty()) ": $alt" else ""
                // not fetched (no network from the editor) nor drawable (SVG): a link to it instead
                "<a href=\"$src\">[image$altSuffix]</a>"
            }
            .replace(
                "<table>",
                "<table cellspacing=\"0\" cellpadding=\"5\">",
            )
            .replace(
                STRUCK,
            ) { "<strike>${it.groupValues[1]}</strike>" }
    }

    /** [fill] for the [html] of a user. */
    // Swing tells a page that it cannot read with any runtime error, and calls itself for each level
    @Suppress("hardening:catch_only_exception")
    private fun tryFill(
        kit: EditorKit,
        html: String,
        images: MdImages,
    ): Outcome<SwingDocument, MdFailure> {
        return try {
            Outcome.Ok(fill(kit, html, images))
        } catch (e: BadLocationException) {
            Outcome.Err(MdFailure.FillPage(e.toString()))
        } catch (e: IOException) {
            Outcome.Err(MdFailure.FillPage(e.toString()))
        } catch (e: RuntimeException) {
            Outcome.Err(MdFailure.FillPage(e.toString()))
        } catch (e: StackOverflowError) {
            Outcome.Err(MdFailure.FillPage(e.toString()))
        }
    }

    /** ```lang blocks: tokens of the Lite (or platform) lexer of that language, in the editor's colors. */
    private class FenceProvider(
        private val scheme: EditorColorsScheme,
        private val zoom: Double,
        private val diagrams: MdDiagrams,
    ) : GeneratingProvider {
        override fun processNode(
            visitor: HtmlGenerator.HtmlGeneratingVisitor,
            text: String,
            node: ASTNode,
        ) {
            val info = node
                .children
                .firstOrNull { it.type == MarkdownTokenTypes.FENCE_LANG }
                ?.getTextInNode(text)
                ?.toString()
                .orEmpty()
            val content = node
                .children
                .filter { it.type == MarkdownTokenTypes.CODE_FENCE_CONTENT }
            val code = if (content.isEmpty()) "" else text.substring(
                content.first().startOffset,
                content.last().endOffset,
            )
            val drawn = code
                .takeIf { info.trim().substringBefore(' ').equals("mermaid", ignoreCase = true) }
                ?.let(::diagram)
            val html = drawn ?: "<pre><code>${highlight(code, info)}</code></pre>"
            visitor.consumeHtml(html)
        }

        private fun appendStyled(
            out: StringBuilder,
            piece: String,
            attributes: List<TextAttributes>,
        ) {
            val color = attributes
                .lastOrNull { it.foregroundColor != null }
                ?.foregroundColor
            val style = attributes.fold(0) { acc, a -> acc or a.fontType }
            if (color == null && style == Font.PLAIN) {
                out.append(piece)
                return
            }
            out.append("<span style=\"")
            color?.let { out.append("color: ${hex(it)};") }
            if (style and Font.BOLD != 0) out.append(" font-weight: bold;")
            if (style and Font.ITALIC != 0) out.append(" font-style: italic;")
            out
                .append("\">")
                .append(piece)
                .append("</span>")
        }

        /** A Mermaid block as an image drawn by [MdDiagram]: Swing's HTML shows a picture, not a script's output. */
        private fun diagram(code: String): String? {
            val parsed = MdMermaid.parse(code) ?: return null
            val font = UIUtil.getLabelFont()
            val style = DiagramStyle(
                font,
                scheme.defaultForeground,
                scheme.defaultBackground,
            )
            val drawnFrom = "$code|${font.family}|${font.size}|${style.foreground.rgb}|${style.background.rgb}"
            val key = DiagramKey(DigestUtil.sha1Hex(drawnFrom))
            val drawn = diagrams.image(key) { MdDiagram.paint(parsed, style) } ?: return null
            val shown = (drawn.width * DIAGRAM_ZOOM * zoom).roundToInt()
            return (
                "<p><img src=\"${MdDiagrams.url(key)}\" width=\"$shown\" "
                + "height=\"${drawn.height * shown / drawn.width}\"></p>"
            )
        }

        private fun highlight(
            code: String,
            info: String,
        ): String {
            val language = MdCodeInjector.languageOf(info) ?: return StringUtil.escapeXmlEntities(code)
            val highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(language, null, null)
            val lexer = highlighter.highlightingLexer
            lexer.start(code)
            val out = StringBuilder()
            while (true) {
                val type = lexer.tokenType ?: break
                val token = code.substring(lexer.tokenStart, lexer.tokenEnd)
                val piece = StringUtil.escapeXmlEntities(token)
                val attributes = highlighter
                    .getTokenHighlights(type)
                    .mapNotNull { scheme.getAttributes(it) }
                appendStyled(out, piece, attributes)
                lexer.advance()
            }
            return out.toString()
        }
    }
}

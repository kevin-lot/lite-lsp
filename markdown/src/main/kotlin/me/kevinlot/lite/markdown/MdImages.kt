package me.kevinlot.lite.markdown

import java.awt.Graphics
import java.awt.Image
import java.awt.Shape
import java.awt.Toolkit
import java.net.URL
import java.util.Collections
import java.util.Dictionary
import java.util.Enumeration
import java.util.concurrent.ConcurrentHashMap
import javax.swing.text.Element
import javax.swing.text.Position
import javax.swing.text.View

/**
 * The diagrams of one page of the preview, kept in memory: no file is written, so no other user of the machine can
 * block or replace them (SECURITY-REPORT.md, S11). A diagram of the [previous] page with the same key is not drawn
 * again. All the diagrams of a page hold at most [MAX_PAGE_PIXELS]; the others show as code.
 */
class MdDiagrams(
    previous: MdDiagrams?,
) {
    private val drawn = ConcurrentHashMap<String, DiagramImage>()
    private val previous = previous?.drawn.orEmpty()

    /** The diagram of [key], from the previous page or [paint]; null when it cannot be drawn or the page is full. */
    internal fun image(
        key: String,
        paint: () -> DiagramImage?,
    ): DiagramImage? {
        drawn[key]?.let { return it }
        val image = previous[key] ?: paint() ?: return null
        val pixels = drawn.values.sumOf { it.image.width.toLong() * it.image.height }
        if (pixels + image.image.width.toLong() * image.image.height > MAX_PAGE_PIXELS) return null
        drawn[key] = image
        return image
    }

    /** The images of the page, by the address of their `<img>`. */
    fun images(): Map<String, Image> = drawn.mapKeys { url(it.key) }.mapValues { it.value.image }

    companion object {
        /** 256 MB of RGB pixels. */
        private const val MAX_PAGE_PIXELS = 64_000_000L

        /** The address of the diagram [key] in the page: a `file:` URL that [MdImages] answers from memory. */
        fun url(key: String) = "file:/lite-mermaid/$key.png"
    }
}

/**
 * The `imageCache` of a preview document: Swing's `ImageView` takes each image from here, and loads none itself. It
 * gets the diagrams of the page, and the files of this machine; never a remote address, which Swing would fetch and
 * which tells the author the file was opened (SECURITY-REPORT.md, S6).
 */
class MdImages(
    private val diagrams: Map<String, Image>,
) : Dictionary<URL, Image>() {
    override fun get(key: Any?): Image? {
        val url = key as? URL ?: return null
        diagrams[url.toString()]?.let { return it }
        // `file://host/…` is a share of another machine
        if (url.protocol != "file" || !url.host.isNullOrEmpty()) return null
        return Toolkit.getDefaultToolkit().createImage(url)
    }

    override fun elements(): Enumeration<Image> = Collections.enumeration(diagrams.values)

    override fun isEmpty() = diagrams.isEmpty()

    override fun keys(): Enumeration<URL> = Collections.emptyEnumeration()

    override fun put(
        key: URL,
        value: Image,
    ): Image? = null

    override fun remove(key: Any?): Image? = null

    override fun size() = diagrams.size
}

/** A view that takes no room and draws nothing: what the preview shows for a tag that would make a Java component. */
internal class NoView(
    element: Element,
) : View(element) {
    override fun getPreferredSpan(axis: Int) = 0f

    override fun modelToView(
        pos: Int,
        a: Shape,
        b: Position.Bias?,
    ): Shape = a

    override fun paint(
        g: Graphics,
        allocation: Shape,
    ) = Unit

    override fun viewToModel(
        x: Float,
        y: Float,
        a: Shape,
        biasReturn: Array<out Position.Bias>?,
    ) = element.startOffset
}

package me.kevinlot.lite.markdown

import java.awt.Graphics
import java.awt.Image
import java.awt.Shape
import java.awt.Toolkit
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URL
import java.net.URLDecoder
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.Collections
import java.util.Dictionary
import java.util.Enumeration
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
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
        /** 256 MB of RGB pixels: the diagrams and the local images of a page share it (S9, S19). */
        internal const val MAX_PAGE_PIXELS = 64_000_000L

        /** The address of the diagram [key] in the page: a `file:` URL that [MdImages] answers from memory. */
        fun url(key: String) = "file:/lite-mermaid/$key.png"
    }
}

/**
 * The `imageCache` of a preview document: Swing's `ImageView` takes each image from here, and loads none itself. It
 * gets the diagrams of the page, and the files of this machine; never a remote address, which Swing would fetch and
 * which tells the author the file was opened (SECURITY-REPORT.md, S6). A local file is loaded only when it is a
 * regular file of at most [MAX_FILE_BYTES], whose header gives at most the pixels that the page has left (S19).
 */
class MdImages(
    private val diagrams: Map<String, Image>,
) : Dictionary<URL, Image>() {
    /**
     * The local images, by normalized path: Swing asks again for an image at each layout, and a refused one stays null.
     * One file under two addresses (`a.png`, `./a.png`) uses the budget once.
     */
    private val files = HashMap<Path, Image?>()

    /** The pixels of the diagrams and of the local images of the page. */
    private var pixels = diagrams.values.sumOf { it.getWidth(null).coerceAtLeast(0).toLong() * it.getHeight(null).coerceAtLeast(0) }

    @Synchronized
    override fun get(key: Any?): Image? {
        val url = key as? URL ?: return null
        diagrams[url.toString()]?.let { return it }
        // `file://host/…` is a share of another machine
        if (url.protocol != "file" || !url.host.isNullOrEmpty()) return null
        val path = path(url)?.toAbsolutePath()?.normalize() ?: return null
        return files.getOrPut(path) { load(path) }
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

    /** The image of the file [path], made from the bytes that were checked: a file replaced after the check is not read. */
    private fun load(path: Path): Image? {
        // A link to a device or a FIFO is not a regular file: reading it would never end
        if (!Files.isRegularFile(path)) return null
        val bytes = read(path) ?: return null
        val size = size(bytes) ?: return null
        if (pixels + size > MdDiagrams.MAX_PAGE_PIXELS) return null
        pixels += size
        return Toolkit.getDefaultToolkit().createImage(bytes)
    }

    private companion object {
        /** The signature, the version, and the width and height of the logical screen. */
        const val GIF_HEADER_BYTES = 10

        /** A larger file shows as its `alt` text, as a missing file does. */
        const val MAX_FILE_BYTES = 32 * 1024 * 1024

        /** The path of [url]. Swing does not encode the address, so a space stays a space and `+` is not a space. */
        fun path(url: URL): Path? {
            return try {
                Path.of(URLDecoder.decode(url.path.replace("+", "%2B"), Charsets.UTF_8))
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: InvalidPathException) {
                null
            }
        }

        /** The bytes of [path], or null when it holds more than [MAX_FILE_BYTES]. */
        fun read(path: Path): ByteArray? {
            return try {
                Files.newInputStream(path).use { it.readNBytes(MAX_FILE_BYTES + 1) }.takeIf { it.size <= MAX_FILE_BYTES }
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            }
        }

        /**
         * The pixels of the image in [bytes], read from its header only; null when no reader knows the format or a reader
         * fails. A reader of the JDK or of a plugin can fail with a runtime error, on the UI thread of the preview.
         */
        fun size(bytes: ByteArray): Long? {
            return try {
                // A cache in memory: the cache in a file that ImageIO uses by default writes to the temporary folder
                MemoryCacheImageInputStream(ByteArrayInputStream(bytes)).use { input ->
                    val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
                    try {
                        reader.input = input
                        maxOf(reader.getWidth(0).toLong() * reader.getHeight(0), screen(bytes))
                    } finally {
                        reader.dispose()
                    }
                }
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            }
        }

        /** The pixels of the logical screen of a GIF, which AWT allocates: it can be larger than the first frame. */
        private fun screen(bytes: ByteArray): Long {
            if (bytes.size < GIF_HEADER_BYTES || String(bytes, 0, 3, Charsets.US_ASCII) != "GIF") return 0
            return short(bytes, 6).toLong() * short(bytes, 8)
        }

        /** The unsigned little-endian 16 bits at [offset]. */
        private fun short(
            bytes: ByteArray,
            offset: Int,
        ) = (bytes[offset].toInt() and 0xFF) or (bytes[offset + 1].toInt() and 0xFF shl 8)
    }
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

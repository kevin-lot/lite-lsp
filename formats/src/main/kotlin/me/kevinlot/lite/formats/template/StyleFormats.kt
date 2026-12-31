package me.kevinlot.lite.formats.template

import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FileTypeIndex
import com.intellij.psi.search.GlobalSearchScope
import me.kevinlot.lite.core.BlockComment
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.Decl
import me.kevinlot.lite.formats.Format
import me.kevinlot.lite.formats.FormatId
import me.kevinlot.lite.formats.LinkKey
import me.kevinlot.lite.formats.Linker
import me.kevinlot.lite.formats.Links
import me.kevinlot.lite.formats.PathLink
import me.kevinlot.lite.formats.R
import me.kevinlot.lite.formats.Ref
import me.kevinlot.lite.formats.Rule
import me.kevinlot.lite.formats.ranges

private val CSS_FUNCTIONS = setOf(
    "var",
    "calc",
    "min",
    "max",
    "clamp",
    "url",
    "rgb",
    "rgba",
    "hsl",
    "hsla",
    "hwb",
    "lab",
    "lch",
    "oklab",
    "oklch",
    "color",
    "color-mix",
    "linear-gradient",
    "radial-gradient",
    "conic-gradient",
    "repeating-linear-gradient",
    "translate",
    "translateX",
    "translateY",
    "rotate",
    "scale",
    "skew",
    "matrix",
    "perspective",
    "cubic-bezier",
    "steps",
    "attr",
    "env",
    "format",
    "local",
    "image-set",
    "minmax",
    "repeat",
    "fit-content",
    "blur",
    "brightness",
    "contrast",
    "drop-shadow",
    "grayscale",
    "opacity",
    "saturate",
    "sepia",
    "not",
    "is",
    "where",
    "has",
    "nth-child",
    "nth-of-type",
    "lang",
    "dir",
    "if",
    "map-get",
    "darken",
    "lighten",
    "mix",
    "percentage",
    "round",
    "abs",
)

private val STYLE_EXTENSIONS = listOf(".css", ".sass", ".scss")

/**
 * CSS: `var(--x)` → `--x:`; `@import`/`url()` → the file. SCSS adds `$x`, `@mixin`/`@include`, `@function`, `@use`; the
 * indented Sass syntax ([indented]) also `=mixin` / `+mixin`, without braces and semicolons.
 */
open class StyleFormat(
    id: FormatId,
    display: String,
    ext: String,
    private val scss: Boolean,
    private val indented: Boolean = false,
) : Format(
    id,
    display,
    ext,
) {
    private companion object {
        val CALL = Regex("""(?<![@\w$=+-])(?<!@mixin )(?<!@include )(?<!@function )([\w-]+)\(""")
        val FUNCTION = Regex("""@function\s+([\w-]+)""")
        val IMPORT = Regex("""@(?:import|use|forward)\s+["']([^"']+)""")
        val INCLUDE = Regex("""@include\s+([\w-]+)""")
        val MIXIN = Regex("""@mixin\s+([\w-]+)""")
        val NOT_A_FILE = Regex("^(?:[a-z]+:|//|#)")

        // Starts only where a name can start: inside a run of `-`, each position read the rest of the run again, so the
        // time grew with the square of the run. `.block--mod:hover` is no longer a property.
        val PROPERTY = Regex("""(?<![\w-])(--[\w-]++)\s*+:""")
        val PROPERTY_USE = Regex("""var\(\s*(--[\w-]+)""")
        val SASS_INCLUDE = Regex("""(?m)^[ \t]*\+\s*([\w-]+)""")
        val SASS_MIXIN = Regex("""(?m)^[ \t]*=\s*([\w-]+)""")
        val URL = Regex("""url\(\s*["']?([^"')\s]+)""")
        val VARIABLE = Regex("""\$([\w-]+)\s*:""")
        val VARIABLE_USE = Regex("""\$([\w-]+)""")
    }

    override val blockComment = BlockComment("/*", "*/")
    override val lineComment: String? = "//".takeIf { scss }
    override val nameCategories = setOf(
        Cat.VARIABLE,
        Cat.WORD,
        Cat.STRING,
        Cat.DECL,
        Cat.FUNCTION,
    )

    override val rules = listOfNotNull(
        Rule(R.BLOCK, Cat.COMMENT),
        Rule("""(?<!:)//[^\n]*""", Cat.COMMENT).takeIf { scss },
        Rule(R.DQ, Cat.STRING),
        Rule(R.SQ, Cat.STRING),
        Rule(
            """(?<=url\()\s*[^"')\s][^)\s]*""",
            Cat.STRING,
        ),
        Rule("""@[\w-]+""", Cat.KEYWORD),
        Rule(
            """=\s*[\w-]+""",
            Cat.DECL,
            lineStart = true,
        ).takeIf { indented },
        Rule(
            """\+\s*[\w-]+""",
            Cat.FUNCTION,
            lineStart = true,
        ).takeIf { indented },
        Rule("""--[\w-]+""", Cat.VARIABLE),
        Rule("""\$[\w-]+""", Cat.VARIABLE).takeIf { scss },
        Rule("""#[0-9a-fA-F]{3,8}\b""", Cat.CONSTANT),
        Rule("""!important\b""", Cat.KEYWORD),
        Rule(
            """[a-zA-Z-]+(?=\s*:[^;{}\n]*(?:;|}|\n|$))""",
            Cat.KEY,
        ),
        Rule("""[\w-]+(?=\()""", Cat.FUNCTION),
        Rule("""[.#][\w-]+""", Cat.TYPE),
        Rule("""::?[\w-]+""", Cat.META),
        Rule(
            """-?(?:\d+\.?\d*|\.\d+)(?:%|[a-zA-Z]+)?""",
            Cat.NUMBER,
        ),
    )

    override val linker: Linker = object : Linker() {
        override fun links(
            text: CharSequence,
            fileName: String,
        ): Links {
            val decls = mutableListOf<Decl>()
            val refs = mutableListOf<Ref>()
            PROPERTY
                .ranges(text)
                .forEach { (r, n) -> decls += Decl(r, LinkKey("prop:$n")) }
            PROPERTY_USE
                .ranges(text)
                .forEach { (r, n) -> refs += Ref(r, listOf(LinkKey("prop:$n"))) }
            if (scss) {
                val declared = VARIABLE
                    .ranges(text)
                    .toList()
                val declaredAt = declared.mapTo(HashSet()) { it.range }
                declared.forEach { (r, n) -> decls += Decl(r, LinkKey("var:$n")) }
                VARIABLE_USE
                    .ranges(text)
                    .filter { (r, _) -> r !in declaredAt }
                    .forEach { (r, n) -> refs += Ref(r, listOf(LinkKey("var:$n"))) }
                MIXIN
                    .ranges(text)
                    .forEach { (r, n) -> decls += Decl(r, LinkKey("mixin:$n")) }
                INCLUDE
                    .ranges(text)
                    .forEach { (r, n) -> refs += Ref(r, listOf(LinkKey("mixin:$n"))) }
                if (indented) {
                    SASS_MIXIN
                        .ranges(text)
                        .forEach { (r, n) -> decls += Decl(r, LinkKey("mixin:$n")) }
                    SASS_INCLUDE
                        .ranges(text)
                        .forEach { (r, n) -> refs += Ref(r, listOf(LinkKey("mixin:$n"))) }
                }
                FUNCTION
                    .ranges(text)
                    .forEach { (r, n) -> decls += Decl(r, LinkKey("fn:$n")) }
                // calls of @function: not mixin heads (`@mixin card(`, `=rounded(`, `+rounded(`) nor CSS functions
                CALL
                    .ranges(text)
                    .filter { (_, n) -> n !in CSS_FUNCTIONS }
                    .forEach { (r, n) -> refs += Ref(r, listOf(LinkKey("fn:$n"))) }
            }
            val paths = (IMPORT.ranges(text) + URL.ranges(text))
                .filter { (_, p) -> !NOT_A_FILE.containsMatchIn(p) }
                .map { (r, p) -> PathLink(r, LinkPath(p)) }
                .toList()
            return Links(decls, refs, paths)
        }

        /** SCSS partials: `@use "base"` is `_base.scss`. */
        override fun resolvePath(
            file: PsiFile,
            path: LinkPath,
        ): PsiFileSystemItem? {
            super.resolvePath(file, path)?.let { return it }
            if (!scss) return null
            val name = path.name
            val dir = path
                .value
                .removeSuffix(name)
            return listOf(
                "$dir$name.scss",
                "${dir}_$name.scss",
                "$dir$name.sass",
                "${dir}_$name.sass",
                "${dir}_$name",
                "$dir$name/_index.scss",
                "$dir$name/_index.sass",
                "$dir$name.css",
            )
                .firstNotNullOfOrNull { super.resolvePath(file, LinkPath(it)) }
        }

        /** Custom properties are global: every stylesheet of the project, after the file and its imports. */
        override fun scope(file: PsiFile): List<PsiFile> {
            val project = file.project
            val manager = PsiManager.getInstance(project)
            val own = super.scope(file)
            val all = listOf(Css, Scss, Sass)
                .flatMap { f -> FileTypeIndex.getFiles(
                    f.fileType,
                    GlobalSearchScope.projectScope(project),
                ) }
                .sortedBy { it.path }
                .take(500)
                .mapNotNull { manager.findFile(it) }
            return own + all
        }

        /**
         * `@use "base"` names `_base.scss`: the underscore and the extension stay out, unless the path has them.
         * A path with `.css` is plain CSS: the browser reads it as it is.
         */
        override fun writtenName(
            old: LinkPath,
            newName: String,
        ): String {
            val extension = STYLE_EXTENSIONS.firstOrNull(newName::endsWith)
            if (!scss || extension == null || old.name.endsWith(".css")) return newName
            val name = if (STYLE_EXTENSIONS.any(old.name::endsWith)) newName else newName.removeSuffix(extension)
            return if (old.name.startsWith("_")) name else name.removePrefix("_")
        }
    }
}

object Css : StyleFormat(
    FormatId("Css"),
    "CSS",
    "css",
    scss = false,
)

object Sass : StyleFormat(
    FormatId("Sass"),
    "Sass",
    "sass",
    indented = true,
    scss = true,
)

object Scss : StyleFormat(
    FormatId("Scss"),
    "SCSS",
    "scss",
    scss = true,
)

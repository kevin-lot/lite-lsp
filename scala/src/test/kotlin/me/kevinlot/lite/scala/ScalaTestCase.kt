package me.kevinlot.lite.scala

import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.lex
import me.kevinlot.lite.core.parses

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class ScalaTestCase : BasePlatformTestCase() {
    protected companion object {
        const val TOLERATED_ERROR_RATE = 0.02
        val IGNORED_DIRS = setOf(".bloop", ".git", ".metals", "node_modules", "target")
        val MANIFESTS = setOf("build.gradle", "build.gradle.kts", "pom.xml", "settings.gradle", "settings.gradle.kts")
    }

    /** The references of the corpus with their targets, for `LITE_SCALA_TARGETS`. */
    protected val targets = mutableListOf<String>()

    protected val resolve
        get() = MarkedResolve(myFixture, parses = true, single = true)

    protected fun check(vararg files: TestFile) = resolve.check(*files)

    /** Copies [dir] into the test project (the index only knows project files), then tells whether it is over the tolerated error rate. */
    protected fun corpus(
        dir: File,
        folder: String,
    ): Boolean {
        val show = LiteCorpus.show
        val sources = dir
            .walkTopDown()
            .onEnter { it.name !in IGNORED_DIRS }
            .filter(::isSource)
            .toList()
        val copies = sources
            .map { myFixture.addFileToProject("$folder/${it.relativeTo(dir).path}", it.readText()) }
            .filterIsInstance<ScalaFile>()
        val started = System.nanoTime()
        val reports = copies.map { psi ->
            val unknown = tokens(psi.text)
                .firstOrNull { it.type.toString() == "BAD_CHARACTER" }
                ?.let { "unknown character '${it.text}'" }
            val references = PsiTreeUtil
                .findChildrenOfType(psi, ScalaElement::class.java)
                .flatMap { it.references.toList() }
                .filterIsInstance<PsiPolyVariantReference>()
                .filter(::isName)
            val missed = references.filter { it.multiResolve(false).isEmpty() }
            Report(
                error = (firstError(psi) ?: unknown)?.let { "${psi.virtualFile.path}: $it" },
                inImports = references.filter(::inImport),
                missed = missed,
                total = references.size,
            )
        }
        if (System.getenv("LITE_SCALA_TARGETS") != null) targets += copies.flatMap { LiteCorpus.targets(it.virtualFile.path, it) }
        val broken = reports.mapNotNull { it.error }
        val total = reports.sumOf { it.total }
        val missed = reports.flatMap { it.missed }
        val imported = reports.flatMap { it.inImports }
        val frequent = missed
            .groupingBy(::nameOf)
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(40)
            .joinToString(" ") { "${it.key}×${it.value}" }
        val sample = missed
            .shuffled(java.util.Random(1))
            .take(80)
            .map { "${it.element.containingFile.name}: ${nameOf(it)} in ${it.element.text.replace(Regex("\\s+"), " ").take(60)}" }
        val shown = (broken.take(60) + sample)
            .takeIf { show }
            .orEmpty()
        println(
            "scala corpus $dir in ${(System.nanoTime() - started) / 1_000_000} ms: "
            + "${reports.size - broken.size}/${reports.size} files without errors, "
            + "names ${total - missed.size}/$total resolved (project sources only: no JDK, no Scala library, no jars), "
            + "outside imports ${total - imported.size - missed.count { it !in imported }}/${total - imported.size}\n"
            + "most missed: $frequent\n"
            + shown.joinToString("\n"),
        )
        return broken.size > reports.size * TOLERATED_ERROR_RATE
    }

    /** Names declared by the file, in source order. */
    protected fun declared(file: PsiFile): List<String?> = PsiTreeUtil.findChildrenOfType(file, ScalaNamed::class.java).map { it.name }

    protected fun firstError(file: PsiFile) = LiteCorpus.firstError(file)

    protected fun inImport(reference: PsiPolyVariantReference): Boolean {
        return PsiTreeUtil.getParentOfType(reference.element, ScalaImportExpr::class.java) != null
    }

    protected fun isName(reference: PsiPolyVariantReference): Boolean {
        return reference !is ScalaOverrideReference && (reference.element as? ScalaOpRef)?.isSymbolic != true
    }

    protected fun isScala(f: File) = f.extension in setOf("scala", "sc", "sbt")

    protected fun isSource(f: File) = f.isFile && f.length() < 1_000_000 && (isScala(f) || f.name in MANIFESTS)

    protected fun lex(text: String): String {
        return tokens(text)
            .filter { it.type.toString() != "WHITE_SPACE" }
            .joinToString(
                " ",
            ) { (type, token) ->
                when (type.toString()) {
                    "IDENT",
                    "OP",
                    "NUMBER",
                    "CHAR",
                    "SYMBOL",
                    "STRING",
                    "INTERPOLATOR",
                    "ISTRING_BEGIN",
                    "ISTRING_TEXT",
                    "ISTRING_END",
                    "LINE_COMMENT",
                    "BLOCK_COMMENT",
                    "DOC_COMMENT",
                    "SHEBANG",
                    "BAD_CHARACTER" -> "$type<$token>"
                    else -> token
                }
            }
    }

    protected fun nameOf(reference: PsiPolyVariantReference): String = reference.rangeInElement.substring(reference.element.text)

    protected fun one(code: String) = check(TestFile("Main.scala", code))

    @IgnorableReturnValue
    protected fun parses(code: String): PsiFile = parses("Main.scala", code)

    @IgnorableReturnValue
    protected fun parses(
        name: String,
        code: String,
    ) = myFixture.parses(name, code)

    protected fun tokens(text: String) = lex(ScalaLexer(), text)

    /** What the corpus run found in one file. */
    protected data class Report(
        /** The first parse error or unknown character, with the file's path; null when the file parses. */
        val error: String?,
        /** The name references that sit in an import. */
        val inImports: List<PsiPolyVariantReference>,
        /** The name references that resolve to nothing. */
        val missed: List<PsiPolyVariantReference>,
        /** The number of name references. */
        val total: Int,
    )
}

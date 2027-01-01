package me.kevinlot.lite.core

import com.intellij.lexer.Lexer
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiReference
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import java.io.IOException
import java.lang.reflect.Method
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** A token: its type, its text, where it starts and the lexer's state there. */
data class LexedToken(
    val type: IElementType,
    val text: String,
    val start: Int,
    val state: Int,
)

/**
 * What the annotators color in [code] opened as [name], in order: `text:KEY` for the keys starting with [prefix] (left
 * out) and the [others] (kept whole, a key of an embedded language).
 */
fun CodeInsightTestFixture.annotated(
    name: String,
    code: String,
    prefix: String,
    vararg others: String,
): String {
    configureByText(name, code)
    return doHighlighting()
        .filter {
            it.forcedTextAttributesKey?.externalName?.let { key -> key.startsWith(prefix) || key in others } == true
        }
        .sortedBy { it.startOffset }
        .joinToString(
            " ",
        ) { "${it.text}:${it.forcedTextAttributesKey.externalName.removePrefix(prefix)}" }
}

/**
 * Renames the [old] name at `<caret>` of one of the [files] to [new]. A `<ref>` marks each other [old] that the rename
 * changes: the rest of all the files must stay as it is.
 */
fun CodeInsightTestFixture.checkRename(
    old: String,
    new: String,
    vararg files: TestFile,
) {
    val caret = files.singleOrNull { "<caret>" in it.text } ?: error("one file must have the <caret>")
    val marks = Regex("<(?:caret|ref)>")
    files.forEach { addFileToProject(it.path, it.text.replace(marks, "")) }
    configureFromTempProjectFile(caret.path)
    editor
        .caretModel
        .moveToOffset(caret.text.replace("<ref>", "").indexOf("<caret>"))
    renameElementAtCaret(new)
    // One comparison for all the files, so that a failure shows all their differences. A mark that is not before [old]
    // stays, and fails.
    val expected = files.map { TestFile(
        it.path,
        it.text.replace("<caret>$old", new).replace("<ref>$old", new),
    ) }
    val found = files.map { TestFile(it.path, tempPsi(it.path).text) }
    assertEquals(
        expected.joinToString("\n"),
        found.joinToString("\n"),
    )
}

/** [code] opened as [name], which must have no syntax error. */
@IgnorableReturnValue
fun CodeInsightTestFixture.parses(
    name: String,
    code: String,
): PsiFile {
    val file = configureByText(name, code.trimIndent())
    assertNull(LiteCorpus.firstError(file, name))
    return file
}

/**
 * The brackets of [code], opened as [name], that have a rainbow color, each with the number of its color: `(1 [2 ]2
 * )1`.
 */
fun CodeInsightTestFixture.rainbow(
    name: String,
    code: String,
): String {
    return annotated(name, code, "LITE_RAINBOW_").replace(":", "")
}

/** The file at [path] in the project of the test. */
fun CodeInsightTestFixture.tempFile(path: String): VirtualFile {
    return findFileInTempDir(path) ?: error("no file at $path")
}

/** The code of the file at [path] in the project of the test. */
fun CodeInsightTestFixture.tempPsi(path: String): PsiFile {
    return project.psiOf(tempFile(path))
}

/** Runs [check] with [folder] of the project excluded from the IDE, as a build output is. */
fun CodeInsightTestFixture.withExcluded(
    folder: String,
    check: () -> Unit,
) {
    val excluded = tempDirFixture.findOrCreateDir(folder)
    PsiTestUtil.addExcludedRoot(module, excluded)
    try {
        check()
    } finally {
        PsiTestUtil.removeExcludedRoot(module, excluded)
    }
}

/** Runs [check] with [file] on the disk, in the folder above the project of the test. */
fun CodeInsightTestFixture.withFileAbove(
    file: TestFile,
    check: () -> Unit,
) {
    val above = tempFile("").parent ?: error("no folder above the project")
    val path = LinkPath(file.path)
    WriteAction.runAndWait<IOException> {
        VfsUtil
            .createDirectoryIfMissing(above, path.folder)
            .createChildData(this, path.name)
            .setBinaryContent(file.text.toByteArray())
    }
    try {
        check()
    } finally {
        WriteAction.runAndWait<IOException> {
            above
                .findChild(path.value.substringBefore('/'))
                ?.delete(this)
        }
    }
}

/** The code of [file]. */
fun Project.psiOf(file: VirtualFile): PsiFile {
    return PsiManager
        .getInstance(this)
        .findFile(file)
        ?: error("no code for ${file.path}")
}

/** The first [T] in the element. */
inline fun <reified T : PsiElement> PsiElement.firstOf(): T {
    return PsiTreeUtil.findChildOfType(this, T::class.java) ?: error("no ${T::class.java.simpleName} in $text")
}

/** The leaf where [word] starts in the file. */
fun PsiFile.leafAt(word: String): PsiElement {
    return findElementAt(text.indexOf(word)) ?: error("no $word in $text")
}

/** The first match in [text]. */
fun Regex.firstIn(text: String): MatchResult {
    return find(text) ?: error("no match of $pattern in $text")
}

/**
 * The editor re-lexes from the nearest token whose state is 0: lexed again from each such token, [text] must give the
 * same tokens. Returns them, for the checks a language adds.
 */
@IgnorableReturnValue
fun assertRestartsAtState0(
    text: String,
    lexer: () -> Lexer,
): List<LexedToken> {
    val all = lex(lexer(), text)
    assertTrue(
        "no token in state 0",
        all.any { it.state == 0 },
    )
    all.forEachIndexed { i, token ->
        if (token.state == 0) {
            assertEquals(
                "restart at ${token.start}",
                all.drop(i),
                lex(lexer(), text, token.start),
            )
        }
    }
    return all
}

/** The libraries that Lite gives to the IDE for [project]. */
fun attachedLibraries(project: Project): List<LiteLibrary> {
    return AdditionalLibraryRootsProvider
        .EP_NAME
        .extensionList
        .flatMap { it.getAdditionalProjectLibraries(project) }
        .filterIsInstance<LiteLibrary>()
}

/** What Go to Implementation finds for [element], each result as its [label], sorted. */
fun implementations(
    element: PsiElement,
    label: (PsiElement) -> String,
): List<String> {
    return DefinitionsScopedSearch
        .search(element)
        .findAll()
        .map(label)
        .sorted()
}

/** The tokens [lexer] gives [text], lexed from [from] (state 0). */
fun lex(
    lexer: Lexer,
    text: String,
    from: Int = 0,
): List<LexedToken> {
    lexer.start(text, from, text.length, 0)
    return generateSequence {
            lexer
                .tokenType
                ?.let { LexedToken(
                    it,
                    lexer.tokenText,
                    lexer.tokenStart,
                    lexer.state,
                ).also { lexer.advance() } }
        }
        .toList()
}

/** The tokens of [code] the [highlighter] colors, `text:KEY` with [prefix] left out of the key. */
fun lexed(
    highlighter: SyntaxHighlighter,
    code: String,
    prefix: String,
): String {
    return lex(highlighter.highlightingLexer, code)
        .mapNotNull { token ->
            highlighter
                .getTokenHighlights(token.type)
                .firstOrNull()
                ?.let { "${token.text}:${it.externalName.removePrefix(prefix)}" }
        }
        .joinToString(" ")
}

/** Loads the state of [key] in [environments] at once, on this thread. */
fun loadNow(
    environments: LiteEnvironments<*>,
    key: EnvironmentKey,
) {
    methodOf(LiteEnvironments::class.java, "load").invoke(environments, key.value)
}

/**
 * The method [name] of [type], also a private one. The compiler adds `-` and a hash to a name when the method takes a
 * value class.
 */
fun methodOf(
    type: Class<*>,
    name: String,
): Method {
    return type
        .declaredMethods
        .first { it.name.substringBefore('-') == name && !it.isBridge }
        .apply { isAccessible = true }
}

/** The first declaration called [name] in [file]. */
fun named(
    file: PsiFile,
    name: String,
): PsiElement {
    return PsiTreeUtil
        .findChildrenOfType(file, PsiNameIdentifierOwner::class.java)
        .first { it.name == name && it.nameIdentifier != null }
}

/** The reference of [file] that covers [offset], in the innermost element that has one. */
fun referenceAt(
    file: PsiFile,
    offset: Int,
): PsiPolyVariantReference {
    val reference = generateSequence(file.findElementAt(offset)) { it.parent }
        .takeWhile { it !is PsiFile }
        .flatMap { it.references.asSequence() }
        .firstOrNull { it.rangeInElement.shiftRight(it.element.textRange.startOffset).containsOffset(offset) }
    return reference as? PsiPolyVariantReference ?: error("no reference at $offset")
}

/**
 * Marks a load of [key] as running in [loads], as a load that read the files before a change does. The function it
 * gives ends that load: a change that came meanwhile then starts the next load.
 */
fun runningLoad(
    loads: LiteLoads,
    key: EnvironmentKey,
): () -> Unit {
    @Suppress("UNCHECKED_CAST")
    val running = LiteLoads::class.java
        .getDeclaredField("running")
        .apply { isAccessible = true }
        .get(loads) as MutableSet<EnvironmentKey>
    running += key
    val ended = methodOf(LiteLoads::class.java, "ended")
    return { ended.invoke(loads, key.value) }
}

/** What the reference of [file] at [offset] leads to. */
fun targetsAt(
    file: PsiFile,
    offset: Int,
): List<PsiElement> {
    return referenceAt(file, offset)
        .multiResolve(false)
        .mapNotNull { it.element }
}

/**
 * What Find Usages finds for [element] in [scope] (by default the project, without its libraries), each usage as its
 * [label] (by default the name of its file), sorted.
 */
fun usages(
    element: PsiElement,
    scope: SearchScope = GlobalSearchScope.projectScope(element.project),
    label: (PsiReference) -> String = { it.element.containingFile.name },
): List<String> {
    return ReferencesSearch
        .search(element, scope)
        .findAll()
        .map(label)
        .sorted()
}

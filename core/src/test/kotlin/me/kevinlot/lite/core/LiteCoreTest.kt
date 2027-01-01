package me.kevinlot.lite.core

import com.intellij.icons.AllIcons
import com.intellij.lexer.EmptyLexer
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.openapi.fileTypes.UnknownFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PlainTextTokenTypes
import com.intellij.psi.PsiBinaryFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPlainTextFile
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.IdempotenceChecker
import com.intellij.util.IncorrectOperationException
import com.intellij.util.indexing.FileContentImpl
import com.intellij.util.indexing.ID
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class LiteCoreTest : BasePlatformTestCase() {
    private val layout = ProjectLayout(
        moduleManifests = listOf("module.toml"),
        outputDirs = setOf("dist", "out"),
        rootManifests = listOf("root.toml"),
    )

    @Test
    fun `a commenter gives the comment texts of its language`() {
        val commenter = LiteCommenter("#", null)
        assertEquals("#", commenter.lineCommentPrefix)
        assertNull(commenter.blockCommentPrefix)
        assertNull(commenter.blockCommentSuffix)
        val cStyle = LiteCStyleCommenter()
        assertEquals("//", cStyle.lineCommentPrefix)
        assertEquals("/*", cStyle.blockCommentPrefix)
        assertEquals("*/", cStyle.blockCommentSuffix)
    }

    @Test
    fun `a file of the project is not a library`() {
        val oracle = object : LibraryOracle {
            override fun tracker(e: PsiElement): ModificationTracker {
                return ModificationTracker.NEVER_CHANGED
            }
        }
        assertFalse(oracle.isLibrary(myFixture.addFileToProject("ws/a.txt", "x")))
    }

    @Test
    fun `a file that is not on the disk has no root there`() {
        file("ws/root.toml")
        assertEquals(
            ProjectRoot("/src/ws"),
            layout.diskRootOf(project, file("ws/a.txt")),
        )
        assertNull(layout.diskRootOf(project, LightVirtualFile("a.txt")))
    }

    @Test
    fun `a file type loads its icon from the resources`() {
        assertEquals(24, IconsFileType.icon.iconWidth)
        assertEquals("Icons", IconsFileType.displayName)
    }

    @Test
    fun `a file type takes the display name of its language and the text icon when it has none`() {
        assertEquals("notes", NotesFileType.defaultExtension)
        assertEquals("Notes", NotesFileType.description)
        assertEquals(
            PlainTextLanguage.INSTANCE.displayName,
            NotesFileType.displayName,
        )
        assertSame(
            AllIcons.FileTypes.Text,
            NotesFileType.icon,
        )
        assertEquals("Notes (Lite)", NotesFileType.name)
    }

    @Test
    fun `a manifest over the size limit is not read`() {
        val dir = com.intellij.openapi.util.io.FileUtil.createTempDirectory("lite", null)
        val small = java
            .io
            .File(dir, "small.json")
            .apply { writeText("{}") }
        val huge = java
            .io
            .File(dir, "huge.json")
        java
            .io
            .RandomAccessFile(huge, "rw")
            .use { it.setLength(LiteFiles.MAX_BYTES + 1) }
        assertEquals(
            Outcome.Ok("{}"),
            LiteFiles.readText(small),
        )
        assertEquals(
            Outcome.Err(LiteFailure.TooLarge(
                FilePath(huge.path),
            )),
            LiteFiles.readText(huge),
        )
        assertEquals(
            Outcome.Err(LiteFailure.NoRegularFile(
                FilePath(dir.path),
            )),
            LiteFiles.readText(dir),
        )
    }

    @Test
    fun `a restricted local scope stays as it is`() {
        val file = myFixture.configureByText("notes.txt", "text")
        val local = LocalSearchScope(file)
        val restricted = restrictedScope(local, UnknownFileType.INSTANCE)
        assertSame(local, restricted)
    }

    @Test
    fun `a restricted scope keeps only the files of its type`() {
        val file = myFixture
            .configureByText("notes.txt", "text")
            .virtualFile
        val all = GlobalSearchScope.projectScope(project)
        val text = restrictedScope(all, PlainTextFileType.INSTANCE) as GlobalSearchScope
        val other = restrictedScope(all, UnknownFileType.INSTANCE) as GlobalSearchScope
        assertTrue(text.contains(file))
        assertFalse(other.contains(file))
    }

    @Test
    fun `cache dependencies of library code leave out the PSI counter`() {
        val element: PsiElement = myFixture.configureByText("a.txt", "x")
        val ofProject = LiteCache.dependencies(element, oracle(library = false))
        val ofLibrary = LiteCache.dependencies(element, oracle(library = true))
        assertEquals(3, ofProject.size)
        assertTrue(PsiModificationTracker.MODIFICATION_COUNT in ofProject)
        assertEquals(
            ofProject.filter { it != PsiModificationTracker.MODIFICATION_COUNT },
            ofLibrary.toList(),
        )
    }

    @Test
    fun `cached value of library code survives a change of the project`() {
        IdempotenceChecker.disableRandomChecksUntil(testRootDisposable)
        val element: PsiElement = myFixture.configureByText("a.txt", "x")
        val key = Key.create<CachedValue<Int>>("test.library")
        val runs = AtomicInteger()

        fun value(): Int {
            return LiteCache.cached(
                element,
                key,
                oracle(library = true),
            ) { runs.incrementAndGet() }
        }
        assertEquals(1, value())
        psiManager.dropPsiCaches()
        assertEquals(1, value())
    }

    @Test
    fun `cached value of project code is computed again after a change`() {
        IdempotenceChecker.disableRandomChecksUntil(testRootDisposable)
        val element: PsiElement = myFixture.configureByText("a.txt", "x")
        val key = Key.create<CachedValue<Int>>("test.project")
        val runs = AtomicInteger()

        fun value(): Int {
            return LiteCache.cached(
                element,
                key,
                oracle(library = false),
            ) { runs.incrementAndGet() }
        }
        assertEquals(1, value())
        assertEquals(1, value())
        psiManager.dropPsiCaches()
        assertEquals(2, value())
    }

    @Test
    fun `color keys keep the prefix of their language`() {
        val colors = object : LiteColors("NOTES") {
            val keyword = key(
                "KEYWORD",
                DefaultLanguageHighlighterColors.KEYWORD,
            )
        }
        assertEquals(
            "NOTES_KEYWORD",
            colors.keyword.externalName,
        )
        assertSame(
            DefaultLanguageHighlighterColors.KEYWORD,
            colors.keyword.fallbackAttributeKey,
        )
    }

    /** A computation that needs its own cached result gets the fallback instead of re-entering the cache. */
    @Test
    fun `cyclic cached computation returns fallback`() {
        val element: PsiElement = myFixture.configureByText("a.txt", "x")
        val oracle = object : LibraryOracle {
            override fun isLibrary(e: PsiElement): Boolean {
                return false
            }

            override fun tracker(e: PsiElement): ModificationTracker {
                return ModificationTracker.NEVER_CHANGED
            }
        }
        val key = Key.create<CachedValue<Int>>("test.cycle")

        fun compute(): Int {
            return LiteCache.cachedNonRecursive(
                element,
                key,
                oracle,
                onCycle = -1,
            ) { compute() + 1 }
        }
        assertEquals(0, compute())
    }

    /**
     * A reference met again while it resolves gets nothing there; what was computed above that cut is computed again
     * later.
     */
    @Test
    fun `cyclic resolution is cut and only kept below the cut`() {
        val element: PsiElement = myFixture.configureByText("a.txt", "x")

        fun reference(): PsiReferenceBase<PsiElement> {
            return object : PsiReferenceBase<PsiElement>(element) {
                override fun resolve(): PsiElement? {
                    return null
                }
            }
        }
        val a = reference()
        val b = reference()
        val found = arrayOf<ResolveResult>(PsiElementResolveResult(element))
        val runs = mutableListOf<String>()

        fun resolveB(): Array<ResolveResult> {
            return LiteResolveCache.resolve(
                project,
                b,
            ) {
                runs += "b"
                LiteResolveCache
                    .resolve(
                        project,
                        a,
                    ) { error("a is already resolving or known") }
                    .ifEmpty { found }
            }
        }

        fun resolveA(): Array<ResolveResult> {
            return LiteResolveCache.resolve(project, a) {
                runs += "a"
                resolveB()
            }
        }
        assertSame(found, resolveA())
        assertSame(found, resolveA())
        assertEquals(listOf("a", "b"), runs)
        assertSame(found, resolveB())
        assertSame(found, resolveB())
        assertEquals(listOf("a", "b", "b"), runs)
    }

    @Test
    fun `find usages provider describes declarations only`() {
        val file = myFixture.configureByText("a.txt", "x")
        val provider = object : LiteFindUsagesProvider(
            { EmptyLexer() },
            TokenSet.EMPTY,
            TokenSet.EMPTY,
            TokenSet.EMPTY,
        ) {
            override fun isDeclaration(element: PsiElement): Boolean {
                return element is PsiFile
            }

            override fun kindOf(element: PsiElement): String {
                return "document"
            }
        }
        assertTrue(provider.canFindUsagesFor(file))
        assertFalse(provider.canFindUsagesFor(file.firstChild))
        assertEquals("document", provider.getType(file))
        assertEquals(
            "a.txt",
            provider.getDescriptiveName(file),
        )
        assertEquals(
            "a.txt",
            provider.getNodeText(file, true),
        )
        assertEquals(
            "",
            provider.getDescriptiveName(file.firstChild),
        )
        assertNull(provider.getHelpId(file))
    }

    @Test
    fun `first lookup that finds something wins`() {
        val element: PsiElement = myFixture.configureByText("a.txt", "x")
        assertEquals(
            listOf(element),
            firstFound(
                { emptyList() },
                { listOf(element) },
                { error("not reached") },
            ),
        )
        assertEmpty(firstFound({ emptyList() }))
    }

    @Test
    fun `in-place rename of a local element is off unless the language allows it`() {
        val element = myFixture.configureByText("a.txt", "x")
        val support = LiteRefactoringSupport(member = { it is PsiFile })
        assertFalse(support.isInplaceRenameAvailable(element, null))
        assertTrue(support.isMemberInplaceRenameAvailable(element, null))
    }

    @Test
    fun `included files come once, the nearest first, and only when asked for`() {
        val (start, near, other, far) = listOf("start", "near", "other", "far")
            .map { myFixture.addFileToProject("$it.txt", "") }
        val includes = mapOf(
            start to listOf(near, other),
            near to listOf(far, start),
            other to listOf(near),
            far to listOf(far),
        )
        val asked = mutableListOf<PsiFile>()
        val files = start.withIncluded { file -> includes.getValue(file).also { asked += file } }
        assertEquals(
            listOf(start, near),
            files.take(2).toList(),
        )
        assertEquals(listOf(start), asked)
        assertEquals(
            listOf(start, near, other, far),
            files.toList(),
        )
    }

    @Test
    fun `keys index maps a file of its class to its keys`() {
        val words = object : LiteKeysIndex<PsiPlainTextFile>(
            PlainTextFileType.INSTANCE,
            PsiPlainTextFile::class.java,
        ) {
            override fun getName(): ID<String, Void> {
                return error("not registered")
            }

            override fun keys(file: PsiPlainTextFile): List<String> {
                return file
                    .text
                    .split(' ')
            }
        }
        val never = object : LiteKeysIndex<PsiBinaryFile>(
            PlainTextFileType.INSTANCE,
            PsiBinaryFile::class.java,
        ) {
            override fun getName(): ID<String, Void> {
                return error("not registered")
            }

            override fun keys(file: PsiBinaryFile): List<String> {
                return listOf("unreachable")
            }
        }
        val content = FileContentImpl.createByFile(
            myFixture.addFileToProject("a.txt", "circle square circle").virtualFile,
            project,
        )
        assertEquals(
            setOf("circle", "square"),
            words.indexer.map(content).keys,
        )
        assertEmpty(never.indexer.map(content).keys)
        assertTrue(words.inputFilter.acceptInput(content.file))
        assertTrue(words.dependsOnFileContent())
    }

    @Test
    fun `leaf is renamed in place, and a missing name is an error`() {
        val file = myFixture.configureByText("a.txt", "circle")
        assertTrue(file.firstChild.isA(PlainTextTokenTypes.PLAIN_TEXT))
        assertFalse(file.isA(PlainTextTokenTypes.PLAIN_TEXT))
        assertFalse(null.isA(PlainTextTokenTypes.PLAIN_TEXT))
        WriteCommandAction.runWriteCommandAction(
            project,
        ) { file.firstChild.renameLeaf("square") }
        assertEquals("square", file.text)
        failsToRename(null)
        failsToRename(file)
    }

    @Test
    fun `library roots change is published where the model may change`() {
        val seen = mutableListOf<String>()
        project
            .messageBus
            .connect(testRootDisposable)
            .subscribe(
                com.intellij.openapi.roots.AdditionalLibraryRootsListener.TOPIC,
                com.intellij.openapi.roots.AdditionalLibraryRootsListener { name, _, _, _ -> seen += name.orEmpty() },
            )
        LiteLibraryRoots.changed(
            project,
            "Lite",
            emptyList(),
            listOf(myFixture.tempDirFixture.findOrCreateDir("lib")),
            LibraryId("lite-test"),
        )
        com.intellij.testFramework.PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        assertEquals(listOf("Lite"), seen)
        val guard = com.intellij.openapi.application.TransactionGuard.getInstance()
        assertTrue(guard.isWriteSafeModality(LiteLibraryRoots.modality))
        assertFalse(guard.isWriteSafeModality(com.intellij.openapi.application.ModalityState.any()))
    }

    @Test
    fun `local use scope is the container alone`() {
        val file = myFixture.configureByText("a.txt", "x")
        assertNull(localUseScope(null))
        assertEquals(
            LocalSearchScope(file),
            localUseScope(file),
        )
    }

    @Test
    fun `lookup scope of an element is its project, plus what the oracle calls a library`() {
        file("ws/root.toml")
        val element = myFixture.addFileToProject("ws/a.txt", "x")
        val scope = layout.scopeOf(
            element,
            Key.create("test.scope"),
            oracle(library = false),
        )
        assertEquals(
            LiteProjectScope.create(project, layout, element.virtualFile),
            scope,
        )
        assertTrue(scope.contains(element.virtualFile))
        assertTrue(scope.contains(file("other/vendored.txt")))
        assertFalse(scope.contains(file("other/b.txt")))
        assertFalse(layout.scopeOf(element, Key.create("test.scope.plain")).contains(file("third/vendored.txt")))
    }

    @Test
    fun `names validator`() {
        val v = object : LiteNamesValidator(setOf("fun", "val")) {
            override fun isEscapedName(name: String): Boolean {
                return name == "`fun`"
            }
        }
        assertTrue(v.isIdentifier("hello_1", null))
        assertFalse(v.isIdentifier("1abc", null))
        assertFalse(v.isIdentifier("fun", null))
        assertTrue(v.isIdentifier("`fun`", null))
        assertFalse(v.isIdentifier("_", null))
        assertTrue(v.isKeyword("val", null))
    }

    @Test
    fun `names validator without escaping`() {
        val v = LiteNamesValidator(setOf("fun"))
        assertTrue(v.isIdentifier("_private", null))
        assertTrue(v.isIdentifier("café2", null))
        assertFalse(v.isIdentifier("", null))
        assertFalse(v.isIdentifier("a-b", null))
        assertFalse(v.isIdentifier("a b", null))
        assertFalse(v.isIdentifier("`fun`", null))
        assertFalse(v.isKeyword("Fun", null))
    }

    @Test
    fun `project root is the nearest root manifest, before any module manifest`() {
        file("ws/root.toml")
        file("ws/sub/module.toml")
        file("ws/inner/root.toml")
        val inner = file("ws/inner/b.txt")
        assertEquals(
            ProjectRoot("/src/ws"),
            layout.rootOf(project, file("ws/sub/deep/a.txt")),
        )
        assertEquals(
            ProjectRoot("/src/ws/inner"),
            layout.rootOf(project, inner),
        )
        assertEquals(
            ProjectRoot("/src/ws/inner"),
            layout.rootOf(project, inner.parent),
        )
        assertNull(layout.rootOf(project, null))
    }

    @Test
    fun `project root of a content root inside another`() {
        file("ws/root.toml")
        file("ws/sub/module.toml")
        val source = file("ws/sub/src/main/a.txt")
        val alone = file("alone/lib/b.txt")
        val roots = listOf("ws/sub", "ws/sub/src/main", "alone/lib").map(myFixture::findFileInTempDir)
        roots.forEach { PsiTestUtil.addContentRoot(module, it) }
        try {
            assertEquals(
                ProjectRoot("/src/ws"),
                layout.rootOf(project, source),
            )
            assertEquals(
                ProjectRoot("/src/alone/lib"),
                layout.rootOf(project, alone),
            )
        } finally {
            roots.forEach { PsiTestUtil.removeContentEntry(module, it) }
        }
    }

    @Test
    fun `project root of a content root that is a file`() {
        // out of the folder that the tests have open
        val home = FileUtil.createTempDirectory("lite", null)
        File(home, "root.toml").writeText("")
        val text = File(home, "tools/a.txt")
        FileUtil.writeToFile(text, "")
        val script = VfsUtil.findFileByIoFile(text, true) ?: error("no file at $text")
        PsiTestUtil.addContentRoot(module, script)
        try {
            assertEquals(
                ProjectRoot(script.path),
                layout.rootOf(project, script),
            )
        } finally {
            PsiTestUtil.removeContentEntry(module, script)
        }
    }

    @Test
    fun `project root without a root manifest is the module, then the highest marked folder, then the content root`() {
        file("mod/module.toml")
        myFixture
            .tempDirFixture
            .findOrCreateDir("repo/.git")
        assertEquals(
            ProjectRoot("/src/mod"),
            layout.rootOf(project, file("mod/deep/a.txt")),
        )
        assertEquals(
            ProjectRoot("/src/marked"),
            layout.rootOf(
                project,
                file("marked/src/pkg/src/b.txt"),
            ),
        )
        assertEquals(
            ProjectRoot("/src/repo"),
            layout.rootOf(project, file("repo/lib/c.txt")),
        )
        myFixture
            .tempDirFixture
            .createFile("tree/.git")
        assertEquals(
            ProjectRoot("/src/tree"),
            layout.rootOf(project, file("tree/lib/e.txt")),
        )
        assertEquals(
            ProjectRoot("/src"),
            layout.rootOf(project, file("plain/d.txt")),
        )
    }

    @Test
    fun `project scope keeps the project, minus its outputs, plus the libraries`() {
        file("ws/root.toml")
        val scope = LiteProjectScope.create(
            project,
            layout,
            file("ws/a.txt"),
        ) { it.name == "vendored.txt" }
        assertTrue(scope.contains(file("ws/lib/b.txt")))
        assertFalse(scope.contains(file("ws/out/c.txt")))
        assertFalse(scope.contains(file("ws/lib/dist/d.txt")))
        assertFalse(scope.contains(file("other/e.txt")))
        assertFalse(scope.contains(file("wsx/f.txt")))
        assertTrue(scope.contains(file("other/vendored.txt")))
        assertTrue(scope.isSearchInLibraries)
    }

    @Test
    fun `project scope of a file inside an output dir also sees that dir`() {
        file("ws/root.toml")
        val scope = LiteProjectScope.create(
            project,
            layout,
            file("ws/out/gen/a.txt"),
        )
        assertTrue(scope.contains(file("ws/out/b.txt")))
        assertTrue(scope.contains(file("ws/c.txt")))
        assertFalse(scope.contains(file("ws/dist/d.txt")))
    }

    @Test
    fun `project scopes of one project are equal`() {
        file("ws/root.toml")
        file("other/root.toml")
        val scope: GlobalSearchScope = LiteProjectScope.create(project, layout, file("ws/a.txt"))
        val same = LiteProjectScope.create(project, layout, file("ws/deep/b.txt"))
        assertEquals(scope, same)
        assertEquals(scope.hashCode(), same.hashCode())
        assertFalse(scope == LiteProjectScope.create(project, layout, file("other/c.txt")))
        assertFalse(scope == LiteProjectScope.create(
            project,
            layout,
            file("ws/out/gen/d.txt"),
        ))
        assertEquals("Lite project /src/ws", scope.toString())
    }

    @Test
    fun `reference has the range of its name, distinct targets and the first of them as result`() {
        val file = myFixture.configureByText("a.txt", "circle")

        fun reference(
            name: PsiElement?,
            vararg targets: PsiElement,
        ): LiteReference<PsiFile> {
            return object : LiteReference<PsiFile>(file, { name }) {
                override fun resolveTargets(): List<PsiElement> {
                    return targets.toList()
                }

                override fun written(
                    nameToken: PsiElement,
                    newName: String,
                ): String? {
                    return null
                }
            }
        }
        val several = reference(
            file.firstChild,
            file,
            file.firstChild,
            file,
        )
        assertEquals(
            file.firstChild.textRange,
            several.rangeInElement,
        )
        assertEquals(
            listOf(file, file.firstChild),
            several.multiResolve(false).map { it.element },
        )
        assertSame(file, several.resolve())
        assertSame(
            file,
            several.handleElementRename("square"),
        )
        assertEquals("circle", file.text)
        val nameless = reference(null)
        assertTrue(nameless.rangeInElement.isEmpty)
        assertNull(nameless.resolve())
        assertSame(
            file,
            nameless.handleElementRename("square"),
        )
        assertEmpty(nameless.variants)
    }

    @Test
    fun `rename a path changes its last segment`() {
        assertEquals(
            "../docs/install.md",
            renamedPath("../docs/setup.md"),
        )
        assertEquals("/install.md", renamedPath("/setup.md"))
        assertEquals("install.md", renamedPath("setup.md"))
        assertEquals(
            "'docs/install.md'",
            renamedPath(
                "'docs/setup.md'",
                range = TextRange(1, 14),
            ),
        )
    }

    @Test
    fun `rename a path keeps its extension out`() {
        assertEquals(
            "docs/install",
            renamedPath("docs/setup", omittedExtension = ".md"),
        )
        assertEquals(
            "docs/install.md",
            renamedPath(
                "docs/setup.md",
                omittedExtension = ".md",
            ),
        )
    }

    @Test
    fun `rename in a part of a token keeps the rest`() {
        val file = myFixture.configureByText("a.txt", "\$circle!")
        WriteCommandAction.runWriteCommandAction(
            project,
        ) { file.firstChild.renameLeaf("square", TextRange(1, 7)) }
        assertEquals("\$square!", file.text)
    }

    @Test
    fun `rename through a reference writes the new name`() {
        val file = myFixture.configureByText("a.txt", "circle")
        val reference = object : LiteReference<PsiFile>(file, { file.firstChild }) {
            override fun resolveTargets(): List<PsiElement> {
                return emptyList<PsiElement>()
            }
        }
        WriteCommandAction.runWriteCommandAction(
            project,
        ) { reference.handleElementRename("square") }
        assertEquals("square", file.text)
    }

    @Test
    fun `resolve cache is dropped on a PSI change`() {
        val element: PsiElement = myFixture.configureByText("a.txt", "x")
        val reference = object : PsiReferenceBase<PsiElement>(element) {
            override fun resolve(): PsiElement? {
                return null
            }
        }
        val runs = AtomicInteger()
        val found = arrayOf<ResolveResult>(PsiElementResolveResult(element))

        fun resolve(): Array<ResolveResult> {
            return LiteResolveCache.resolve(
                project,
                reference,
            ) { found.copyOf().also { runs.incrementAndGet() } }
        }
        assertSame(resolve(), resolve())
        assertEquals(1, runs.get())
        psiManager.dropPsiCaches()
        assertSame(element, resolve().single().element)
        assertEquals(2, runs.get())
    }

    @Test
    fun `the project of an excluded file is never above the open folder`() {
        val file = myFixture
            .addFileToProject("out/a.txt", "")
            .virtualFile
        PsiTestUtil.addExcludedRoot(module, file.parent)
        try {
            assertEquals(
                ProjectRoot("/src"),
                ProjectLayout(
                    outputDirs = emptySet(),
                    rootManifests = listOf("none.toml"),
                ).rootOf(project, file),
            )
        } finally {
            PsiTestUtil.removeExcludedRoot(module, file.parent)
        }
    }

    private fun failsToRename(name: PsiElement?) {
        assertThrows(
            IncorrectOperationException::class.java,
        ) { name.renameLeaf("square") }
        assertThrows(
            IncorrectOperationException::class.java,
        ) { name.renamePath("square") }
    }

    @IgnorableReturnValue
    private fun file(path: String): VirtualFile {
        return myFixture
            .addFileToProject(path, "")
            .virtualFile
    }

    private fun oracle(library: Boolean): LibraryOracle {
        return object : LibraryOracle {
            override fun isLibrary(e: PsiElement): Boolean {
                return library
            }

            override fun isLibraryFile(
                project: Project,
                file: VirtualFile,
            ): Boolean {
                return file.name == "vendored.txt"
            }

            override fun tracker(e: PsiElement): ModificationTracker {
                return ModificationTracker.NEVER_CHANGED
            }
        }
    }

    /** A file whose text is [path], after a rename to `install.md`. */
    private fun renamedPath(
        path: String,
        omittedExtension: String? = null,
        range: TextRange? = null,
    ): String {
        val file = myFixture.configureByText("a.txt", path)
        WriteCommandAction.runWriteCommandAction(
            project,
        ) { file.firstChild.renamePath("install.md", range, omittedExtension) }
        return file.text
    }

    private object IconsFileType : LiteFileType(
        PlainTextLanguage.INSTANCE,
        description = "Icons",
        displayName = "Icons",
        extension = "icons",
        icon = "/icons/test.svg",
        name = "Icons (Lite)",
        secondary = true,
    )

    private object NotesFileType : LiteFileType(
        PlainTextLanguage.INSTANCE,
        description = "Notes",
        extension = "notes",
        name = "Notes (Lite)",
        secondary = true,
    )
}

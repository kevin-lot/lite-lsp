package me.kevinlot.lite.core

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class LiteEnvironmentsTest : BasePlatformTestCase() {
    private companion object {
        const val PARTIAL = "partial"
    }

    @Test
    fun `a change loads only the keys that a load started for`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        subject.ensureLoadedFor(file)
        subject.reload(listOf(
            FilePath(file.path),
            FilePath("/p/other.txt"),
        ))
        assertEquals(
            listOf(keyOf(file), keyOf(file)),
            subject.reads,
        )
    }

    @Test
    fun `a dropped key loses its state and loads again when its manifest changes`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        subject.ensureLoadedFor(file)
        val before = subject.modificationTracker.modificationCount
        subject.answer = { Outcome.Ok(subject.dropForTest(it)) }
        subject.reload(listOf(FilePath(file.path)))
        assertEmpty(subject.states.keys)
        assertTrue(subject.modificationTracker.modificationCount > before)
        subject.answer = { Outcome.Ok("back") }
        subject.reload(listOf(FilePath(file.path)))
        assertEquals(
            mapOf(keyOf(file) to "back"),
            subject.states,
        )
    }

    @Test
    fun `a dropped state loads the keys of the open files`() {
        val subject = Subject(project)
        val covered = myFixture
            .addFileToProject("p/a.txt", "")
            .virtualFile
        val open = myFixture
            .configureByText("b.txt", "")
            .virtualFile
        subject.ensureLoadedFor(covered)
        subject.answer = { Outcome.Ok(subject.dropForTest(it)) }
        subject.reload(listOf(FilePath(covered.path)))
        assertEquals(
            listOf(
                keyOf(covered),
                keyOf(covered),
                keyOf(open),
            ),
            subject.reads,
        )
    }

    @Test
    fun `a file loads its key one time`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        val other = myFixture
            .configureByText("b.md", "")
            .virtualFile
        subject.ensureLoadedFor(file)
        subject.ensureLoadedFor(file)
        subject.ensureLoadedFor(other)
        assertEquals(listOf(keyOf(file)), subject.reads)
        assertEquals(
            mapOf(keyOf(file) to "state of ${file.path}"),
            subject.states,
        )
    }

    @Test
    fun `a folder that is gone loads the keys in it again`() {
        val subject = Subject(project)
        val file = myFixture
            .addFileToProject("p/a.txt", "")
            .virtualFile
        val beside = myFixture
            .addFileToProject("pp/a.txt", "")
            .virtualFile
        subject.ensureLoadedFor(file)
        subject.ensureLoadedFor(beside)
        subject.removed(listOf(FilePath(file.parent.path)))
        assertEquals(
            listOf(keyOf(file), keyOf(beside), keyOf(file)),
            subject.reads,
        )
    }

    @Test
    fun `a forgotten key loads again for its next file`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        subject.ensureLoadedFor(file)
        subject.forgetForTest(keyOf(file))
        subject.ensureLoadedFor(file)
        assertEquals(
            listOf(keyOf(file), keyOf(file)),
            subject.reads,
        )
    }

    @Test
    fun `a key forgotten during its load loads again after it`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        // the first load forgets its key, as a load that waits for the user does, and a file opens before it ends
        subject.answer = { key ->
            subject.answer = { Outcome.Ok("second") }
            subject.forgetForTest(key)
            subject.ensureLoadedFor(file)
            Outcome.Ok(null)
        }
        subject.ensureLoadedFor(file)
        assertEquals(
            mapOf(keyOf(file) to "second"),
            subject.states,
        )
    }

    /**
     * The platform asks for the libraries where it refuses a refresh: only the load can find a folder made outside the
     * IDE.
     */
    @Test
    fun `a library made outside the IDE is found by the load`() {
        val subject = Subject(project)
        val provider = object : LiteLibraryRootsProvider({ subject }) {}
        val base = FileUtil.createTempDirectory("lite", null)
        val files = LocalFileSystem.getInstance()
        files
            .refreshAndFindFileByIoFile(base)
            ?.children
        val made = File(base, "made").apply { mkdirs() }
        subject.libraryPaths = listOf(LibraryRoot(made.path))
        assertEmpty(provider.getAdditionalProjectLibraries(project))
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        subject.ensureLoadedFor(file)
        val root = files.findFileByIoFile(made) ?: error("no folder at $made")
        assertEquals(
            listOf(LiteLibrary("Test", listOf(root))),
            provider.getAdditionalProjectLibraries(project),
        )
    }

    @Test
    fun `a load that fails keeps the old state and starts again on a change or for the next file`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        subject.ensureLoadedFor(file)
        subject.answer = { Outcome.Ok(null) }
        subject.reload(listOf(FilePath(file.path)))
        assertEquals(
            mapOf(keyOf(file) to "state of ${file.path}"),
            subject.states,
        )
        subject.answer = { Outcome.Err(LiteFailure.ParseJson(
            "a broken manifest",
        )) }
        subject.reload(listOf(FilePath(file.path)))
        subject.ensureLoadedFor(file)
        assertEquals(
            mapOf(keyOf(file) to "state of ${file.path}"),
            subject.states,
        )
        subject.answer = { Outcome.Ok("new") }
        subject.reload(listOf(FilePath(file.path)))
        assertEquals(
            mapOf(keyOf(file) to "new"),
            subject.states,
        )
        subject.ensureLoadedFor(file)
        assertEquals(5, subject.reads.size)
    }

    @Test
    fun `a load that gives no state starts again for the next file`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        subject.answer = { Outcome.Ok(null) }
        subject.ensureLoadedFor(file)
        subject.answer = { Outcome.Ok("now") }
        subject.ensureLoadedFor(file)
        subject.ensureLoadedFor(file)
        assertEquals(
            mapOf(keyOf(file) to "now"),
            subject.states,
        )
        assertEquals(2, subject.reads.size)
    }

    @Test
    fun `a state that is not whole stays and starts its load again for the next file`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        subject.answer = { Outcome.Ok(PARTIAL) }
        subject.ensureLoadedFor(file)
        assertEquals(
            mapOf(keyOf(file) to PARTIAL),
            subject.states,
        )
        subject.answer = { Outcome.Ok("whole") }
        subject.ensureLoadedFor(file)
        subject.ensureLoadedFor(file)
        assertEquals(
            mapOf(keyOf(file) to "whole"),
            subject.states,
        )
        assertEquals(2, subject.reads.size)
    }

    @Test
    fun `the clear of a test forgets the states and loads the keys again`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        subject.ensureLoadedFor(file)
        subject.clearForTests()
        assertEmpty(subject.states.keys)
        subject.ensureLoadedFor(file)
        assertEquals(
            listOf(keyOf(file), keyOf(file)),
            subject.reads,
        )
    }

    @Test
    fun `the tracker moves only when the states changed`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        val before = subject.modificationTracker.modificationCount
        subject.ensureLoadedFor(file)
        val after = subject.modificationTracker.modificationCount
        assertTrue(after > before)
        subject.changes = false
        subject.reload(listOf(FilePath(file.path)))
        assertEquals(
            after,
            subject.modificationTracker.modificationCount,
        )
    }

    private fun keyOf(file: VirtualFile): EnvironmentKey {
        return EnvironmentKey(file.path)
    }

    /** An environment whose keys are the paths of `.txt` files, loaded on the calling thread. */
    private class Subject(
        project: Project,
    ) : LiteEnvironments<String>(
        project,
        "Test",
        LibraryId("lite-test"),
        { it.run() },
    ) {
        val reads = mutableListOf<EnvironmentKey>()
        var answer: (EnvironmentKey) -> Outcome<String?, LiteFailure> = { Outcome.Ok("state of $it") }
        var changes = true
        var libraryPaths: List<LibraryRoot> = emptyList()

        val states: Map<EnvironmentKey, String>
            get() {
                return loaded
            }

        fun dropForTest(key: EnvironmentKey): String? {
            drop(key)
            return null
        }

        fun forgetForTest(key: EnvironmentKey) {
            forget(key)
        }

        override fun isWhole(state: String): Boolean {
            return state != PARTIAL
        }

        override fun keyOf(file: VirtualFile): EnvironmentKey? {
            return file
                .path
                .takeIf { it.endsWith(".txt") }
                ?.let(::EnvironmentKey)
        }

        override fun libraries(find: (VfsUrl) -> VirtualFile?): List<LiteLibrary> {
            return listOfNotNull(LiteLibrary.of(
                "Test",
                libraryPaths.mapNotNull { find(it.url) },
            ))
        }

        override fun read(key: EnvironmentKey): Outcome<String?, LiteFailure> {
            reads += key
            return answer(key)
        }

        override fun staleKeys(
            changed: Collection<FilePath>,
            keys: Set<EnvironmentKey>,
        ): Collection<EnvironmentKey> {
            return changed
                .map { EnvironmentKey(it.value) }
                .filter { it in keys }
        }

        override fun updated(): Boolean {
            return changes
        }
    }
}

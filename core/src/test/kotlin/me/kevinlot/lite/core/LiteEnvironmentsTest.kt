package me.kevinlot.lite.core

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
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
        subject.reload(listOf(file.path, "/p/other.txt"))
        assertEquals(listOf(file.path, file.path), subject.reads)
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
        subject.reload(listOf(file.path))
        assertEmpty(subject.states.keys)
        assertTrue(subject.modificationTracker.modificationCount > before)
        subject.answer = { Outcome.Ok("back") }
        subject.reload(listOf(file.path))
        assertEquals(mapOf(file.path to "back"), subject.states)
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
        subject.reload(listOf(covered.path))
        assertEquals(listOf(covered.path, covered.path, open.path), subject.reads)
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
        assertEquals(listOf(file.path), subject.reads)
        assertEquals(mapOf(file.path to "state of ${file.path}"), subject.states)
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
        subject.removed(listOf(file.parent.path))
        assertEquals(listOf(file.path, beside.path, file.path), subject.reads)
    }

    @Test
    fun `a forgotten key loads again for its next file`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        subject.ensureLoadedFor(file)
        subject.forgetForTest(file.path)
        subject.ensureLoadedFor(file)
        assertEquals(listOf(file.path, file.path), subject.reads)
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
        assertEquals(mapOf(file.path to "second"), subject.states)
    }

    @Test
    fun `a load that fails keeps the old state and starts again on a change or for the next file`() {
        val subject = Subject(project)
        val file = myFixture
            .configureByText("a.txt", "")
            .virtualFile
        subject.ensureLoadedFor(file)
        subject.answer = { Outcome.Ok(null) }
        subject.reload(listOf(file.path))
        assertEquals(mapOf(file.path to "state of ${file.path}"), subject.states)
        subject.answer = { Outcome.Err(LiteFailure.ParseJson("a broken manifest")) }
        subject.reload(listOf(file.path))
        subject.ensureLoadedFor(file)
        assertEquals(mapOf(file.path to "state of ${file.path}"), subject.states)
        subject.answer = { Outcome.Ok("new") }
        subject.reload(listOf(file.path))
        assertEquals(mapOf(file.path to "new"), subject.states)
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
        assertEquals(mapOf(file.path to "now"), subject.states)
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
        assertEquals(mapOf(file.path to PARTIAL), subject.states)
        subject.answer = { Outcome.Ok("whole") }
        subject.ensureLoadedFor(file)
        subject.ensureLoadedFor(file)
        assertEquals(mapOf(file.path to "whole"), subject.states)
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
        assertEquals(listOf(file.path, file.path), subject.reads)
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
        subject.reload(listOf(file.path))
        assertEquals(after, subject.modificationTracker.modificationCount)
    }

    /** An environment whose keys are the paths of `.txt` files, loaded on the calling thread. */
    private class Subject(
        project: Project,
    ) : LiteEnvironments<String>(
        project,
        "Test",
        "lite-test",
        { it.run() },
    ) {
        val reads = mutableListOf<String>()
        var answer: (String) -> Outcome<String?, LiteFailure> = { Outcome.Ok("state of $it") }
        var changes = true

        val states: Map<String, String>
            get() = loaded

        fun dropForTest(key: String): String? {
            drop(key)
            return null
        }

        fun forgetForTest(key: String) = forget(key)

        override fun isWhole(state: String): Boolean = state != PARTIAL

        override fun keyOf(file: VirtualFile): String? = file.path.takeIf { it.endsWith(".txt") }

        override fun libraryRoots(): List<VirtualFile> = emptyList()

        override fun read(key: String): Outcome<String?, LiteFailure> {
            reads += key
            return answer(key)
        }

        override fun staleKeys(
            changed: Collection<String>,
            keys: Set<String>,
        ): Collection<String> = changed.filter { it in keys }

        override fun updated(): Boolean = changes
    }
}

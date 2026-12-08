package me.kevinlot.lite.core

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class LiteEnvironmentsTest : BasePlatformTestCase() {
    fun `test a change loads only the keys that a load started for`() {
        val subject = Subject(project)
        subject.ensureLoadedFor(myFixture.configureByText("a.txt", "").virtualFile)
        subject.reload(listOf("/p/a.txt", "/p/other.txt"))
        assertEquals(listOf("a.txt", "a.txt"), subject.reads)
    }

    fun `test a dropped key loses its state and loads again for its next file`() {
        val subject = Subject(project)
        val file = myFixture.configureByText("a.txt", "").virtualFile
        subject.ensureLoadedFor(file)
        val before = subject.modificationTracker.modificationCount
        subject.answer = { subject.dropForTest(it) }
        subject.reload(listOf("/p/a.txt"))
        assertEmpty(subject.states.keys)
        assertTrue(subject.modificationTracker.modificationCount > before)
        subject.answer = { "back" }
        subject.reload(listOf("/p/a.txt"))
        assertEmpty(subject.states.keys)
        subject.ensureLoadedFor(file)
        assertEquals(mapOf("a.txt" to "back"), subject.states)
    }

    fun `test a file loads its key one time`() {
        val subject = Subject(project)
        val file = myFixture.configureByText("a.txt", "").virtualFile
        subject.ensureLoadedFor(file)
        subject.ensureLoadedFor(file)
        subject.ensureLoadedFor(myFixture.configureByText("b.md", "").virtualFile)
        assertEquals(listOf("a.txt"), subject.reads)
        assertEquals(mapOf("a.txt" to "state of a.txt"), subject.states)
    }

    fun `test a forgotten key loads again for its next file`() {
        val subject = Subject(project)
        val file = myFixture.configureByText("a.txt", "").virtualFile
        subject.ensureLoadedFor(file)
        subject.forgetForTest("a.txt")
        subject.ensureLoadedFor(file)
        assertEquals(listOf("a.txt", "a.txt"), subject.reads)
    }

    fun `test a load that fails keeps the old state and starts again on a change or for the next file`() {
        val subject = Subject(project)
        val file = myFixture.configureByText("a.txt", "").virtualFile
        subject.ensureLoadedFor(file)
        subject.answer = { null }
        subject.reload(listOf("/p/a.txt"))
        assertEquals(mapOf("a.txt" to "state of a.txt"), subject.states)
        subject.answer = { error("a broken manifest") }
        subject.reload(listOf("/p/a.txt"))
        subject.ensureLoadedFor(file)
        assertEquals(mapOf("a.txt" to "state of a.txt"), subject.states)
        subject.answer = { "new" }
        subject.reload(listOf("/p/a.txt"))
        assertEquals(mapOf("a.txt" to "new"), subject.states)
        subject.ensureLoadedFor(file)
        assertEquals(5, subject.reads.size)
    }

    fun `test the tracker moves only when the states changed`() {
        val subject = Subject(project)
        val before = subject.modificationTracker.modificationCount
        subject.ensureLoadedFor(myFixture.configureByText("a.txt", "").virtualFile)
        val after = subject.modificationTracker.modificationCount
        assertTrue(after > before)
        subject.changes = false
        subject.reload(listOf("/p/a.txt"))
        assertEquals(after, subject.modificationTracker.modificationCount)
    }

    /** An environment whose keys are file names, loaded on the calling thread. */
    private class Subject(
        project: Project,
    ) : LiteEnvironments<String>(project, "Test", "lite-test", { it.run() }) {
        val reads = mutableListOf<String>()
        var answer: (String) -> String? = { "state of $it" }
        var changes = true

        val states: Map<String, String> get() = loaded

        fun dropForTest(key: String): String? {
            drop(key)
            return null
        }

        fun forgetForTest(key: String) = forget(key)

        override fun keyOf(file: VirtualFile): String? = file.name.takeIf { it.endsWith(".txt") }

        override fun libraryRoots(): List<VirtualFile> = emptyList()

        override fun read(key: String): String? {
            reads += key
            return answer(key)
        }

        override fun staleKeys(
            changed: Collection<String>,
            keys: Set<String>,
        ): Collection<String> = changed.map { it.substringAfterLast('/') }.filter { it in keys }

        override fun updated(): Boolean = changes
    }
}

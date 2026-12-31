package me.kevinlot.lite.core

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class BuildManifestsTest : BasePlatformTestCase() {
    @Test
    fun `a folder that is deleted is told to the environment`() {
        val recorder = Recorder()
        TxtManifests(recorder).watch(project, testRootDisposable)
        val manifest = myFixture
            .addFileToProject("p/build.txt", "")
            .virtualFile
        val folder = manifest.parent
        val path = FilePath(folder.path)
        WriteAction.runAndWait<RuntimeException> { folder.delete(this) }
        assertEquals(listOf(path), recorder.removed)
    }

    @Test
    fun `a library leaves out what its condition excludes`() {
        val dir = myFixture
            .tempDirFixture
            .findOrCreateDir("pkg")
        val nested = myFixture
            .addFileToProject("pkg/node_modules/x/a.js", "")
            .virtualFile
            .parent
            .parent
        val code = myFixture
            .addFileToProject("pkg/a.js", "")
            .virtualFile
        val library = LiteLibrary(
            "node_modules",
            listOf(dir),
        ) { isDir, name -> isDir && name == "node_modules" }
        val condition = library.unitedExcludeCondition ?: error("the library excludes nothing")
        assertTrue(condition.value(nested))
        assertFalse(condition.value(code))
    }

    @Test
    fun `a library without roots is none`() {
        assertNull(LiteLibrary.of("empty", emptyList()))
        val dir = myFixture
            .tempDirFixture
            .findOrCreateDir("lib")
        assertEquals(
            LiteLibrary("deps", listOf(dir)),
            LiteLibrary.of("deps", listOf(dir)),
        )
        assertFalse(LiteLibrary("deps", listOf(dir)) == LiteLibrary("other", listOf(dir)))
        assertFalse(LiteLibrary("deps", listOf(dir)) == LiteLibrary(
            "deps",
            emptyList(),
            binaries = listOf(dir),
        ))
    }

    @Test
    fun `a manifest or a lock file that changes reloads the environment`() {
        val recorder = Recorder()
        TxtManifests(recorder).watch(project, testRootDisposable)
        myFixture.addFileToProject("p/build.txt", "")
        myFixture.addFileToProject("p/build.lock", "")
        myFixture.addFileToProject("p/a.conf", "")
        myFixture.addFileToProject("p/other.txt", "")
        assertEquals(
            listOf("build.txt", "build.lock", "a.conf"),
            recorder.reloaded.distinct(),
        )
    }

    @Test
    fun `an opened file loads the environment`() {
        val recorder = Recorder()
        TxtManifests(recorder).watch(project, testRootDisposable)
        myFixture.configureByText("a.txt", "")
        assertEquals(listOf("a.txt"), recorder.opened)
    }

    @Test
    fun `manifests by name and by extension`() {
        val rule = TxtManifests(null)
        assertTrue(rule.isManifest("build.txt"))
        assertTrue(rule.isManifest("main.conf"))
        assertFalse(rule.isManifest("build.lock"))
        assertFalse(rule.isManifest("build.txt.bak"))
    }

    /** What the listener asked of the environment. */
    private class Recorder : LiteEnvironment {
        val opened = mutableListOf<String>()
        val reloaded = mutableListOf<String>()
        val removed = mutableListOf<FilePath>()

        override fun ensureLoadedFor(file: VirtualFile) {
            opened += file.name
        }

        override fun reload(changed: Collection<FilePath>) {
            reloaded += changed.map { it.name }
        }

        override fun removed(folders: Collection<FilePath>) {
            removed += folders
        }
    }

    private class TxtManifests(
        private val recorder: Recorder?,
    ) : BuildManifests() {
        override val manifests = setOf("build.txt", "*.conf")
        override val lockFiles = setOf("build.lock")

        override fun environment(project: Project): Recorder? {
            return recorder
        }

        override fun rootsOf(manifest: VirtualFile): ModuleRoots {
            return ModuleRoots()
        }
    }
}

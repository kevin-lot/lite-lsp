package me.kevinlot.lite.core

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class BuildManifestsTest : BasePlatformTestCase() {
    fun `test a library leaves out what its condition excludes`() {
        val dir = myFixture.tempDirFixture.findOrCreateDir("pkg")
        val nested = myFixture.addFileToProject("pkg/node_modules/x/a.js", "").virtualFile.parent.parent
        val code = myFixture.addFileToProject("pkg/a.js", "").virtualFile
        val library = LiteLibrary("node_modules", listOf(dir)) { isDir, name -> isDir && name == "node_modules" }
        val condition = library.unitedExcludeCondition!!
        assertTrue(condition.value(nested))
        assertFalse(condition.value(code))
    }

    fun `test a library without roots is none`() {
        assertNull(LiteLibrary.of("empty", emptyList()))
        val dir = myFixture.tempDirFixture.findOrCreateDir("lib")
        assertEquals(LiteLibrary("deps", listOf(dir)), LiteLibrary.of("deps", listOf(dir)))
        assertFalse(LiteLibrary("deps", listOf(dir)) == LiteLibrary("other", listOf(dir)))
        assertFalse(LiteLibrary("deps", listOf(dir)) == LiteLibrary("deps", emptyList(), binaries = listOf(dir)))
    }

    fun `test a manifest or a lock file that changes reloads the environment`() {
        val recorder = Recorder()
        TxtManifests(recorder).watch(project, testRootDisposable)
        myFixture.addFileToProject("p/build.txt", "")
        myFixture.addFileToProject("p/build.lock", "")
        myFixture.addFileToProject("p/a.conf", "")
        myFixture.addFileToProject("p/other.txt", "")
        assertEquals(listOf("build.txt", "build.lock", "a.conf"), recorder.reloaded.distinct())
    }

    fun `test an opened file loads the environment`() {
        val recorder = Recorder()
        TxtManifests(recorder).watch(project, testRootDisposable)
        myFixture.configureByText("a.txt", "")
        assertEquals(listOf("a.txt"), recorder.opened)
    }

    fun `test manifests by name and by extension`() {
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

        override fun ensureLoadedFor(file: VirtualFile) {
            opened += file.name
        }

        override fun reload(changed: Collection<String>) {
            reloaded += changed.map { it.substringAfterLast('/') }
        }
    }

    private class TxtManifests(
        private val recorder: Recorder?,
    ) : BuildManifests() {
        override val manifests = setOf("build.txt", "*.conf")
        override val lockFiles = setOf("build.lock")

        override fun environment(project: Project) = recorder

        override fun rootsOf(manifest: VirtualFile) = ModuleRoots()
    }
}

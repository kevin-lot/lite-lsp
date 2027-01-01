package me.kevinlot.lite.core

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class FoldersAboveTest : BasePlatformTestCase() {
    @Test
    fun `a file outside the project has no limit`() {
        myFixture.withFileAbove(
            TestFile("other/lib/a.txt", ""),
        ) {
            val above = myFixture
                .tempFile("")
                .parent
            val file = above.findFileByRelativePath("other/lib/a.txt")
            assertEquals(
                listOf("/other/lib", "/other", "/"),
                paths(FoldersAbove.inProject(project, file)),
            )
        }
    }

    @Test
    fun `a folder is the first one above itself`() {
        val folder = add("app/lib/a.txt").parent
        assertEquals(
            listOf("/src/app/lib", "/src/app", "/src"),
            paths(FoldersAbove.inProject(project, folder)),
        )
    }

    @Test
    fun `a limit that is not above the file stops nothing`() {
        assertEquals(
            listOf("/src/app", "/src", "/"),
            paths(FoldersAbove.upTo(
                ProjectRoot("/src/other"),
                add("app/a.txt"),
            )),
        )
    }

    @Test
    fun `all the folders up to the root of the disk`() {
        assertEquals(
            listOf("/src/app", "/src", "/"),
            paths(FoldersAbove.all(add("app/a.txt"))),
        )
    }

    @Test
    fun `an excluded folder has the limit of the project`() {
        val file = add("app/build/a.txt")
        PsiTestUtil.addExcludedRoot(module, file.parent)
        try {
            assertEquals(
                listOf("/src/app/build", "/src/app", "/src"),
                paths(FoldersAbove.inProject(project, file)),
            )
        } finally {
            PsiTestUtil.removeExcludedRoot(module, file.parent)
        }
    }

    /** The Gradle import makes a content root of each `src/main`, inside the one of its module. */
    @Test
    fun `an open folder inside another one is no limit`() {
        val file = add("app/src/main/a.txt")
        val inner = file.parent
        PsiTestUtil.addContentRoot(module, inner)
        try {
            assertEquals(
                listOf(
                    "/src/app/src/main",
                    "/src/app/src",
                    "/src/app",
                    "/src",
                ),
                paths(FoldersAbove.inProject(project, file)),
            )
        } finally {
            PsiTestUtil.removeContentEntry(module, inner)
        }
    }

    @Test
    fun `no file has no folder`() {
        assertEmpty(paths(FoldersAbove.all(null)))
        assertEmpty(paths(
            FoldersAbove.inProject(project, null),
        ))
    }

    @Test
    fun `the limit is in the folders`() {
        assertEquals(
            listOf("/src/app/lib", "/src/app"),
            paths(FoldersAbove.upTo(
                ProjectRoot("/src/app"),
                add("app/lib/a.txt"),
            )),
        )
    }

    @Test
    fun `the nearest folder wins`() {
        val near = add("app/conf/settings.txt")
        val _ = add("conf/settings.txt")
        val folders = FoldersAbove.inProject(project, add("app/lib/a.txt"))
        assertEquals(
            near,
            folders.find(LinkPath("conf/settings.txt")),
        )
        assertEquals(
            "/src/app",
            folders.holding(listOf("none", "conf"))?.path,
        )
        assertNull(folders.find(LinkPath("conf/none.txt")))
        assertNull(folders.holding(listOf("none")))
    }

    private fun add(path: String): VirtualFile {
        return myFixture
            .addFileToProject(path, "")
            .virtualFile
    }

    private fun paths(folders: FoldersAbove): List<String> {
        return folders.map { it.path }
    }
}

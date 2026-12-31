package me.kevinlot.lite.python

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rootsBelow
import me.kevinlot.lite.python.resolve.PyprojectManifests
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class PyprojectManifestsTest : BasePlatformTestCase() {
    @Test
    fun `a folder named env is a venv only with its pyvenv cfg`() {
        val manifest = myFixture
            .addFileToProject("q/setup.py", "")
            .virtualFile
        myFixture.addFileToProject("q/env/settings.py", "")
        assertEmpty(PyprojectManifests().rootsBelow(manifest))
    }

    @Test
    fun `a src layout gives its code, tests, venv and caches`() {
        val manifest = myFixture
            .addFileToProject(
                "p/pyproject.toml",
                "[project]\nname = \"p\"\n",
            )
            .virtualFile
        listOf(
            "src/p/__init__.py",
            "tests/test_a.py",
            ".venv/pyvenv.cfg",
            ".pytest_cache/x",
            "dist/p.whl",
        ).forEach { myFixture.addFileToProject("p/$it", "") }
        assertEquals(
            listOf(
                "EXCLUDED .pytest_cache",
                "EXCLUDED .venv",
                "EXCLUDED dist",
                "SOURCE src",
                "TEST tests",
            ),
            PyprojectManifests().rootsBelow(manifest),
        )
    }
}
